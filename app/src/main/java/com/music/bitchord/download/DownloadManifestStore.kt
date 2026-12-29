package com.music.bitchord.download

import android.os.SystemClock
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.music.bitchord.data.DebugLog as Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.music.bitchord.data.local.FastAudioTagReader
import com.music.bitchord.data.local.LocalLibraryIndex
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.StartupGate
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.DownloadQuality
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.playback.cache.AudioCache
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import uniffi.rechord_core.FfiKvWriteOp
import uniffi.rechord_core.StoreHandle
import java.io.OutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit


internal fun Downloads.initInternalImpl(context: Context) {
    val appCtx = context.applicationContext ?: context
    appContext = appCtx
    val legacyPrefs = appCtx.getSharedPreferences("bitchord_settings", Context.MODE_PRIVATE)
    val store = ReChordStoreBridge.store(appCtx)
    val outcome = when {
        store != null -> migrateLegacyDownloadPrefs(legacyPrefs, store)
        ReChordStoreBridge.dbFile(appCtx).isFile -> Downloads.MigrationOutcome.LOCK_WRITES
        else -> Downloads.MigrationOutcome.USE_PREFS
    }
    when (outcome) {
        Downloads.MigrationOutcome.USE_SQLITE -> {
            storeHandle = store
            legacyPrefsFallback = null
            writesLocked = false
        }
        Downloads.MigrationOutcome.USE_PREFS -> {
            storeHandle = null
            legacyPrefsFallback = legacyPrefs
            writesLocked = false
        }
        Downloads.MigrationOutcome.LOCK_WRITES -> {
            // Fail closed: database exists or marker read failed; never make emptied legacy
            // prefs writable or overwrite SQLite records with empty state.
            Log.w(TAG, "Downloads SQLite unavailable or marker check failed; locking writes for session")
            storeHandle = null
            legacyPrefsFallback = null
            writesLocked = true
            return
        }
    }

    val kvMap: Map<String, String> = if (outcome == Downloads.MigrationOutcome.USE_SQLITE && store != null) {
        val loaded = runCatching {
            store.getKvNamespace(KV_NAMESPACE).associate { it.itemKey to it.payloadJson }
        }
        if (loaded.isFailure) {
            Log.w(TAG, "Failed to load downloads from SQLite; locking writes for session", loaded.exceptionOrNull() ?: IllegalStateException("SQLite load failed"))
            // Fail closed: never overwrite saved download records with an empty map on SQLite read error.
            storeHandle = null
            legacyPrefsFallback = null
            writesLocked = true
            return
        }
        loaded.getOrThrow()
    } else {
        listOf(KEY_SAVED, KEY_SAVED_COPIES, KEY_SAVED_METADATA, KEY_SAVED_COLLECTIONS, KEY_PENDING_JOBS)
            .mapNotNull { k -> legacyPrefs.getString(k, null)?.let { k to it } }
            .toMap()
    }

    val loadedSaved = runCatching {
        json.decodeFromString(serializer, kvMap[KEY_SAVED] ?: "{}")
    }.getOrDefault(emptyMap())
    val loadedCopies = runCatching {
        json.decodeFromString(copiesSerializer, kvMap[KEY_SAVED_COPIES] ?: "{}")
    }.getOrDefault(emptyMap())
    val migratedCopies = migrateSavedCopies(loadedSaved, loadedCopies)
    val loadedMetadata = runCatching {
        json.decodeFromString(metadataSerializer, kvMap[KEY_SAVED_METADATA] ?: "{}")
    }.getOrDefault(emptyMap())
    val (auditedCopies, auditedMetadata) = pruneMismatchedDownloadLinks(migratedCopies, loadedMetadata)
    _savedCopies.value = auditedCopies
    _saved.value = derivePrimarySaved(auditedCopies)
    _savedMetadata.value = auditedMetadata
    if (auditedCopies != migratedCopies || auditedMetadata != loadedMetadata) {
        val healedCount = migratedCopies.values.sumOf { it.size } - auditedCopies.values.sumOf { it.size }
        Log.w(TAG, "self-healed $healedCount mismatched download link(s) on startup")
        synchronized(recordLock) {
            val activeStore = storeHandle
            if (activeStore != null) {
                runCatching {
                    activeStore.putKvBlobsBatch(
                        KV_NAMESPACE,
                        KV_SCHEMA,
                        listOf(
                            FfiKvWriteOp(KEY_SAVED, json.encodeToString(serializer, _saved.value)),
                            FfiKvWriteOp(KEY_SAVED_COPIES, json.encodeToString(copiesSerializer, auditedCopies)),
                            FfiKvWriteOp(KEY_SAVED_METADATA, json.encodeToString(metadataSerializer, auditedMetadata)),
                        ),
                    )
                }.onFailure { Log.w(TAG, "Failed to persist healed download records", it) }
            } else {
                legacyPrefsFallback?.edit()
                    ?.putString(KEY_SAVED, json.encodeToString(serializer, _saved.value))
                    ?.putString(KEY_SAVED_COPIES, json.encodeToString(copiesSerializer, auditedCopies))
                    ?.putString(KEY_SAVED_METADATA, json.encodeToString(metadataSerializer, auditedMetadata))
                    ?.apply()
            }
        }
    }
    _collections.value = runCatching {
        json.decodeFromString(collectionSerializer, kvMap[KEY_SAVED_COLLECTIONS] ?: "{}")
    }.getOrDefault(emptyMap())

    val restored = DownloadJobCodec.decode(kvMap[KEY_PENDING_JOBS])
    if (restored.isNotEmpty()) {
        synchronized(lock) {
            pendingJobs.clear()
            pending.clear()
            restored.forEach { job ->
                pendingJobs[job.videoId] = job
                pending[job.videoId] = Downloads.QueuedItem(job.toSong(), job.origin)
            }
        }
        _active.update { active -> active + restored.associate { it.videoId to DownloadState.Queued } }
        restored.forEach { DownloadSession.queued(it.toSong(), it.from, it.origin) }
        scheduleRecovery(appCtx)
        Log.d(TAG, "restored ${restored.size} pending download job(s)")
    }
    initializedCleanly = true
}

/**
 * Copies legacy download JSON blobs out of `bitchord_settings.xml` into SQLite WAL,
 * durably checkpoints SQLite BEFORE writing the migration marker and BEFORE removing
 * only the keys that were confirmed imported. Returns false on any I/O failure so the
 * caller stays on legacy prefs without writing partial SQLite state.
 */
internal fun Downloads.migrateLegacyDownloadPrefs(legacyPrefs: SharedPreferences, store: StoreHandle): Downloads.MigrationOutcome {
    val markerCheck = runCatching { store.getKvBlob(KV_NAMESPACE, KEY_MIGRATED_PREFS) }
    if (markerCheck.isFailure) return Downloads.MigrationOutcome.LOCK_WRITES
    if (markerCheck.getOrNull() != null) return Downloads.MigrationOutcome.USE_SQLITE

    val keys = listOf(
        KEY_SAVED,
        KEY_SAVED_COPIES,
        KEY_SAVED_METADATA,
        KEY_SAVED_COLLECTIONS,
        KEY_PENDING_JOBS,
    )
    // While the marker is absent, the app never writes to SQLite, so legacy prefs are
    // authoritative; overwriting any partial pre-marker rows recovers interrupted migrations.
    val dataOps = ArrayList<FfiKvWriteOp>(keys.size)
    val importedKeys = ArrayList<String>(keys.size)
    for (k in keys) {
        val raw = legacyPrefs.getString(k, null)
        if (!raw.isNullOrBlank()) {
            dataOps += FfiKvWriteOp(k, raw)
            importedKeys += k
        }
    }
    val markerCommitted = runCatching {
        if (dataOps.isNotEmpty()) {
            store.putKvBlobsBatch(KV_NAMESPACE, KV_SCHEMA, dataOps)
            store.checkpointDurable()
        }
        store.putKvBlob(KV_NAMESPACE, KEY_MIGRATED_PREFS, KV_SCHEMA, "1")
        true
    }.onFailure { Log.w(TAG, "Failed to migrate legacy download prefs to SQLite", it) }
        .getOrDefault(false)
    if (!markerCommitted) return Downloads.MigrationOutcome.USE_PREFS

    // Once the marker is committed, SQLite is authoritative. Only delete legacy prefs keys
    // if the post-marker durable checkpoint also succeeds.
    if (importedKeys.isNotEmpty()) {
        if (runCatching { store.checkpointDurable() }.isSuccess) {
            val editor = legacyPrefs.edit()
            importedKeys.forEach { editor.remove(it) }
            editor.apply()
        }
    }
    return Downloads.MigrationOutcome.USE_SQLITE
}


internal fun Downloads.persistPendingLockedImpl() {
    val encoded = DownloadJobCodec.encode(pendingJobs.values)
    val store = storeHandle
    if (store != null) {
        runCatching {
            store.putKvBlob(KV_NAMESPACE, KEY_PENDING_JOBS, KV_SCHEMA, encoded)
            store.checkpointDurable()
        }.onFailure { Log.w(TAG, "Failed to persist pending download jobs", it) }
    } else {
        legacyPrefsFallback?.edit()?.putString(KEY_PENDING_JOBS, encoded)?.commit()
    }
    // Nothing left to recover: stop the 15-minute safety net, or it would
    // wake the app for the rest of the install after the first download.
    if (pendingJobs.isEmpty()) {
        appContext?.let { context ->
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(RECOVERY_PERIODIC_WORK) }
        }
    }
}


internal fun Downloads.recordCollectionsImpl(update: (Map<String, SavedCollection>) -> Map<String, SavedCollection>) {
    synchronized(collectionLock) {
        val map = update(_collections.value)
        _collections.value = map
        val encoded = json.encodeToString(collectionSerializer, map)
        val store = storeHandle
        if (store != null) {
            runCatching {
                store.putKvBlob(KV_NAMESPACE, KEY_SAVED_COLLECTIONS, KV_SCHEMA, encoded)
            }.onFailure { Log.w(TAG, "Failed to persist download collections", it) }
        } else {
            legacyPrefsFallback?.edit()?.putString(KEY_SAVED_COLLECTIONS, encoded)?.apply()
        }
    }
}



/**
 * Record one file under every id it could be asked about.
 *
 * [asked] is the row the user tapped and [fetched] is what was actually
 * downloaded, and for a music video those are two different tracks. Filing
 * it under both is what lets the same song, found later through search,
 * still know it is already on the device. A stale id costs nothing: the
 * verification in [savedUri] prunes whichever one stops resolving.
 */
internal fun Downloads.rememberImpl(
    asked: Song,
    fetched: Song,
    uri: Uri,
    downloadFormat: String? = null,
    artworkUri: String? = null,
    relativeFolder: String = "",
    collectionId: String? = null,
    displayName: String? = null,
) {
    val ids = setOf(asked.videoId, fetched.videoId)
    val fileModifiedMillis = uri.takeIf { it.scheme == "file" }
        ?.path
        ?.let(::File)
        ?.lastModified()
        ?.takeIf { it > 0 }
    val existingAdded = ids.firstNotNullOfOrNull { _savedMetadata.value[it]?.dateAddedSeconds }
    val dateAddedSeconds = resolvedDownloadDates(existingAdded, fileModifiedMillis).first
        ?: System.currentTimeMillis() / 1_000
    val savedArtwork = uri.takeIf { it.scheme == "file" && it.lastPathSegment == "playlist.m3u8" }
        ?.path?.let(::File)?.parentFile
        ?.listFiles()?.firstOrNull { it.nameWithoutExtension == "cover" }
        ?.let(Uri::fromFile)?.toString()
    val album = fetched.albumName?.takeIf { it.isNotBlank() }
        ?: asked.albumName?.takeIf { it.isNotBlank() }
    val newCopy = SavedCopy(
        uri = uri.toString(),
        relativeFolder = relativeFolder.trim('/'),
        collectionId = collectionId,
        displayName = displayName,
    )
    val metaAsked = SavedSongMetadata(
        videoId = asked.videoId,
        title = asked.title,
        artist = asked.artist,
        thumbnailUrl = savedArtwork ?: artworkUri ?: asked.thumbnailUrl,
        durationText = asked.durationText,
        albumName = album,
        uri = uri.toString(),
        downloadFormat = downloadFormat,
        dateAddedSeconds = dateAddedSeconds,
        isExplicit = asked.isExplicit ?: fetched.isExplicit,
    )
    val metaFetched = SavedSongMetadata(
        videoId = fetched.videoId,
        title = fetched.title,
        artist = fetched.artist,
        thumbnailUrl = savedArtwork ?: artworkUri ?: fetched.thumbnailUrl,
        durationText = fetched.durationText,
        albumName = album,
        uri = uri.toString(),
        downloadFormat = downloadFormat,
        dateAddedSeconds = dateAddedSeconds,
        isExplicit = fetched.isExplicit ?: asked.isExplicit,
    )
    record(
        copies = { current ->
            val updated = current.toMutableMap()
            ids.forEach { id ->
                val existing = updated[id].orEmpty().filterNot { it.uri == newCopy.uri }
                updated[id] = existing + newCopy
            }
            updated
        },
        meta = {
            it + mapOf(asked.videoId to metaAsked, fetched.videoId to metaFetched)
        },
    )
}

internal fun Downloads.recordImpl(
    copies: (Map<String, List<SavedCopy>>) -> Map<String, List<SavedCopy>>,
    meta: (Map<String, SavedSongMetadata>) -> Map<String, SavedSongMetadata>,
) {
    synchronized(recordLock) {
        val copiesMap = _savedCopies.updateAndGet(copies)
        val savedMap = _saved.updateAndGet { derivePrimarySaved(copiesMap) }
        val metaMap = _savedMetadata.updateAndGet(meta)
        val savedJson = json.encodeToString(serializer, savedMap)
        val copiesJson = json.encodeToString(copiesSerializer, copiesMap)
        val metaJson = json.encodeToString(metadataSerializer, metaMap)
        val store = storeHandle
        if (store != null) {
            runCatching {
                store.putKvBlobsBatch(
                    KV_NAMESPACE,
                    KV_SCHEMA,
                    listOf(
                        FfiKvWriteOp(KEY_SAVED, savedJson),
                        FfiKvWriteOp(KEY_SAVED_COPIES, copiesJson),
                        FfiKvWriteOp(KEY_SAVED_METADATA, metaJson),
                    ),
                )
            }.onFailure { Log.w(TAG, "Failed to persist download records", it) }
        } else {
            legacyPrefsFallback?.edit()
                ?.putString(KEY_SAVED, savedJson)
                ?.putString(KEY_SAVED_COPIES, copiesJson)
                ?.putString(KEY_SAVED_METADATA, metaJson)
                ?.apply()
        }
    }
}



/**
 * Propagates edited tag/artwork metadata into persisted download records so downloaded tracks
 * reflect edits immediately without waiting for a rescan.
 */
internal fun Downloads.updateSavedSongMetadataImpl(updated: Song, includeArtwork: Boolean = false) =
    updateSavedSongsMetadataImpl(listOf(updated), includeArtwork = includeArtwork)

/** Batch-propagates edited tag (and optionally artwork) metadata into persisted download records in one write. */
internal fun Downloads.updateSavedSongsMetadataImpl(updatedSongs: Collection<Song>, includeArtwork: Boolean = false) {
    if (updatedSongs.isEmpty()) return
    val byVideoId = HashMap<String, Song>(updatedSongs.size)
    val byLocalUri = HashMap<String, Song>(updatedSongs.size)
    for (song in updatedSongs) {
        byVideoId[song.videoId] = song
        if (song.clipStartMs == null && !song.localUri.isNullOrBlank()) {
            byLocalUri[song.localUri!!] = song
        }
    }
    synchronized(recordLock) {
        var anyChanged = false
        val updatedMeta = _savedMetadata.updateAndGet { map ->
            var localChanged = false
            val next = map.mapValues { (k, meta) ->
                val updated = byVideoId[k] ?: byLocalUri[meta.uri]
                if (updated != null) {
                    val titleOrArtistEdited = updated.title != meta.title || updated.artist != meta.artist
                    val patched = meta.copy(
                        title = updated.title,
                        artist = updated.artist,
                        albumName = updated.albumName,
                        thumbnailUrl = if (includeArtwork) {
                            updated.localAlbumArtwork ?: updated.thumbnailUrl
                        } else {
                            meta.thumbnailUrl
                        },
                        customTagged = meta.customTagged || titleOrArtistEdited,
                    )
                    if (patched != meta) localChanged = true
                    patched
                } else {
                    meta
                }
            }
            if (localChanged) {
                anyChanged = true
                next
            } else {
                map
            }
        }
        if (!anyChanged) return
        val encoded = json.encodeToString(metadataSerializer, updatedMeta)
        val store = storeHandle
        if (store != null) {
            runCatching {
                store.putKvBlob(KV_NAMESPACE, KEY_SAVED_METADATA, KV_SCHEMA, encoded)
            }.onFailure { Log.w(TAG, "Failed to persist updated download metadata", it) }
        } else {
            legacyPrefsFallback?.edit()?.putString(KEY_SAVED_METADATA, encoded)?.apply()
        }
    }
}



/**
 * The badge of the stored offline package, not of the manifest it was fetched as.
 *
 * DASH is rewritten into the same `playlist.m3u8` + fMP4 package as HLS (see
 * [OfflineDash]), so calling that row "DASH" describes the origin rather than
 * the bytes on disk and contradicts what the app can actually open.
 */
internal fun offlinePackageBadge(dash: Boolean): String {
    @Suppress("UNUSED_PARAMETER")
    val sourceWasDash = dash
    return "HLS"
}

/** True when the id has a saved record whose file still exists. */
internal fun alreadyDownloaded(saved: Map<String, String>, id: String, exists: (String) -> Boolean): Boolean =
    saved[id]?.let(exists) == true

/**
 * True only when [uri] is the file already recorded for [videoId]. A file with
 * the same sanitised artist/title but no record for this id belongs to a
 * different recording until proven otherwise.
 */
internal fun isOwnedDownload(
    videoId: String,
    uri: String,
    saved: Map<String, String>,
    copies: Map<String, List<SavedCopy>> = emptyMap(),
): Boolean = saved[videoId] == uri || copies[videoId].orEmpty().any { it.uri == uri }

@kotlinx.serialization.Serializable
data class DownloadOrigin(
    val collectionId: String? = null,
    val title: String? = null,
    val isPlaylist: Boolean = false,
)

internal fun displayNamesByUri(
    copies: Map<String, List<SavedCopy>>,
): Map<String, String> = buildMap {
    copies.values.forEach { list ->
        list.forEach { copy ->
            copy.displayName?.takeIf(String::isNotBlank)?.let { put(copy.uri, it) }
        }
    }
}

@kotlinx.serialization.Serializable
data class SavedCopy(
    val uri: String,
    val relativeFolder: String = "",
    val collectionId: String? = null,
    val displayName: String? = null,
)

internal fun migrateSavedCopies(
    saved: Map<String, String>,
    persisted: Map<String, List<SavedCopy>>,
): Map<String, List<SavedCopy>> {
    if (saved.isEmpty()) return persisted
    val merged = persisted.toMutableMap()
    saved.forEach { (id, uri) ->
        if (merged[id].isNullOrEmpty()) {
            merged[id] = listOf(SavedCopy(uri = uri, relativeFolder = "", collectionId = null))
        }
    }
    return merged
}

internal fun derivePrimarySaved(copies: Map<String, List<SavedCopy>>): Map<String, String> =
    copies.mapNotNull { (id, list) -> list.firstOrNull()?.let { id to it.uri } }.toMap()

@kotlinx.serialization.Serializable
internal data class SavedSongMetadata(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    /**
     * What release this track is off, when the row it was downloaded from knew.
     *
     * Added after the fact and defaulted, so a record written before it existed
     * still decodes — those entries come back with a null album and are filled
     * in from the file's own tags instead, see LocalMediaRepository.
     */
    val albumName: String? = null,
    val uri: String,
    val downloadFormat: String? = null,
    /** Stable creation time for downloads that MediaStore does not index. */
    val dateAddedSeconds: Long? = null,
    /** Set true when the user manually edited the track's title/artist tags without renaming the file. */
    val customTagged: Boolean = false,
    /** Explicit/clean edition flag when known at download time, guarding cross-videoId aliasing. */
    val isExplicit: Boolean? = null,
)

/**
 * Dates for a downloaded file-backed row.
 *
 * Old metadata has no persisted creation time, so the file timestamp is the
 * only honest migration value. From then on the persisted value stays fixed,
 * while modified time continues to follow the file on disk.
 */
internal fun resolvedDownloadDates(
    persistedAddedSeconds: Long?,
    fileModifiedMillis: Long?,
): Pair<Long?, Long?> {
    val modifiedSeconds = fileModifiedMillis?.takeIf { it > 0 }?.div(1_000)
    return (persistedAddedSeconds ?: modifiedSeconds) to modifiedSeconds
}

/** Format labels used in ReChord's Downloads list. */
internal fun StreamFormat.downloadBadge(): String? {
    val resolvedCodec = codec?.trim().orEmpty()
    val resolvedKbps = kbps
    return when {
        isDolbyAtmos -> "DOLBY"
        resolvedCodec.equals("flac", ignoreCase = true) ||
            resolvedCodec.equals("x-flac", ignoreCase = true) -> "FLAC"
        resolvedCodec.equals("alac", ignoreCase = true) -> "ALAC"
        resolvedCodec.equals("wav", ignoreCase = true) -> "WAV"
        resolvedKbps != null && resolvedKbps > 0 && resolvedCodec.isNotEmpty() ->
            "${resolvedCodec.uppercase(Locale.ROOT)} · $resolvedKbps kbps"
        else -> null
    }
}

/**
 * YouTube does not expose a named quality tier once the resolved file has been
 * saved, so retain the concrete codec/container choice and bitrate alongside
 * the download. This is display metadata only: the bytes are still the exact
 * WebM/Opus or MP4/AAC rendition returned by YouTube.
 */
internal fun youtubeDownloadBadge(extension: String, kbps: Int): String? {
    if (kbps <= 0) return null
    val codec = if (extension.equals("m4a", ignoreCase = true)) "AAC" else "OPUS"
    return "$codec · $kbps kbps"
}

/** Recover display metadata for private YouTube downloads made before it was persisted. */
internal fun legacyYoutubeDownloadBadge(context: Context, uri: Uri): String? {
    if (!uri.lastPathSegment.orEmpty().substringBefore('?').endsWith(".webm", ignoreCase = true)) {
        return null
    }
    val bitsPerSecond = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
        } finally {
            retriever.release()
        }
    }.getOrNull() ?: return null
    val kbps = ((bitsPerSecond + 500L) / 1_000L).toInt()
    return youtubeDownloadBadge("webm", kbps)
}

/**
 * What a batch download was asked for as a whole.
 *
 * Built by whichever surface the tap came from — a release page's own download
 * button, a shelf card's menu — because that surface is the only thing that
 * knows the answer, and by the time the tracks reach the queue they are forty
 * unrelated rows. Null everywhere a single track is downloaded on its own,
 * which is the honest answer there: one song off an album is not the album.
 */
data class DownloadTarget(
    /**
     * What this release is filed under: its browse id where it has one, so the
     * same album downloaded twice is one entry rather than two.
     */
    val id: String,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    /** Playlists and albums are grouped alike but not billed alike. */
    val playlist: Boolean = false,
) {
    fun toOrigin(): DownloadOrigin = DownloadOrigin(
        collectionId = id,
        title = title,
        isPlaylist = playlist,
    )
}

/**
 * A release the record says was downloaded whole, as it is written down.
 *
 * Only the tracks' ids, not the tracks: a [Song] is a wide row full of things
 * that go stale — like state, autoplay provenance, a resolved local path — and
 * a second copy of one per release is a second copy to keep in step. The songs
 * are looked up out of what the Downloads page already read off disk instead;
 * see [Downloads.collectionsAmong].
 */
@kotlinx.serialization.Serializable
data class SavedCollection(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val playlist: Boolean = false,
    /** In the order the page listed them, which is the order to play them in. */
    val videoIds: List<String> = emptyList(),
)

/** A [SavedCollection] with its surviving tracks attached, ready to draw. */
data class DownloadedCollection(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val playlist: Boolean,
    val songs: List<Song>,
)


/**
 * Whether [this], or anything it was caused by, is the filesystem saying the
 * destination is full.
 *
 * Worth telling apart from every other download failure: a full device is not a
 * connection problem, and reporting it as one sends the listener to check their
 * Wi-Fi while the answer is a storage setting. The message text is the only
 * signal that survives the layers between `write` and here — `IOException` does
 * not carry the errno — so the cause chain is walked looking for the forms
 * Linux and Android actually produce.
 */
internal fun Throwable.isOutOfSpace(): Boolean {
    var cause: Throwable? = this
    val seen = HashSet<Throwable>()
    while (cause != null && seen.add(cause)) {
        val message = cause.message?.lowercase(Locale.ROOT).orEmpty()
        if (message.contains("enospc") ||
            message.contains("no space left") ||
            message.contains("not enough space")
        ) {
            return true
        }
        cause = cause.cause
    }
    return false
}

/** What to tell the listener about [failure], or null when it is not a storage fault. */
internal fun storageFailureMessage(failure: Throwable): String? =
    if (failure.isOutOfSpace()) "Not enough free storage to finish this download" else null

/** How long after asking for the service a recovery run still treats it as starting. */
internal const val SERVICE_START_GRACE_MS = 15_000L

/**
 * Whether a recovery run should stand down: the service is alive in this
 * process, or this process asked for it within [SERVICE_START_GRACE_MS] (its
 * onCreate may simply not have run yet). A failed ask clears the timestamp,
 * so a refused start never suppresses recovery.
 */
internal fun shouldSkipRecovery(serviceAlive: Boolean, requestedAtMs: Long, nowMs: Long): Boolean =
    serviceAlive || (requestedAtMs > 0L && nowMs - requestedAtMs in 0 until SERVICE_START_GRACE_MS)
