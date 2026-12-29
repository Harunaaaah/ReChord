package com.music.bitchord.data.remote

import android.content.Context
import com.music.bitchord.data.local.FastAudioTagReader
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.rust.ReChordNative
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import uniffi.rechord_core.StoreHandle

/**
 * Shared persistent bounded-LRU disk cache for remote audio header tags (SMB & WebDAV),
 * backed solely by Rust SQLite (`remote_tag_cache` table, 20,000-entry LRU per provider)
 * and validated by `(size, lastModifiedMs, etag, FastAudioTagReader.SCHEMA_VERSION)`.
 */
internal class RemoteTagCache(private val cacheFileName: String) {

    @Serializable
    internal data class CachedEntry(
        val size: Long,
        val lastModifiedMs: Long,
        val schemaVersion: Int = 0,
        val etag: String? = null,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val durationMs: Long? = null,
        val trackNumber: Int? = null,
        val discNumber: Int? = null,
        val sampleRateHz: Int? = null,
        val bitsPerSample: Int? = null,
        val channels: Int? = null,
        val genre: String? = null,
        val year: Int? = null,
        val releaseDate: String? = null,
        val replayGainTrackDb: Float? = null,
        val replayGainAlbumDb: Float? = null,
        val replayGainTrackPeak: Float? = null,
        val replayGainAlbumPeak: Float? = null,
        val codec: String? = null,
        val isLossless: Boolean? = null,
    ) {
        fun toFastTags(): FastAudioTagReader.FastTags = FastAudioTagReader.FastTags(
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            durationMs = durationMs,
            trackNumber = trackNumber,
            discNumber = discNumber,
            sampleRateHz = sampleRateHz,
            bitsPerSample = bitsPerSample,
            channels = channels,
            genre = genre,
            year = year,
            releaseDate = releaseDate,
            replayGainTrackDb = replayGainTrackDb,
            replayGainAlbumDb = replayGainAlbumDb,
            replayGainTrackPeak = replayGainTrackPeak,
            replayGainAlbumPeak = replayGainAlbumPeak,
            codec = codec,
            isLossless = isLossless,
        )
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
    private val legacyMapSerializer = MapSerializer(String.serializer(), CachedEntry.serializer())

    private val providerKey: String = cacheFileName.removeSuffix("_tag_cache.json").removeSuffix(".json")
    private val lock = Any()
    @Volatile private var appContext: Context? = null
    private var testStore: StoreHandle? = null
    private var testStoreFile: File? = null

    fun init(context: Context) {
        synchronized(lock) {
            closeTestStoreLocked()
            appContext = context.applicationContext ?: context
        }
    }

    internal fun resetForTest(file: File?) {
        synchronized(lock) {
            closeTestStoreLocked()
            appContext = null
            if (file == null) {
                testStore = ReChordNative.openInMemoryStore()
                testStoreFile = null
                return
            }
            // One-time import when a unit test seeds a legacy JSON file fixture at [file].
            val legacyEntries: Map<String, CachedEntry>? = if (file.isFile && file.length() > 0L) {
                val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                if (raw != null && raw.trimStart().startsWith("{")) {
                    runCatching { json.decodeFromString(legacyMapSerializer, raw) }.getOrNull()
                } else {
                    null
                }
            } else {
                null
            }
            if (legacyEntries != null) {
                runCatching { file.delete() }
            }
            val store = ReChordNative.openIsolatedStore(file)
            legacyEntries?.forEach { (k, v) ->
                runCatching {
                    val encoded = json.encodeToString(CachedEntry.serializer(), v)
                    store.putRemoteTag(
                        providerKey,
                        k,
                        v.size,
                        v.lastModifiedMs,
                        v.schemaVersion,
                        v.etag,
                        encoded,
                    )
                }
            }
            testStore = store
            testStoreFile = file
        }
    }

    private fun closeTestStoreLocked() {
        val prev = testStore
        val prevFile = testStoreFile
        testStore = null
        testStoreFile = null
        if (prev != null) {
            runCatching { prev.checkpointDurable() }
            runCatching { prev.close() }
        }
        if (prevFile != null) {
            runCatching { File("${prevFile.path}-wal").delete() }
            runCatching { File("${prevFile.path}-shm").delete() }
        }
    }

    private fun activeStoreLocked(): StoreHandle? {
        appContext?.let { ctx -> return ReChordStoreBridge.store(ctx) }
        return testStore
    }

    /** Shrinks SQLite page cache and checkpoints WAL under memory pressure. */
    fun trimMemory() {
        synchronized(lock) {
            runCatching { activeStoreLocked()?.trimMemory() }
        }
    }

    /**
     * Returns cached [FastAudioTagReader.FastTags] if [id] matches [size],
     * [lastModifiedMs], [etag], and [FastAudioTagReader.SCHEMA_VERSION], or `null` on miss.
     */
    fun get(
        id: String,
        size: Long,
        lastModifiedMs: Long,
        etag: String? = null,
    ): FastAudioTagReader.FastTags? =
        synchronized(lock) {
            val store = activeStoreLocked() ?: return@synchronized null
            val raw = runCatching {
                store.getRemoteTag(
                    providerKey,
                    id,
                    size,
                    lastModifiedMs,
                    FastAudioTagReader.SCHEMA_VERSION,
                    etag,
                )
            }.getOrNull() ?: return@synchronized null
            runCatching {
                json.decodeFromString(CachedEntry.serializer(), raw).toFastTags()
            }.getOrNull()
        }

    fun put(
        id: String,
        size: Long,
        lastModifiedMs: Long,
        tags: FastAudioTagReader.FastTags?,
        etag: String? = null,
    ) {
        synchronized(lock) {
            val store = activeStoreLocked() ?: return
            val entry = CachedEntry(
                size = size,
                lastModifiedMs = lastModifiedMs,
                schemaVersion = FastAudioTagReader.SCHEMA_VERSION,
                etag = etag,
                title = tags?.title,
                artist = tags?.artist,
                album = tags?.album,
                albumArtist = tags?.albumArtist,
                durationMs = tags?.durationMs,
                trackNumber = tags?.trackNumber,
                discNumber = tags?.discNumber,
                sampleRateHz = tags?.sampleRateHz,
                bitsPerSample = tags?.bitsPerSample,
                channels = tags?.channels,
                genre = tags?.genre,
                year = tags?.year,
                releaseDate = tags?.releaseDate,
                replayGainTrackDb = tags?.replayGainTrackDb,
                replayGainAlbumDb = tags?.replayGainAlbumDb,
                replayGainTrackPeak = tags?.replayGainTrackPeak,
                replayGainAlbumPeak = tags?.replayGainAlbumPeak,
                codec = tags?.codec,
                isLossless = tags?.isLossless,
            )
            runCatching {
                val encoded = json.encodeToString(CachedEntry.serializer(), entry)
                store.putRemoteTag(
                    providerKey,
                    id,
                    size,
                    lastModifiedMs,
                    FastAudioTagReader.SCHEMA_VERSION,
                    etag,
                    encoded,
                )
            }
        }
    }

    /** Durably checkpoints the SQLite WAL to disk when a store is active. */
    fun saveIfDirty() {
        synchronized(lock) {
            runCatching { activeStoreLocked()?.checkpointDurable() }
        }
    }
}
