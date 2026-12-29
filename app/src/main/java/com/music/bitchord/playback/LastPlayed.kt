package com.music.bitchord.playback

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.model.Song
import java.util.concurrent.Executors
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uniffi.rechord_core.FfiKvWriteOp
import uniffi.rechord_core.StoreHandle
import com.music.bitchord.playback.queue.MAX_QUEUE_HISTORY

/** The latest bounded restart snapshot; routine disk writes are ordered and coalesced. */
object LastPlayed {
    class Snapshot(val songs: List<Song>, val index: Int, val positionMs: Long)
    private lateinit var prefs: SharedPreferences
    /**
     * Separate tiny preferences file for `index` and `position` scalars in legacy/test mode.
     * Production [init] uses Rust SQLite WAL ([storeHandle]).
     */
    private var scalarPrefs: SharedPreferences? = null
    @Volatile
    private var storeHandle: StoreHandle? = null
    @Volatile
    private var appContext: Context? = null
    private var sqlMigrationFailed: Boolean = false
    private val json = Json { ignoreUnknownKeys = true }
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "LastPlayed-writer").apply { isDaemon = true } }
    private val lock = Any()
    private var generation = 0L
    private var latest: Snapshot? = null
    private var loaded = false
    private var pending: Triple<Long, Snapshot, Boolean>? = null
    /** True from a [saveQueue] call until the queue JSON is durably written to [prefs]. */
    private var queueDirty = false
    private var scheduled = false
    @Volatile private var queueEncoding: Pair<List<Song>, String>? = null

    private fun resolveSqlStore(): StoreHandle? {
        if (sqlMigrationFailed) return null
        storeHandle?.let { return it }
        val ctx = appContext ?: return null
        return ReChordStoreBridge.store(ctx)?.also { storeHandle = it }
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        storeHandle = null
        sqlMigrationFailed = false
        prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        scalarPrefs = appCtx.getSharedPreferences(SCALAR_PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Eagerly migrates legacy queue preferences into SQLite off the main thread at startup. */
    fun migrateLegacyIfNeeded() {
        synchronized(lock) {
            val sql = resolveSqlStore() ?: return
            migrateLegacyPrefsLocked(sql)
        }
    }
    internal fun initForTesting(
        testPrefs: SharedPreferences,
        testScalarPrefs: SharedPreferences = testPrefs,
        testStore: StoreHandle? = null,
    ) {
        writer.submit {}.get()
        synchronized(lock) {
            generation++
            pending = null
            queueDirty = false
            storeHandle = testStore
            appContext = null
            sqlMigrationFailed = false
            prefs = testPrefs
            scalarPrefs = testScalarPrefs
            latest = null
            loaded = false
            queueEncoding = null
        }
    }
    internal fun awaitWritesForTesting() { writer.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS) }

    internal fun window(size: Int, index: Int): IntRange {
        if (size <= 0) return IntRange.EMPTY
        val safe = index.coerceIn(0, size - 1)
        return (safe - MAX_QUEUE_HISTORY).coerceAtLeast(0) until (safe + 1 + KEEP_AHEAD).coerceAtMost(size)
    }

    private fun bounded(songs: List<Song>, index: Int, positionMs: Long): Snapshot {
        val safe = index.coerceIn(songs.indices)
        val range = window(songs.size, safe)
        return Snapshot(songs.subList(range.first, range.last + 1).toList(), safe - range.first, positionMs.coerceAtLeast(0))
    }

    private fun encode(snapshot: Snapshot): String {
        queueEncoding?.takeIf { it.first === snapshot.songs }?.let { return it.second }
        val encoded = json.encodeToString(StoredQueue.serializer(), StoredQueue(snapshot.songs.map(StoredTrack::from)))
        queueEncoding = snapshot.songs to encoded
        return encoded
    }

    @Serializable
    private data class StoredScalar(val index: Int = 0, val positionMs: Long = 0L)

    private enum class MigrationOutcome { USE_SQLITE, USE_PREFS, TRANSIENT_ERROR }

    private fun writeQueue(snapshot: Snapshot, encoded: String, durable: Boolean) {
        val sql = resolveSqlStore()
        if (sql != null) {
            when (migrateLegacyPrefsLocked(sql)) {
                MigrationOutcome.USE_SQLITE -> {
                    val scalarJson = json.encodeToString(
                        StoredScalar.serializer(),
                        StoredScalar(snapshot.index, snapshot.positionMs),
                    )
                    runCatching {
                        sql.putKvBlobsBatch(
                            KV_NAMESPACE,
                            KV_SCHEMA,
                            listOf(
                                FfiKvWriteOp(KEY_QUEUE, encoded),
                                FfiKvWriteOp(KEY_SCALAR, scalarJson),
                                FfiKvWriteOp(KEY_MIGRATED_PREFS, "1"),
                            ),
                        )
                        if (durable) sql.checkpointDurable()
                    }
                    return
                }
                MigrationOutcome.TRANSIENT_ERROR -> return
                MigrationOutcome.USE_PREFS -> Unit
            }
        }
        val scalars = scalarPrefs
        if (scalars != null && scalars !== prefs) {
            val qEditor = prefs.edit().putString(KEY_QUEUE, encoded)
            val sEditor = scalars.edit().putInt(KEY_INDEX, snapshot.index).putLong(KEY_POSITION, snapshot.positionMs)
            if (durable) {
                qEditor.commit()
                sEditor.commit()
            } else {
                qEditor.apply()
                sEditor.apply()
            }
        } else {
            val editor = prefs.edit()
                .putString(KEY_QUEUE, encoded)
                .putInt(KEY_INDEX, snapshot.index)
                .putLong(KEY_POSITION, snapshot.positionMs)
            if (durable) editor.commit() else editor.apply()
        }
    }

    private fun writeScalars(snapshot: Snapshot) {
        val sql = resolveSqlStore()
        if (sql != null) {
            when (migrateLegacyPrefsLocked(sql)) {
                MigrationOutcome.USE_SQLITE -> {
                    val scalarJson = json.encodeToString(
                        StoredScalar.serializer(),
                        StoredScalar(snapshot.index, snapshot.positionMs),
                    )
                    runCatching { sql.putKvBlob(KV_NAMESPACE, KEY_SCALAR, KV_SCHEMA, scalarJson) }
                    return
                }
                MigrationOutcome.TRANSIENT_ERROR -> return
                MigrationOutcome.USE_PREFS -> Unit
            }
        }
        val target = scalarPrefs ?: prefs
        target.edit()
            .putInt(KEY_INDEX, snapshot.index)
            .putLong(KEY_POSITION, snapshot.positionMs)
            .apply()
    }

    private fun enqueue(snapshot: Snapshot, queueChanged: Boolean) {
        synchronized(lock) {
            latest = snapshot
            loaded = true
            if (queueChanged) queueDirty = true
            val preserveQueueWrite = pending?.third == true || queueChanged || queueDirty
            pending = Triple(++generation, snapshot, preserveQueueWrite)
            if (scheduled) return
            scheduled = true
            writer.execute {
                while (true) {
                    val work = synchronized(lock) {
                        pending?.also { pending = null } ?: run { scheduled = false; return@execute }
                    }
                    // An I/O failure must not escape a background thread and kill playback.
                    runCatching {
                        val (gen, snap, writeFullQueue) = work
                        if (writeFullQueue) {
                            val encoded = encode(snap)
                            synchronized(lock) {
                                if (generation == gen) {
                                    writeQueue(snap, encoded, durable = false)
                                    queueDirty = false
                                }
                            }
                        } else {
                            synchronized(lock) {
                                if (generation == gen) writeScalars(snap)
                            }
                        }
                    }
                }
            }
        }
    }

    fun saveQueue(songs: List<Song>, index: Int) {
        if (songs.isEmpty()) { clear(); return }
        enqueue(bounded(songs, index, load()?.positionMs ?: 0L), queueChanged = true)
    }

    fun savePlaybackState(index: Int, positionMs: Long) {
        val current = load() ?: return
        enqueue(
            Snapshot(current.songs, index.coerceIn(current.songs.indices), positionMs.coerceAtLeast(0)),
            queueChanged = false,
        )
    }

    /** A lifecycle boundary supersedes pending saves and reaches disk before returning. */
    fun saveQueueImmediately(songs: List<Song>, index: Int, positionMs: Long) {
        if (songs.isEmpty()) { clearImmediately(); return }
        val snapshot = bounded(songs, index, positionMs)
        val encoded = encode(snapshot)
        synchronized(lock) {
            generation++; pending = null; queueDirty = false; latest = snapshot; loaded = true
            writeQueue(snapshot, encoded, durable = true)
        }
    }

    private fun migrateLegacyPrefsLocked(sql: StoreHandle): MigrationOutcome {
        val markerCheck = runCatching { sql.getKvBlob(KV_NAMESPACE, KEY_MIGRATED_PREFS) }
        if (markerCheck.isFailure) {
            // Transient read failure: do NOT set sqlMigrationFailed and do NOT fall back to cleared prefs.
            return MigrationOutcome.TRANSIENT_ERROR
        }
        if (markerCheck.getOrNull() != null) return MigrationOutcome.USE_SQLITE

        val raw = if (::prefs.isInitialized) prefs.getString(KEY_QUEUE, null)?.takeIf { it.isNotBlank() } else null
        val scalarSource = scalarPrefs?.takeIf { it.contains(KEY_INDEX) || it.contains(KEY_POSITION) }
            ?: if (::prefs.isInitialized && (prefs.contains(KEY_INDEX) || prefs.contains(KEY_POSITION))) prefs else null
        val scalarJson = if (raw != null && scalarSource != null) {
            json.encodeToString(
                StoredScalar.serializer(),
                StoredScalar(scalarSource.getInt(KEY_INDEX, 0), scalarSource.getLong(KEY_POSITION, 0L)),
            )
        } else null
        val hadLegacyData = raw != null || scalarSource != null
        // Always sync both keys (deleting stale pre-marker rows if legacy prefs are now empty,
        // and omitting KEY_SCALAR when legacy queue embeds index/positionMs inside JSON).
        val dataOps = listOf(
            FfiKvWriteOp(KEY_QUEUE, raw),
            FfiKvWriteOp(KEY_SCALAR, scalarJson),
        )
        val markerCommitted = runCatching {
            sql.putKvBlobsBatch(KV_NAMESPACE, KV_SCHEMA, dataOps)
            if (hadLegacyData) sql.checkpointDurable()
            sql.putKvBlob(KV_NAMESPACE, KEY_MIGRATED_PREFS, KV_SCHEMA, "1")
            true
        }.getOrDefault(false)
        if (!markerCommitted) {
            sqlMigrationFailed = true
            return MigrationOutcome.USE_PREFS
        }
        if (hadLegacyData && runCatching { sql.checkpointDurable() }.isSuccess) {
            prefs.edit().clear().apply()
            scalarPrefs?.takeIf { it !== prefs }?.edit()?.clear()?.apply()
        }
        return MigrationOutcome.USE_SQLITE
    }

    /** Never waits for queued encoding: reads the authoritative live snapshot first. */
    fun load(): Snapshot? = synchronized(lock) {
        if (loaded) return@synchronized latest
        val sql = resolveSqlStore()
        if (sql != null) {
            when (migrateLegacyPrefsLocked(sql)) {
                MigrationOutcome.TRANSIENT_ERROR -> return@synchronized null
                MigrationOutcome.USE_SQLITE -> {
                    val rowsResult = runCatching { sql.getKvNamespace(KV_NAMESPACE) }
                    if (rowsResult.isFailure) {
                        // Do not cache `loaded = true` on transient SQLite failure so a later read can retry.
                        return@synchronized null
                    }
                    val byKey = rowsResult.getOrThrow().associate { it.itemKey to it.payloadJson }
                    val stored = byKey[KEY_QUEUE]?.let { runCatching { json.decodeFromString<StoredQueue>(it) }.getOrNull() }
                    val scalar = byKey[KEY_SCALAR]?.let { runCatching { json.decodeFromString<StoredScalar>(it) }.getOrNull() }
                    latest = stored?.takeIf { it.tracks.isNotEmpty() }?.let {
                        Snapshot(
                            it.tracks.map(StoredTrack::toSong),
                            (scalar?.index ?: it.legacyIndex ?: 0).coerceIn(it.tracks.indices),
                            (scalar?.positionMs ?: it.legacyPositionMs ?: 0L).coerceAtLeast(0L),
                        )
                    }
                    loaded = true
                    return@synchronized latest
                }
                MigrationOutcome.USE_PREFS -> Unit
            }
        }
        val raw = prefs.getString(KEY_QUEUE, null)
        val stored = raw?.let { runCatching { json.decodeFromString<StoredQueue>(it) }.getOrNull() }
        val scalars = scalarPrefs?.takeIf { it.contains(KEY_INDEX) || it.contains(KEY_POSITION) } ?: prefs
        latest = stored?.takeIf { it.tracks.isNotEmpty() }?.let {
            Snapshot(it.tracks.map(StoredTrack::toSong),
                scalars.getInt(KEY_INDEX, it.legacyIndex ?: 0).coerceIn(it.tracks.indices),
                scalars.getLong(KEY_POSITION, it.legacyPositionMs ?: 0).coerceAtLeast(0))
        }
        loaded = true
        latest
    }

    private fun clear(durable: Boolean) = synchronized(lock) {
        generation++; pending = null; queueDirty = false; latest = null; loaded = true
        val sql = resolveSqlStore()
        if (sql != null) {
            runCatching {
                sql.putKvBlobsBatch(
                    KV_NAMESPACE,
                    KV_SCHEMA,
                    listOf(
                        FfiKvWriteOp(KEY_QUEUE, null),
                        FfiKvWriteOp(KEY_SCALAR, null),
                        FfiKvWriteOp(KEY_MIGRATED_PREFS, "1"),
                    ),
                )
                if (durable) sql.checkpointDurable()
            }
            if (::prefs.isInitialized) {
                prefs.edit().clear().let { if (durable) it.commit() else it.apply() }
                scalarPrefs?.takeIf { it !== prefs }?.edit()?.clear()?.let { if (durable) it.commit() else it.apply() }
            }
            return@synchronized
        }
        prefs.edit().clear().let { if (durable) it.commit() else it.apply() }
        scalarPrefs?.takeIf { it !== prefs }?.edit()?.clear()?.let { if (durable) it.commit() else it.apply() }
        Unit
    }
    fun clear() = clear(false)
    fun clearImmediately() = clear(true)

    @Serializable
    private data class StoredQueue(
        val tracks: List<StoredTrack>,
        /** Compatibility with queue snapshots written before scalar state was separated. */
        val index: Int? = null,
        /** Compatibility with queue snapshots written before scalar state was separated. */
        val positionMs: Long? = null,
    ) {
        val legacyIndex: Int? get() = index
        val legacyPositionMs: Long? get() = positionMs
    }

    @Serializable
    private data class StoredTrack(
        val id: String,
        val title: String,
        val artist: String,
        val artwork: String? = null,
        val auto: Boolean = false,
        val tier: String? = null,
        val entryId: String? = null,
        val local: String? = null,
        val path: String? = null,
        val duration: String? = null,
        val album: String? = null,
        val artistId: String? = null,
        val albumId: String? = null,
        val setVideoId: String? = null,
        val explicit: Boolean? = null,
        val video: Boolean = false,
        val videoOrigin: Boolean? = null,
        val sourceQuality: String? = null,
        val sourceHiRes: Boolean = false,
        val downloadFormat: String? = null,
        val radio: String? = null,
        val source: String? = null,
        val sourceType: String? = null,
        val sourceId: String? = null,
        val clipStartMs: Long? = null,
        val clipEndMs: Long? = null,
    ) {
        fun toSong(): Song {
            val resolvedTier = when (tier) {
                "USER_QUEUE" -> com.music.bitchord.data.model.QueueTier.USER_QUEUE
                "CONTEXT" -> com.music.bitchord.data.model.QueueTier.CONTEXT
                "APPEND_QUEUE" -> com.music.bitchord.data.model.QueueTier.APPEND_QUEUE
                "AUTOPLAY" -> com.music.bitchord.data.model.QueueTier.AUTOPLAY
                else -> if (auto) com.music.bitchord.data.model.QueueTier.AUTOPLAY else com.music.bitchord.data.model.QueueTier.CONTEXT
            }
            return Song(
                videoId = id,
                title = title,
                artist = artist,
                thumbnailUrl = artwork,
                durationText = duration,
                artistId = artistId,
                albumId = albumId,
                albumName = album,
                setVideoId = setVideoId,
                isExplicit = explicit,
                isVideo = video,
                isVideoOrigin = videoOrigin ?: video,
                sourceQuality = sourceQuality,
                sourceHiRes = sourceHiRes,
                queueTier = resolvedTier,
                queueEntryId = entryId,
                radioName = radio,
                playbackSource = source,
                playbackSourceType = sourceType?.let {
                    runCatching { com.music.bitchord.data.model.PlaybackSourceType.valueOf(it) }.getOrNull()
                },
                playbackSourceId = sourceId,
                localUri = local,
                downloadFormat = downloadFormat,
                localPath = path,
                clipStartMs = clipStartMs,
                clipEndMs = clipEndMs,
            )
        }

        companion object {
            fun from(song: Song) = StoredTrack(
                id = song.videoId,
                title = song.title,
                artist = song.artist,
                artwork = song.thumbnailUrl,
                auto = song.fromAutoplay,
                tier = song.queueTier.name,
                entryId = song.queueEntryId,
                local = song.localUri,
                path = song.localPath,
                duration = song.durationText,
                album = song.albumName,
                artistId = song.artistId,
                albumId = song.albumId,
                setVideoId = song.setVideoId,
                explicit = song.isExplicit,
                video = song.isVideo,
                videoOrigin = song.isVideoOrigin,
                sourceQuality = song.sourceQuality,
                sourceHiRes = song.sourceHiRes,
                downloadFormat = song.downloadFormat,
                radio = song.radioName,
                source = song.playbackSource,
                sourceType = song.playbackSourceType?.name,
                sourceId = song.playbackSourceId,
                clipStartMs = song.clipStartMs,
                clipEndMs = song.clipEndMs,
            )
        }
    }

    private const val KEEP_AHEAD = 50
    private const val PREFS_NAME = "bitchord_last_played"
    private const val SCALAR_PREFS_NAME = "bitchord_last_played_pos"
    private const val KV_NAMESPACE = "last_played"
    private const val KV_SCHEMA = 1
    private const val KEY_MIGRATED_PREFS = "_migrated_prefs_v1"
    private const val KEY_QUEUE = "queue"
    private const val KEY_SCALAR = "scalar"
    private const val KEY_INDEX = "index"
    private const val KEY_POSITION = "position"
}
