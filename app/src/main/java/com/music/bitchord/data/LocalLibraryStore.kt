package com.music.bitchord.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.music.bitchord.data.model.Song
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.encodeToString
import uniffi.rechord_core.FfiLocalIndexMeta
import uniffi.rechord_core.FfiLocalRejectedRecord
import uniffi.rechord_core.FfiLocalTrackRecord

@Serializable
internal data class LocalIndexCachedEntry(
    val song: Song,
    val lastModifiedMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val coverSignature: String = "",
    val artworkRevisionVersion: Int = 0,
    val tagSchemaVersion: Int = 0,
)

@Serializable
internal data class LocalIndexFileRevision(val modifiedMs: Long, val sizeBytes: Long)

@Serializable
internal data class LocalIndexSavedV2(
    val source: String,
    val mediaStoreSignature: String? = null,
    val entries: List<LocalIndexCachedEntry> = emptyList(),
    val rejectedFiles: Map<String, LocalIndexFileRevision> = emptyMap(),
    val cueSignature: String = "",
    val cueExpansion: PlaylistFileParser.CueExpansionPlan? = null,
) {
    fun publishedSongs(): List<Song> {
        val raw = entries.map { it.song }
        return cueExpansion?.applyTo(raw) ?: raw
    }
}

@Serializable
internal data class LocalIndexSavedV1(
    val source: String,
    val songs: List<Song>,
)

/**
 * Streaming JSON persistence and v1 -> v2 migration for the Local Music index.
 * Uses [AtomicFile] and buffered streams so large libraries never allocate a giant
 * JSON string in memory or leave half-written index files on crash.
 */
internal object LocalLibraryStore {
    private const val INDEX_V2_NAME = "local-music-index-v2.json"
    private const val INDEX_V1_NAME = "local-music-index-v1.json"
    private const val KV_NAMESPACE = "local_library_index"
    private const val KV_KEY_V2 = "v2"
    private val json = Json { ignoreUnknownKeys = true }

    private fun fileV2(context: Context) = AtomicFile(File(context.filesDir, INDEX_V2_NAME))
    private fun fileV1(context: Context) = File(context.filesDir, INDEX_V1_NAME)

    fun hasPersistedNonEmptyIndex(context: Context): Boolean = runCatching {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        val v2File = File(context.filesDir, INDEX_V2_NAME)
        if (fileHasIndexedEntries(v2File)) return@runCatching true
        val rustBlob = ReChordStoreBridge.store(context)?.getKvBlob(KV_NAMESPACE, KV_KEY_V2)
        if (!rustBlob.isNullOrBlank() && rustBlob.contains("\"videoId\"")) return@runCatching true
        fileHasIndexedEntries(File("${v2File.path}.bak")) ||
            fileHasIndexedEntries(fileV1(context))
    }.getOrDefault(false)

    /** Sub-millisecond SQLite FTS5 search over indexed local tracks when the Rust store is populated. */
    fun searchLocalTracksFts(
        context: Context,
        sourceKey: String,
        query: String,
        limit: Int = 200,
    ): List<Song>? {
        val store = ReChordStoreBridge.store(context) ?: return null
        val rows = runCatching {
            store.searchLocalTracksFts(sourceKey, query, limit.toLong())
        }.getOrNull() ?: return null
        return rows.mapNotNull { raw ->
            runCatching { json.decodeFromString(Song.serializer(), raw) }.getOrNull()
        }
    }

    private fun fileHasIndexedEntries(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        // Fast streaming check for at least one persisted Song ("videoId") without allocating a JSON DOM.
        val needle = "\"videoId\"".toByteArray(Charsets.UTF_8)
        file.inputStream().buffered(8 * 1024).use { input ->
            var matched = 0
            while (true) {
                val b = input.read()
                if (b == -1) return false
                if (b.toByte() == needle[matched]) {
                    matched++
                    if (matched == needle.size) return true
                } else {
                    matched = if (b.toByte() == needle[0]) 1 else 0
                }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun readFromDisk(context: Context, currentSourceKey: () -> String): LocalIndexSavedV2? {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        val v2File = File(context.filesDir, INDEX_V2_NAME)
        val store = ReChordStoreBridge.store(context)

        // File-wins-if-present invariant (H2): prefer existing v2 JSON if unmigrated or newer fallback.
        if (v2File.isFile) {
            val v2 = try {
                fileV2(context).openRead().use { input ->
                    BufferedInputStream(input, 16 * 1024).use { buffered ->
                        json.decodeFromStream(LocalIndexSavedV2.serializer(), buffered)
                    }
                }
            } catch (e: Throwable) {
                if (e !is java.io.FileNotFoundException) {
                    Log.w("LocalLibraryStore", "Failed to read local index v2: ${e::class.simpleName}")
                }
                null
            }
            if (v2 != null) return v2
        }

        if (store != null) {
            val fromRust = runCatching {
                val raw = store.getKvBlob(KV_NAMESPACE, KV_KEY_V2) ?: return@runCatching null
                json.decodeFromString(LocalIndexSavedV2.serializer(), raw)
            }.getOrNull()
            if (fromRust != null) return fromRust
        } else {
            // SQLite unavailable (M2): fall back to `.bak` backup created during migration.
            val bakFile = File("${v2File.path}.bak")
            if (bakFile.isFile) {
                val fromBak = runCatching {
                    bakFile.inputStream().use { input ->
                        BufferedInputStream(input, 16 * 1024).use { buffered ->
                            json.decodeFromStream(LocalIndexSavedV2.serializer(), buffered)
                        }
                    }
                }.getOrNull()
                if (fromBak != null) return fromBak
            }
        }

        // Migrate v1 cache seamlessly so existing users see their library immediately.
        val v1File = fileV1(context)
        if (v1File.exists()) {
            val v1 = try {
                v1File.inputStream().use { input ->
                    BufferedInputStream(input, 16 * 1024).use { buffered ->
                        json.decodeFromStream(LocalIndexSavedV1.serializer(), buffered)
                    }
                }
            } catch (_: Throwable) {
                null
            }
            if (v1 != null) {
                return LocalIndexSavedV2(
                    source = currentSourceKey(),
                    entries = v1.songs.map { song ->
                        LocalIndexCachedEntry(
                            song = song,
                            lastModifiedMs = (song.localDateModifiedSeconds ?: 0L) * 1_000L,
                        )
                    },
                )
            }
        }
        return null
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun writeToDisk(
        context: Context,
        saved: LocalIndexSavedV2,
        canCommit: () -> Boolean,
        commitUnderLock: (commit: () -> Unit) -> Boolean,
    ): Boolean {
        if (!canCommit()) return false
        val store = ReChordStoreBridge.store(context)
        if (store != null) {
            var commitRejected = false
            val savedToRust = runCatching {
                val payload = json.encodeToString(LocalIndexSavedV2.serializer(), saved)
                val committed = commitUnderLock {
                    store.putKvBlob(KV_NAMESPACE, KV_KEY_V2, 2, payload)
                    syncIndexedSqliteTables(store, saved)
                }
                if (!committed) {
                    commitRejected = true
                    return@runCatching false
                }
                // Retire stale v2/v1 JSON files once SQLite commit succeeds.
                runCatching { fileV2(context).delete() }
                runCatching {
                    val v1 = fileV1(context)
                    if (v1.exists()) v1.delete()
                }
                true
            }.onFailure { e ->
                Log.w("LocalLibraryIndex", "Rust SQLite write fell back to file: ${e::class.simpleName}")
            }.getOrDefault(false)
            if (savedToRust) return true
            if (commitRejected) return false
            // Clear stale SQLite row before falling back to file so newer file is never shadowed (H2).
            runCatching { store.deleteKvBlob(KV_NAMESPACE, KV_KEY_V2) }
        }
        val atomic = fileV2(context)
        return try {
            val stream = atomic.startWrite()
            try {
                // Stream directly to disk instead of building a giant in-memory JSON String
                // (avoids OutOfMemoryError on 8,000+ track libraries).
                val buffered = BufferedOutputStream(stream, 16 * 1024)
                json.encodeToStream(LocalIndexSavedV2.serializer(), saved, buffered)
                buffered.flush()
                val committed = commitUnderLock { atomic.finishWrite(stream) }
                if (!committed) {
                    atomic.failWrite(stream)
                    return false
                }
                // Retire legacy v1 index once v2 is safely committed so a future corrupt v2
                // never resurrects a stale pre-migration library snapshot.
                runCatching {
                    val v1 = fileV1(context)
                    if (v1.exists()) v1.delete()
                }
            } catch (e: Throwable) {
                atomic.failWrite(stream)
                throw e
            }
            true
        } catch (e: Exception) {
            Log.w("LocalLibraryIndex", "Could not save Local Music index", e)
            false
        } catch (e: OutOfMemoryError) {
            Log.w("LocalLibraryIndex", "Out of memory saving Local Music index", e)
            false
        }
    }

    fun deleteFiles(context: Context) {
        runCatching {
            val store = ReChordStoreBridge.store(context)
            store?.clearKvNamespace(KV_NAMESPACE)
            store?.clearLocalLibrary(null)
        }
        fileV2(context).delete()
        runCatching { File(context.filesDir, "$INDEX_V2_NAME.bak").delete() }
        fileV1(context).delete()
    }

    private fun syncIndexedSqliteTables(
        store: uniffi.rechord_core.StoreHandle,
        saved: LocalIndexSavedV2,
    ) {
        runCatching {
            val meta = FfiLocalIndexMeta(
                sourceKey = saved.source,
                mediaStoreSignature = saved.mediaStoreSignature,
                cueSignature = saved.cueSignature,
                cueExpansionJson = saved.cueExpansion?.let {
                    json.encodeToString(PlaylistFileParser.CueExpansionPlan.serializer(), it)
                },
                updatedAtMs = System.currentTimeMillis(),
            )
            val tracks = saved.entries.map { entry ->
                val s = entry.song
                FfiLocalTrackRecord(
                    stableKey = LocalLibraryIndex.songStableKey(s),
                    sourceKey = saved.source,
                    title = s.title,
                    artist = s.artist,
                    album = s.albumName.orEmpty(),
                    albumArtist = s.localAlbumArtist.orEmpty(),
                    genre = s.localGenre.orEmpty(),
                    year = s.normalizedYear(),
                    releaseDateKey = s.normalizedReleaseDateKey(),
                    durationMs = (parseDurationSeconds(s.durationText) ?: 0) * 1000L,
                    sampleRateHz = s.normalizedSampleRateHz(),
                    bitsPerSample = s.normalizedBitsPerSample(),
                    dateAddedSec = s.normalizedDateAddedSeconds(),
                    lastModifiedMs = entry.lastModifiedMs,
                    sizeBytes = entry.sizeBytes,
                    folderPath = s.normalizedFolderPath().orEmpty(),
                    coverSignature = entry.coverSignature,
                    artworkRevision = entry.artworkRevisionVersion,
                    tagSchemaVersion = entry.tagSchemaVersion,
                    songJson = json.encodeToString(Song.serializer(), s),
                )
            }
            val rejected = saved.rejectedFiles.entries.map { (k, rev) ->
                FfiLocalRejectedRecord(
                    fileKey = k,
                    modifiedMs = rev.modifiedMs,
                    sizeBytes = rev.sizeBytes,
                )
            }
            store.replaceLocalLibrary(meta, tracks, rejected)
        }
    }
}
