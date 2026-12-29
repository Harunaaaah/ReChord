package com.music.bitchord.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.music.bitchord.data.model.Song
import com.music.bitchord.rust.ReChordNative
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uniffi.rechord_core.FfiPlayHistoryEntry
import uniffi.rechord_core.StoreHandle
import com.music.bitchord.data.ReChordStoreBridge

/**
 * Persisted playback history for Local Music's Recently Played (up to [RECENT_LIMIT])
 * and Most Played (up to [RECENT_LIMIT]) views, stored solely in Rust SQLite
 * (`local_play_history` table) with one-time migration from legacy SharedPreferences.
 */
object LocalPlayHistory {
    private const val LEGACY_PREFS = "local_play_history"
    private const val KEY_RECENT = "recent_v1"
    private const val KEY_COUNTS = "counts_v1"
    private const val MAX_COUNT_ENTRIES = 2_000

    private val lock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var activeStore: StoreHandle? = null
    private var ownsActiveStore = false
    private var legacyPrefs: SharedPreferences? = null
    private var persistGeneration = 0L
    private var lastStartTsMs = 0L
    private val pendingStarts = ArrayList<Pair<String, Long>>()
    private val pendingCounted = ArrayList<String>()
    private var pendingSnapshotSync = false
    private var flushScheduled = false
    private var initStarted = false
    private var pendingDiskClear = false

    private val _recentKeys = MutableStateFlow<List<String>>(emptyList())
    val recentKeys: StateFlow<List<String>> = _recentKeys.asStateFlow()

    private val _playCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val playCounts: StateFlow<Map<String, Int>> = _playCounts.asStateFlow()

    fun init(context: Context) {
        val appContext = context.applicationContext
        val loadGen: Long
        synchronized(lock) {
            if (initStarted) return
            initStarted = true
            loadGen = persistGeneration
        }
        ioScope.launch {
            ReChordStoreBridge.awaitMigrationOffMainThread()
            val store = ReChordStoreBridge.store(appContext)
            val prefs = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            var diskRecent = store?.let { s ->
                runCatching { s.recentLocalPlays(RECENT_LIMIT.toLong()).map { it.trackKey } }
                    .getOrDefault(emptyList())
            }.orEmpty()
            var diskCounts = store?.let { s ->
                runCatching {
                    s.mostPlayedLocal(MAX_COUNT_ENTRIES.toLong())
                        .associate { it.trackKey to it.playCount.toInt() }
                }.getOrDefault(emptyMap())
            }.orEmpty()

            // One-time import from legacy SharedPreferences whenever legacy keys still exist
            // (retries automatically if an earlier import failed, merging with any existing SQLite rows).
            if (prefs.contains(KEY_RECENT) || prefs.contains(KEY_COUNTS)) {
                val legacyRecent = parseLegacyRecent(prefs.getString(KEY_RECENT, null))
                val legacyCounts = parseLegacyCounts(prefs.getString(KEY_COUNTS, null))
                if (legacyRecent.isNotEmpty() || legacyCounts.isNotEmpty()) {
                    var mergedRecent = legacyRecent
                    for (k in diskRecent.asReversed()) mergedRecent = addRecent(mergedRecent, k, RECENT_LIMIT)
                    val mergedCounts = LinkedHashMap<String, Int>(legacyCounts.size + diskCounts.size)
                    mergedCounts.putAll(legacyCounts)
                    for ((k, v) in diskCounts) {
                        mergedCounts[k] = maxOf(mergedCounts[k] ?: 0, v)
                    }
                    diskRecent = mergedRecent
                    diskCounts = mergedCounts
                    if (store != null) {
                        val batch = buildBatchEntries(mergedRecent, mergedCounts)
                        if (runCatching { store.upsertLocalPlayHistoryBatch(batch) }.isSuccess) {
                            runCatching { prefs.edit().remove(KEY_RECENT).remove(KEY_COUNTS).apply() }
                        }
                    }
                } else {
                    runCatching { prefs.edit().remove(KEY_RECENT).remove(KEY_COUNTS).apply() }
                }
            }
            finishColdStartLoad(
                store = store,
                ownsStore = false,
                prefs = prefs,
                loadGen = loadGen,
                diskRecent = diskRecent,
                diskCounts = diskCounts,
            )
        }
    }

    /** Test helper to exercise async cold-start loading and clear()-during-load races deterministically. */
    internal fun initForTesting(
        testPrefs: SharedPreferences,
        diskLoader: (() -> Pair<List<String>, Map<String, Int>>)? = null,
    ): kotlinx.coroutines.Job {
        val loadGen: Long
        synchronized(lock) {
            if (ownsActiveStore) {
                runCatching { activeStore?.close() }
            }
            initStarted = true
            activeStore = null
            ownsActiveStore = false
            legacyPrefs = null
            pendingStarts.clear()
            pendingCounted.clear()
            pendingSnapshotSync = false
            flushScheduled = false
            pendingDiskClear = false
            _recentKeys.value = emptyList()
            _playCounts.value = emptyMap()
            loadGen = ++persistGeneration
        }
        return ioScope.launch {
            val testStore = ReChordNative.openInMemoryStore()
            val (diskRecent, diskCounts) = if (diskLoader != null) {
                diskLoader()
            } else {
                parseLegacyRecent(testPrefs.getString(KEY_RECENT, null)) to
                    parseLegacyCounts(testPrefs.getString(KEY_COUNTS, null))
            }
            if (diskRecent.isNotEmpty() || diskCounts.isNotEmpty()) {
                runCatching { testStore.upsertLocalPlayHistoryBatch(buildBatchEntries(diskRecent, diskCounts)) }
            }
            finishColdStartLoad(
                store = testStore,
                ownsStore = true,
                prefs = testPrefs,
                loadGen = loadGen,
                diskRecent = diskRecent,
                diskCounts = diskCounts,
            )
        }
    }

    private fun finishColdStartLoad(
        store: StoreHandle?,
        ownsStore: Boolean,
        prefs: SharedPreferences?,
        loadGen: Long,
        diskRecent: List<String>,
        diskCounts: Map<String, Int>,
    ) {
        synchronized(lock) {
            activeStore = store
            ownsActiveStore = ownsStore
            legacyPrefs = prefs
            if (persistGeneration != loadGen) {
                // clear() ran while cold-start IO load was in flight: keep pendingDiskClear = true
                // and let scheduleFlushLocked() atomically wipe SQLite + legacy prefs and persist
                // any post-clear plays.
                if (_recentKeys.value.isNotEmpty() || _playCounts.value.isNotEmpty()) {
                    pendingSnapshotSync = true
                }
                if (pendingDiskClear || pendingSnapshotSync || pendingStarts.isNotEmpty() || pendingCounted.isNotEmpty()) {
                    scheduleFlushLocked()
                }
            } else {
                val preInitRecent = _recentKeys.value
                val mergedRecent = if (preInitRecent.isEmpty()) {
                    diskRecent
                } else {
                    var acc = diskRecent
                    for (k in preInitRecent.asReversed()) acc = addRecent(acc, k, RECENT_LIMIT)
                    acc
                }
                _recentKeys.value = mergedRecent

                val preInitCounts = _playCounts.value
                val mergedCounts = if (preInitCounts.isEmpty()) {
                    diskCounts
                } else {
                    val combined = LinkedHashMap<String, Int>(diskCounts.size + preInitCounts.size)
                    combined.putAll(diskCounts)
                    for ((k, v) in preInitCounts) combined[k] = (combined[k] ?: 0) + v
                    combined
                }
                _playCounts.value = mergedCounts

                if (preInitRecent.isNotEmpty() || preInitCounts.isNotEmpty()) {
                    pendingSnapshotSync = true
                    scheduleFlushLocked()
                }
            }
        }
    }

    /** Records that a local track started audible playback (moves it to top of Recently Played). */
    fun recordStart(song: Song) {
        val key = keyOf(song) ?: return
        synchronized(lock) {
            val updated = addRecent(_recentKeys.value, key, RECENT_LIMIT)
            if (updated == _recentKeys.value) return
            _recentKeys.value = updated
            val ts = nextTimestampLocked()
            if (activeStore != null) {
                pendingStarts.add(key to ts)
                scheduleFlushLocked()
            }
        }
    }

    /** Increments a local track's play count once the listening threshold is reached. */
    fun recordCountedPlay(song: Song) {
        val key = keyOf(song) ?: return
        synchronized(lock) {
            val updated = incrementCount(_playCounts.value, key, MAX_COUNT_ENTRIES)
            _playCounts.value = updated
            if (activeStore != null) {
                pendingCounted.add(key)
                scheduleFlushLocked()
            }
        }
    }

    /** Clears persisted Recently Played and Most Played history for Local Music. */
    fun clear() {
        synchronized(lock) {
            persistGeneration++
            pendingStarts.clear()
            pendingCounted.clear()
            pendingSnapshotSync = false
            pendingDiskClear = true
            _recentKeys.value = emptyList()
            _playCounts.value = emptyMap()
            if (activeStore != null || legacyPrefs != null) scheduleFlushLocked()
        }
    }

    internal fun keyOf(song: Song): String? {
        if (song.localUri == null && song.localPath == null) return null
        return if (song.clipStartMs != null || song.clipEndMs != null) {
            song.videoId
        } else {
            song.localUri ?: song.localPath ?: song.videoId
        }
    }

    internal fun addRecent(current: List<String>, key: String, limit: Int = RECENT_LIMIT): List<String> {
        if (current.firstOrNull() == key) return current
        val out = ArrayList<String>(minOf(current.size + 1, limit))
        out += key
        for (item in current) {
            if (item != key) {
                out += item
                if (out.size >= limit) break
            }
        }
        return out
    }

    internal fun incrementCount(
        current: Map<String, Int>,
        key: String,
        maxEntries: Int = MAX_COUNT_ENTRIES,
    ): Map<String, Int> {
        val next = LinkedHashMap<String, Int>(current.size + 1)
        next.putAll(current)
        next[key] = (next[key] ?: 0) + 1
        if (next.size > maxEntries) {
            // Always preserve the just-counted key so newly played songs can accumulate plays
            // even after the map reaches its cap.
            val currentCount = next.getValue(key)
            val others = next.entries
                .asSequence()
                .filter { it.key != key }
                .sortedByDescending { it.value }
                .take((maxEntries - 1).coerceAtLeast(0))
            val trimmed = LinkedHashMap<String, Int>(maxEntries)
            trimmed[key] = currentCount
            for (entry in others) trimmed[entry.key] = entry.value
            return trimmed
        }
        return next
    }

    /** Resolves ordered [recentKeys] against [songs], preserving newest-first order and pruning deleted files. */
    internal fun resolveRecentlyPlayed(
        songs: List<Song>,
        keys: List<String>,
        limit: Int = RECENT_LIMIT,
    ): List<Song> {
        if (songs.isEmpty() || keys.isEmpty()) return emptyList()
        val byKey = indexSongs(songs)
        val out = ArrayList<Song>(minOf(keys.size, limit))
        val seen = HashSet<String>(minOf(keys.size, limit))
        for (key in keys) {
            val song = byKey[key] ?: continue
            val canonical = keyOf(song) ?: song.videoId
            if (seen.add(canonical)) {
                out += song
                if (out.size >= limit) break
            }
        }
        return out
    }

    /** Resolves [songs] ordered by highest play count descending, breaking ties by recentness then title. */
    internal fun resolveMostPlayed(
        songs: List<Song>,
        counts: Map<String, Int>,
        recentOrder: List<String> = emptyList(),
        limit: Int = RECENT_LIMIT,
    ): List<Song> {
        if (songs.isEmpty() || counts.isEmpty()) return emptyList()
        val recentRank = HashMap<String, Int>(recentOrder.size)
        recentOrder.forEachIndexed { index, key -> recentRank.putIfAbsent(key, index) }
        return songs.mapNotNull { song ->
            val key = keyOf(song) ?: return@mapNotNull null
            val count = counts[key] ?: counts[song.videoId] ?: return@mapNotNull null
            if (count <= 0) return@mapNotNull null
            Triple(song, count, recentRank[key] ?: Int.MAX_VALUE)
        }.sortedWith(
            compareByDescending<Triple<Song, Int, Int>> { it.second }
                .thenBy { it.third }
                .thenBy { it.first.title.lowercase() },
        ).take(limit).map { it.first }
    }

    private fun indexSongs(songs: List<Song>): Map<String, Song> {
        val map = HashMap<String, Song>(songs.size * 2)
        for (song in songs) {
            keyOf(song)?.let { map.putIfAbsent(it, song) }
            song.localUri?.let { map.putIfAbsent(it, song) }
            song.localPath?.let { map.putIfAbsent(it, song) }
            map.putIfAbsent(song.videoId, song)
        }
        return map
    }

    private fun nextTimestampLocked(): Long {
        val now = System.currentTimeMillis()
        lastStartTsMs = if (now > lastStartTsMs) now else lastStartTsMs + 1L
        return lastStartTsMs
    }

    private fun buildBatchEntries(
        recent: List<String>,
        counts: Map<String, Int>,
    ): List<FfiPlayHistoryEntry> {
        val now = System.currentTimeMillis()
        val recentTs = HashMap<String, Long>(recent.size)
        recent.forEachIndexed { idx, key ->
            recentTs[key] = (now - idx.toLong()).coerceAtLeast(1L)
        }
        val allKeys = LinkedHashSet<String>(recent.size + counts.size)
        allKeys.addAll(recent)
        allKeys.addAll(counts.keys)
        return allKeys.map { key ->
            FfiPlayHistoryEntry(
                trackKey = key,
                playCount = (counts[key] ?: 0).toLong(),
                lastPlayedMs = recentTs[key] ?: 0L,
            )
        }
    }

    private fun scheduleFlushLocked() {
        if (flushScheduled) return
        flushScheduled = true
        ioScope.launch {
            while (true) {
                val batch = synchronized(lock) {
                    val clr = pendingDiskClear
                    val syncSnapshot = pendingSnapshotSync
                    // When a full snapshot sync is queued, snapshotEntries already includes all
                    // current recentKeys and playCounts; drop incremental starts/counted to avoid
                    // double-counting plays in SQLite.
                    val starts = if (!syncSnapshot && pendingStarts.isNotEmpty()) ArrayList(pendingStarts) else emptyList()
                    val counted = if (!syncSnapshot && pendingCounted.isNotEmpty()) ArrayList(pendingCounted) else emptyList()
                    pendingDiskClear = false
                    pendingSnapshotSync = false
                    pendingStarts.clear()
                    pendingCounted.clear()
                    if (!clr && !syncSnapshot && starts.isEmpty() && counted.isEmpty()) {
                        flushScheduled = false
                        return@launch
                    }
                    FlushBatch(
                        store = activeStore,
                        prefs = legacyPrefs,
                        gen = persistGeneration,
                        clearDisk = clr,
                        snapshotEntries = if (syncSnapshot) buildBatchEntries(_recentKeys.value, _playCounts.value) else null,
                        starts = starts,
                        counted = counted,
                    )
                }
                // Run all SQLite & SharedPreferences I/O outside `lock` so callers never stall on disk I/O.
                // This coroutine runs on a single-lane serial dispatcher, so any concurrent clear()
                // increments `persistGeneration` and schedules a subsequent clear batch.
                runCatching {
                    if (batch.clearDisk) {
                        if (synchronized(lock) { persistGeneration == batch.gen }) {
                            batch.store?.clearLocalPlayHistory()
                            batch.prefs?.edit()?.remove(KEY_RECENT)?.remove(KEY_COUNTS)?.apply()
                        }
                    }
                    if (!batch.snapshotEntries.isNullOrEmpty()) {
                        if (synchronized(lock) { persistGeneration == batch.gen }) {
                            batch.store?.upsertLocalPlayHistoryBatch(batch.snapshotEntries)
                        }
                    }
                    if (batch.starts.isNotEmpty() || batch.counted.isNotEmpty()) {
                        if (synchronized(lock) { persistGeneration == batch.gen }) {
                            for ((k, ts) in batch.starts) {
                                batch.store?.recordLocalPlayStart(k, ts)
                            }
                            for (k in batch.counted) {
                                batch.store?.recordLocalCountedPlay(k)
                            }
                        }
                    }
                }.onFailure { err ->
                    Log.w("LocalPlayHistory", "Failed to flush play history to SQLite: ${err::class.simpleName}")
                    // Keep clear/snapshot pending and exit only when no newer generation (e.g. a
                    // concurrent clear()) superseded this batch — avoids busy-spinning on persistent
                    // SQLite errors while ensuring a newer clear() still runs immediately.
                    val superseded = synchronized(lock) {
                        if (persistGeneration != batch.gen) {
                            true
                        } else {
                            if (batch.clearDisk) pendingDiskClear = true
                            pendingSnapshotSync = true
                            flushScheduled = false
                            false
                        }
                    }
                    if (!superseded) return@launch
                }
            }
        }
    }

    private data class FlushBatch(
        val store: StoreHandle?,
        val prefs: SharedPreferences?,
        val gen: Long,
        val clearDisk: Boolean,
        val snapshotEntries: List<FfiPlayHistoryEntry>?,
        val starts: List<Pair<String, Long>>,
        val counted: List<String>,
    )

    private fun parseLegacyRecent(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
                .distinct()
                .take(RECENT_LIMIT)
        }.getOrDefault(emptyList())
    }

    private fun parseLegacyCounts(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, Int>()
            val it = obj.keys()
            while (it.hasNext()) {
                val key = it.next()
                val value = obj.optInt(key, 0)
                if (value > 0) map[key] = value
            }
            map
        }.getOrDefault(emptyMap())
    }
}
