package com.music.bitchord.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.withCorrectedType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import uniffi.rechord_core.StoreHandle

/**
 * Device-local search history, stored solely in Rust SQLite (`kv_blobs` namespace
 * `search_history`), with serialized off-main-thread persistence, pre-load mutation
 * replay (so early searches never overwrite unloaded disk history), and non-destructive
 * one-time import from legacy `bitchord_settings` SharedPreferences / Backup restores.
 */
object SearchHistory {

    /** Deep enough to be useful, shallow enough that the list stays scannable. */
    private const val MAX_ENTRIES = 20
    private const val KV_NAMESPACE = "search_history"
    private const val KV_KEY_RECENT = "recent"
    private const val KV_KEY_ADDON = "addon_recent"
    private const val SCHEMA = 1

    private val lock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SearchHistoryEntity.serializer())
    private val addonSerializer = ListSerializer(String.serializer())

    @Volatile private var appContext: Context? = null
    @Volatile private var legacyPrefs: SharedPreferences? = null
    private var testStore: StoreHandle? = null
    private var loaded = false
    private var reloadInFlight = false
    private var reloadSeq = 0L
    private var recentGen = 0L
    private var addonGen = 0L
    private val pendingRecentOps = ArrayList<(List<SearchHistoryEntity>) -> List<SearchHistoryEntity>>()
    private val pendingAddonOps = ArrayList<(List<String>) -> List<String>>()

    private val _recent = MutableStateFlow<List<SearchHistoryEntity>>(emptyList())

    /** Most recent first. */
    val recent: StateFlow<List<SearchHistoryEntity>> = _recent.asStateFlow()

    private val _addonRecent = MutableStateFlow<List<String>>(emptyList())

    /** What was typed into the Addons search, most recent first. */
    val addonRecent: StateFlow<List<String>> = _addonRecent.asStateFlow()

    fun recordAddonQuery(query: String) {
        val text = query.trim()
        if (text.isEmpty()) return
        mutateAddon { current ->
            (listOf(text) + current.filterNot { it.equals(text, ignoreCase = true) }).take(MAX_ENTRIES)
        }
    }

    fun removeAddonQuery(query: String) = mutateAddon { current ->
        current.filterNot { it == query }
    }

    fun clearAddonQueries() = mutateAddon { emptyList() }

    private fun mutateAddon(op: (List<String>) -> List<String>) {
        var triggerRetryReload = false
        val toPersist: Pair<Long, List<String>>? = synchronized(lock) {
            val next = op(_addonRecent.value)
            _addonRecent.value = next
            if (!loaded) {
                pendingAddonOps.add(op)
                if (!reloadInFlight && (appContext != null || testStore != null)) {
                    triggerRetryReload = true
                }
                null
            } else {
                val gen = ++addonGen
                gen to next
            }
        }
        if (triggerRetryReload) {
            reloadInternal(beforeDiskRead = null)
        } else if (toPersist != null) {
            scheduleAddonPersist(toPersist.first, toPersist.second)
        }
    }

    private fun scheduleAddonPersist(gen: Long, value: List<String>) {
        ioScope.launch {
            if (synchronized(lock) { addonGen != gen }) return@launch
            val store = activeStore() ?: return@launch
            runCatching {
                if (value.isEmpty()) {
                    store.deleteKvBlob(KV_NAMESPACE, KV_KEY_ADDON)
                } else {
                    store.putKvBlob(KV_NAMESPACE, KV_KEY_ADDON, SCHEMA, json.encodeToString(addonSerializer, value))
                }
            }
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext ?: context
        synchronized(lock) {
            appContext = ctx
            legacyPrefs = ctx.getSharedPreferences("bitchord_settings", Context.MODE_PRIVATE)
            testStore = null
            loaded = false
        }
        reload()
    }

    /** Test helper to exercise async cold-start loading and record-before-load replay deterministically. */
    internal fun initForTesting(
        store: StoreHandle,
        beforeDiskRead: (() -> Unit)? = null,
    ): Job {
        synchronized(lock) {
            appContext = null
            legacyPrefs = null
            testStore = store
            loaded = false
            reloadInFlight = false
            reloadSeq++
            recentGen++
            addonGen++
            pendingRecentOps.clear()
            pendingAddonOps.clear()
            _recent.value = emptyList()
            _addonRecent.value = emptyList()
        }
        return reloadInternal(beforeDiskRead)
    }

    internal fun clearTestStore() {
        synchronized(lock) {
            testStore = null
            loaded = false
            reloadInFlight = false
            reloadSeq++
            pendingRecentOps.clear()
            pendingAddonOps.clear()
            _recent.value = emptyList()
            _addonRecent.value = emptyList()
        }
    }

    /**
     * Re-reads the list off disk (SQLite) on a serialized IO lane, ingesting any legacy or
     * Backup-imported keys present in `bitchord_settings` SharedPreferences without ever
     * erasing existing SQLite history when an older backup omits those keys, and replaying
     * any mutations made while the initial load was in flight.
     */
    fun reload() {
        reloadInternal(beforeDiskRead = null, resetLoaded = true)
    }

    private fun reloadInternal(beforeDiskRead: (() -> Unit)?, resetLoaded: Boolean = false): Job {
        val mySeq: Long
        val startRecentGen: Long
        val startAddonGen: Long
        synchronized(lock) {
            if (resetLoaded) loaded = false
            mySeq = ++reloadSeq
            reloadInFlight = true
            startRecentGen = recentGen
            startAddonGen = addonGen
        }
        return ioScope.launch {
            try {
                beforeDiskRead?.invoke()
                if (appContext != null) {
                    ReChordStoreBridge.awaitMigrationOffMainThread()
                }
                val store = activeStore() ?: return@launch
                val prefs = legacyPrefs

                // Ingest legacy v1.33.0 or Backup/ReplaySync-imported search history only when explicitly present.
                if (prefs != null && (prefs.contains(KEY_HISTORY) || prefs.contains(KEY_ADDON_HISTORY))) {
                    val hasRecent = prefs.contains(KEY_HISTORY)
                    val hasAddon = prefs.contains(KEY_ADDON_HISTORY)
                    val importedRecent = if (hasRecent) prefs.getString(KEY_HISTORY, null) else null
                    val importedAddon = if (hasAddon) prefs.getString(KEY_ADDON_HISTORY, null) else null
                    runCatching {
                        if (hasRecent) {
                            if (!importedRecent.isNullOrBlank()) {
                                store.putKvBlob(KV_NAMESPACE, KV_KEY_RECENT, SCHEMA, importedRecent)
                            } else {
                                store.deleteKvBlob(KV_NAMESPACE, KV_KEY_RECENT)
                            }
                        }
                        if (hasAddon) {
                            if (!importedAddon.isNullOrBlank()) {
                                store.putKvBlob(KV_NAMESPACE, KV_KEY_ADDON, SCHEMA, importedAddon)
                            } else {
                                store.deleteKvBlob(KV_NAMESPACE, KV_KEY_ADDON)
                            }
                        }
                        prefs.edit().remove(KEY_HISTORY).remove(KEY_ADDON_HISTORY).apply()
                    }
                }

                val recentRead = runCatching { store.getKvBlob(KV_NAMESPACE, KV_KEY_RECENT) }
                val addonRead = runCatching { store.getKvBlob(KV_NAMESPACE, KV_KEY_ADDON) }
                if (recentRead.isFailure || addonRead.isFailure) {
                    // Keep loaded=false and pending ops queued so a transient read error never treats
                    // existing saved history as empty and overwrites it on the next search.
                    return@launch
                }
                val recentRaw = recentRead.getOrNull()
                val diskRecent = runCatching {
                    json.decodeFromString(serializer, recentRaw ?: "[]")
                        .map { it.withCorrectedType() }
                }.getOrDefault(emptyList())

                val addonRaw = addonRead.getOrNull()
                val diskAddon = runCatching {
                    json.decodeFromString(addonSerializer, addonRaw ?: "[]")
                }.getOrDefault(emptyList())

                val persistRecentAfterReplay: Pair<Long, List<SearchHistoryEntity>>?
                val persistAddonAfterReplay: Pair<Long, List<String>>?
                synchronized(lock) {
                    // Only the latest reload sequence may publish & mark loaded=true, preventing an
                    // older reload from racing with a newer restore reload.
                    if (reloadSeq != mySeq) return@launch
                    loaded = true
                    if (pendingRecentOps.isNotEmpty()) {
                        var acc = diskRecent
                        for (op in pendingRecentOps) acc = op(acc)
                        pendingRecentOps.clear()
                        _recent.value = acc
                        val gen = ++recentGen
                        persistRecentAfterReplay = gen to acc
                    } else if (recentGen == startRecentGen) {
                        _recent.value = diskRecent
                        persistRecentAfterReplay = null
                    } else {
                        persistRecentAfterReplay = null
                    }

                    if (pendingAddonOps.isNotEmpty()) {
                        var acc = diskAddon
                        for (op in pendingAddonOps) acc = op(acc)
                        pendingAddonOps.clear()
                        _addonRecent.value = acc
                        val gen = ++addonGen
                        persistAddonAfterReplay = gen to acc
                    } else if (addonGen == startAddonGen) {
                        _addonRecent.value = diskAddon
                        persistAddonAfterReplay = null
                    } else {
                        persistAddonAfterReplay = null
                    }
                }

                if (persistRecentAfterReplay != null) {
                    scheduleRecentPersist(persistRecentAfterReplay.first, persistRecentAfterReplay.second)
                }
                if (persistAddonAfterReplay != null) {
                    scheduleAddonPersist(persistAddonAfterReplay.first, persistAddonAfterReplay.second)
                }
            } finally {
                synchronized(lock) {
                    if (reloadSeq == mySeq) reloadInFlight = false
                }
            }
        }
    }

    private fun activeStore(): StoreHandle? =
        testStore ?: appContext?.let { ReChordStoreBridge.store(it) }

    /** Exports current search history in the Backup/ReplaySync key format without dual-writing prefs. */
    internal fun exportForBackup(): Map<String, String> {
        val out = LinkedHashMap<String, String>(2)
        val recentList = _recent.value
        if (recentList.isNotEmpty()) {
            out[KEY_HISTORY] = json.encodeToString(serializer, recentList)
        }
        val addonList = _addonRecent.value
        if (addonList.isNotEmpty()) {
            out[KEY_ADDON_HISTORY] = json.encodeToString(addonSerializer, addonList)
        }
        return out
    }

    /**
     * Records [entity], or moves it back to the top if it's already there.
     * Matching is by id so re-tapping an existing entity updates its timestamp.
     */
    fun record(entity: SearchHistoryEntity) = mutateRecent { current ->
        val deduped = current.filterNot { it.id.equals(entity.id, ignoreCase = true) }
        (listOf(entity) + deduped).take(MAX_ENTRIES)
    }

    fun remove(id: String) = mutateRecent { current ->
        current.filterNot { it.id.equals(id, ignoreCase = true) }
    }

    fun clear() = mutateRecent { emptyList() }

    private fun mutateRecent(op: (List<SearchHistoryEntity>) -> List<SearchHistoryEntity>) {
        var triggerRetryReload = false
        val toPersist: Pair<Long, List<SearchHistoryEntity>>? = synchronized(lock) {
            val next = op(_recent.value)
            _recent.value = next
            if (!loaded) {
                pendingRecentOps.add(op)
                if (!reloadInFlight && (appContext != null || testStore != null)) {
                    triggerRetryReload = true
                }
                null
            } else {
                val gen = ++recentGen
                gen to next
            }
        }
        if (triggerRetryReload) {
            reloadInternal(beforeDiskRead = null)
        } else if (toPersist != null) {
            scheduleRecentPersist(toPersist.first, toPersist.second)
        }
    }

    private fun scheduleRecentPersist(gen: Long, value: List<SearchHistoryEntity>) {
        ioScope.launch {
            if (synchronized(lock) { recentGen != gen }) return@launch
            val store = activeStore() ?: return@launch
            runCatching {
                if (value.isEmpty()) {
                    store.deleteKvBlob(KV_NAMESPACE, KV_KEY_RECENT)
                } else {
                    store.putKvBlob(KV_NAMESPACE, KV_KEY_RECENT, SCHEMA, json.encodeToString(serializer, value))
                }
            }
        }
    }

    private const val KEY_HISTORY = "search_history"
    private const val KEY_ADDON_HISTORY = "addon_search_history"
}
