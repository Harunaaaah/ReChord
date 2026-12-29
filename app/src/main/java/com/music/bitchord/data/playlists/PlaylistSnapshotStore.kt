package com.music.bitchord.data.playlists

import android.content.Context
import android.util.AtomicFile
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.LibraryState
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.playlist.isNewestFirstPlaylist
import com.music.bitchord.data.playlist.preservePlaylistAddedOrder
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.music.bitchord.data.ReChordStoreBridge

/**
 * Durable SQLite KV (`rechord-store`, namespace `playlist_snapshot`) and legacy `AtomicFile`
 * persistence layer extracted from [PlaylistSnapshotCache].
 */
internal object PlaylistSnapshotStore {
    const val KV_NAMESPACE = "playlist_snapshot"
    const val SCHEMA = 1
    const val CHRONOLOGY_VERSION = 2
    const val MAX_IDLE_MS = 30L * 24 * 60 * 60 * 1000
    const val MAX_CACHE_BYTES = 96L * 1024 * 1024
    const val MAX_SNAPSHOT_BYTES = 24L * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    fun keyHash(listener: String, browseId: String): String = MessageDigest.getInstance("SHA-256")
        .digest((listener + "\u0000" + browseId).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun fileFor(context: Context, listener: String, browseId: String): File =
        File(File(context.filesDir, "playlist-snapshots"), "${keyHash(listener, browseId)}.json")

    fun encodeSnapshotJson(
        listener: String,
        browseId: String,
        snapshot: PlaylistSnapshotCache.Snapshot,
    ): String = json.encodeToString(
        StoredSnapshot(
            chronologyVersion = CHRONOLOGY_VERSION,
            listener = listener,
            browseId = browseId,
            checkedAt = snapshot.checkedAt,
            title = snapshot.title,
            subtitle = snapshot.subtitle,
            thumbnailUrl = snapshot.thumbnailUrl,
            owned = snapshot.owned,
            libraryPlaylistId = snapshot.library?.playlistId,
            librarySaved = snapshot.library?.saved,
            songs = snapshot.songs.map(StoredSong::from),
        ),
    )

    fun decodeSnapshotJson(
        raw: String,
        expectedListener: String,
        expectedBrowseId: String,
    ): PlaylistSnapshotCache.Snapshot? {
        val stored = json.decodeFromString<StoredSnapshot>(raw)
        if (stored.schema != SCHEMA || stored.listener != expectedListener ||
            stored.browseId != expectedBrowseId
        ) return null
        val newestFirst = isNewestFirstPlaylist(expectedBrowseId)
        val decoded = stored.songs.map { it.toSong() }
        val ordered = when {
            stored.chronologyVersion < CHRONOLOGY_VERSION ->
                preservePlaylistAddedOrder(
                    null,
                    decoded.map { it.copy(playlistAddedOrdinal = null) },
                    newestFirst = newestFirst,
                )
            decoded.any { it.playlistAddedOrdinal == null } ->
                preservePlaylistAddedOrder(decoded, decoded, newestFirst = newestFirst)
            else -> decoded
        }
        val library = stored.libraryPlaylistId?.takeIf(String::isNotBlank)?.let { id ->
            stored.librarySaved?.let { saved -> LibraryState(id, saved) }
        }
        return PlaylistSnapshotCache.Snapshot(
            songs = ordered,
            checkedAt = stored.checkedAt,
            title = stored.title,
            subtitle = stored.subtitle,
            thumbnailUrl = stored.thumbnailUrl,
            owned = stored.owned,
            library = library,
        )
    }

    fun extractRecentBrowseId(raw: String, expectedListener: String): String? {
        if (raw.length > MAX_SNAPSHOT_BYTES) return null
        val parsed = json.decodeFromString<StoredSnapshot>(raw)
        return parsed.browseId.takeIf { parsed.schema == SCHEMA && parsed.listener == expectedListener }
    }

    fun readFromStore(
        context: Context,
        listener: String,
        browseId: String,
    ): PlaylistSnapshotCache.Snapshot? {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        val hash = keyHash(listener, browseId)
        val store = ReChordStoreBridge.store(context)
        if (store != null) {
            val sqlResult = runCatching { store.getKvBlob(KV_NAMESPACE, hash) }
            if (sqlResult.isFailure) return null
            val raw = sqlResult.getOrNull()
            if (raw != null && raw.length <= MAX_SNAPSHOT_BYTES) {
                val snapshot = runCatching { decodeSnapshotJson(raw, listener, browseId) }.getOrNull()
                if (snapshot != null) return snapshot
            }
        }
        val file = fileFor(context, listener, browseId)
        if (!file.exists() || (file.length() <= 0L || file.length() > MAX_SNAPSHOT_BYTES)) return null
        return runCatching {
            val raw = AtomicFile(file).openRead().bufferedReader().use { it.readText() }
            val snapshot = decodeSnapshotJson(raw, listener, browseId) ?: return null
            val durable = store != null && runCatching {
                store.putKvBlob(KV_NAMESPACE, hash, SCHEMA, raw)
                store.checkpointDurable()
                true
            }.getOrDefault(false)
            if (durable) {
                runCatching { file.renameTo(File(file.parentFile, "${file.name}.bak")) }
            }
            snapshot
        }.getOrNull()
    }

    fun writeToStore(
        context: Context,
        listener: String,
        browseId: String,
        snapshot: PlaylistSnapshotCache.Snapshot,
        diskIoEnabled: Boolean,
    ): Boolean {
        val raw = encodeSnapshotJson(listener, browseId, snapshot)
        val bytes = raw.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_SNAPSHOT_BYTES) return false
        if (!diskIoEnabled) return true
        val store = ReChordStoreBridge.store(context) ?: return false
        val hash = keyHash(listener, browseId)
        store.putKvBlob(KV_NAMESPACE, hash, SCHEMA, raw)
        val legacy = fileFor(context, listener, browseId)
        if (legacy.isFile && runCatching { store.checkpointDurable() }.isSuccess) {
            runCatching { legacy.renameTo(File(legacy.parentFile, "${legacy.name}.bak")) }
        }
        prune(context)
        return true
    }

    fun prune(context: Context) {
        val store = ReChordStoreBridge.store(context) ?: return
        runCatching {
            store.pruneKvNamespaceOlderThan(KV_NAMESPACE, MAX_IDLE_MS)
            store.pruneKvNamespaceBytes(KV_NAMESPACE, MAX_CACHE_BYTES)
        }
    }

    @Serializable
    private data class StoredSnapshot(
        val schema: Int = SCHEMA,
        val chronologyVersion: Int = 1,
        val listener: String,
        val browseId: String,
        val checkedAt: Long,
        val title: String? = null,
        val subtitle: String? = null,
        val thumbnailUrl: String? = null,
        val owned: Boolean? = null,
        val libraryPlaylistId: String? = null,
        val librarySaved: Boolean? = null,
        val songs: List<StoredSong>,
    )

    @Serializable
    private data class StoredArtist(val name: String, val browseId: String? = null)

    @Serializable
    private data class StoredSong(
        val videoId: String,
        val title: String,
        val artist: String,
        val thumbnailUrl: String? = null,
        val durationText: String? = null,
        val artistId: String? = null,
        val artists: List<StoredArtist> = emptyList(),
        val albumId: String? = null,
        val albumName: String? = null,
        val isVideo: Boolean = false,
        val isVideoOrigin: Boolean = false,
        val setVideoId: String? = null,
        val playlistAddedOrdinal: Long? = null,
        val trackNumber: Int? = null,
        val sourceQuality: String? = null,
        val sourceHiRes: Boolean = false,
        val isExplicit: Boolean? = null,
        val playbackSource: String? = null,
        val playbackSourceType: String? = null,
        val playbackSourceId: String? = null,
    ) {
        fun toSong(): Song = Song(
            videoId = videoId,
            title = title,
            artist = artist,
            thumbnailUrl = thumbnailUrl,
            durationText = durationText,
            artistId = artistId,
            artists = artists.map { ArtistRef(it.name, it.browseId) },
            albumId = albumId,
            albumName = albumName,
            isVideo = isVideo,
            isVideoOrigin = isVideoOrigin,
            setVideoId = setVideoId,
            playlistAddedOrdinal = playlistAddedOrdinal,
            trackNumber = trackNumber,
            sourceQuality = sourceQuality,
            sourceHiRes = sourceHiRes,
            isExplicit = isExplicit,
            playbackSource = playbackSource,
            playbackSourceType = playbackSourceType?.let {
                runCatching { PlaybackSourceType.valueOf(it) }.getOrNull()
            },
            playbackSourceId = playbackSourceId,
        )

        companion object {
            fun from(song: Song): StoredSong = StoredSong(
                videoId = song.videoId,
                title = song.title,
                artist = song.artist,
                thumbnailUrl = song.thumbnailUrl,
                durationText = song.durationText,
                artistId = song.artistId,
                artists = song.artists.map { StoredArtist(it.name, it.browseId) },
                albumId = song.albumId,
                albumName = song.albumName,
                isVideo = song.isVideo,
                isVideoOrigin = song.isVideoOrigin,
                setVideoId = song.setVideoId,
                playlistAddedOrdinal = song.playlistAddedOrdinal,
                trackNumber = song.trackNumber,
                sourceQuality = song.sourceQuality,
                sourceHiRes = song.sourceHiRes,
                isExplicit = song.isExplicit,
                playbackSource = song.playbackSource,
                playbackSourceType = song.playbackSourceType?.name,
                playbackSourceId = song.playbackSourceId,
            )
        }
    }
}
