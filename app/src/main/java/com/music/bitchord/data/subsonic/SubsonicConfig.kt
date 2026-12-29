package com.music.bitchord.data.subsonic

import com.music.bitchord.data.local.FastAudioTagReader
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.Song
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/**
 * Subsonic / OpenSubsonic music library configuration, URL builders, and
 * metadata mapping helpers.
 *
 * Mirrors [com.music.bitchord.data.jellyfin.JellyfinConfig]: tracks stream
 * original files directly over HTTP(S) (`format=raw`) without baking
 * credentials into stored stream or artwork URIs. Authentication parameters
 * (`u`, `t`, `s`, `v`, `c`) are attached dynamically by
 * [com.music.bitchord.data.Http]'s Subsonic interceptor and
 * [SubsonicCoilAuth] only when the target matches the saved origin.
 */
object SubsonicConfig {

    const val BROWSE_ID = "local:subsonic"
    const val STARRED_BROWSE_ID = "local:subsonic:starred"
    const val PLAYLIST_BROWSE_PREFIX = "local:subsonic:playlist:"
    const val SOURCE_NAME = "Subsonic"

    /**
     * High-resolution cover target that stays crisp on phone/tablet/TV displays
     * without pulling multi-megabyte raw artwork over restricted VPNs or low-RAM TVs.
     */
    const val DEFAULT_COVER_SIZE = 1200

    /**
     * Normalizes a user-entered server URL: trims whitespace, removes trailing
     * slashes and any accidental `/rest` suffix, and defaults bare hostnames
     * to `https://`.
     */
    fun normalizeUrl(raw: String): String {
        var trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed = "https://$trimmed"
        }
        // Strip accidental `/rest` or `/rest/` suffix so endpoints never become `/rest/rest/...`.
        if (trimmed.endsWith("/rest", ignoreCase = true)) {
            val candidate = trimmed.dropLast(5).trimEnd('/')
            if (hostPortOfRaw(candidate) != null) {
                trimmed = candidate
            }
        }
        return trimmed
    }

    /**
     * When this build's network policy blocks cleartext, reject `http://`
     * explicitly with an actionable message instead of letting every request
     * fail as an unexplained connection error.
     */
    fun cleartextRefusal(url: String, cleartextAllowed: Boolean): String? {
        val normalized = normalizeUrl(url)
        if (!cleartextAllowed && normalized.startsWith("http://", ignoreCase = true)) {
            return "Subsonic requires an HTTPS address; plain HTTP is blocked by this build's network policy"
        }
        return null
    }

    fun defaultPort(scheme: String?): Int =
        if (scheme.equals("http", ignoreCase = true)) 80 else 443

    /** Parses `(lowercaseHost, effectivePort)` from [url], or null if invalid. */
    fun hostPortOf(url: String): Pair<String, Int>? = hostPortOfRaw(normalizeUrl(url))

    private fun hostPortOfRaw(normalized: String): Pair<String, Int>? = runCatching {
        val uri = URI(normalized)
        val rawHost = uri.host ?: return@runCatching null
        val host = rawHost.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
            .takeIf { it.isNotBlank() } ?: return@runCatching null
        val port = if (uri.port in 1..65535) uri.port else defaultPort(uri.scheme)
        host to port
    }.getOrNull()

    /** Normalized mount base path (e.g. `""` or `"/navidrome"`) for scoping auth interceptors. */
    fun basePathOf(url: String): String = runCatching {
        val uri = URI(normalizeUrl(url))
        val raw = uri.rawPath.orEmpty().trimEnd('/')
        if (raw.isEmpty() || raw == "/") "" else raw
    }.getOrDefault("")

    /** Normalized `scheme://host:port<basePath>` origin for binding saved credentials safely. */
    fun originOf(url: String): String? {
        val normalized = normalizeUrl(url)
        val isHttps = when {
            normalized.startsWith("https://", ignoreCase = true) -> true
            normalized.startsWith("http://", ignoreCase = true) -> false
            else -> return null
        }
        val (host, port) = hostPortOfRaw(normalized) ?: return null
        val basePath = basePathOf(normalized)
        return "${if (isHttps) "https" else "http"}://$host:$port$basePath"
    }

    /**
     * Whether [savedOrigin] authorizes [url]. Matches exact `scheme://host:port<basePath>`
     * origins so a backup import replacing `subsonic_url` (or its reverse-proxy mount path)
     * never sends the old server's credentials to a different server or sibling app.
     */
    fun matchesSavedOrigin(url: String, savedOrigin: String?): Boolean {
        val current = originOf(url) ?: return false
        val saved = savedOrigin?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return saved.equals(current, ignoreCase = true)
    }

    fun hasValidServerUrl(url: String): Boolean {
        val normalized = normalizeUrl(url)
        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return hostPortOfRaw(normalized) != null
    }

    fun isConfigured(url: String, username: String, password: String): Boolean =
        hasValidServerUrl(url) && username.isNotBlank() && password.isNotBlank()

    fun idFor(songId: String): String = "subsonic:${songId.trim()}"

    fun isSubsonicId(videoId: String): Boolean = videoId.startsWith("subsonic:")

    fun songIdOf(videoId: String): String? =
        videoId.removePrefix("subsonic:").takeIf { isSubsonicId(videoId) && it.isNotBlank() }

    fun playlistBrowseId(playlistId: String): String = "$PLAYLIST_BROWSE_PREFIX${playlistId.trim()}"

    fun playlistIdOf(browseId: String): String? =
        browseId.removePrefix(PLAYLIST_BROWSE_PREFIX)
            .takeIf { browseId.startsWith(PLAYLIST_BROWSE_PREFIX) && it.isNotBlank() }

    /**
     * Direct original-file stream endpoint (`format=raw`). Never includes
     * credentials in the URI; [com.music.bitchord.data.Http]'s Subsonic
     * interceptor attaches salted token parameters for the saved origin.
     */
    fun streamUrl(baseUrl: String, songId: String): String {
        val base = normalizeUrl(baseUrl)
        val encodedId = encodeQueryValue(songId.trim())
        return "$base/rest/stream?id=$encodedId&format=raw"
    }

    /** Cover art endpoint for a track or album. Never includes credentials in the URI. */
    fun coverArtUrl(baseUrl: String, coverArtId: String, maxSize: Int = DEFAULT_COVER_SIZE): String {
        val base = normalizeUrl(baseUrl)
        val encodedId = encodeQueryValue(coverArtId.trim())
        return "$base/rest/getCoverArt?id=$encodedId&size=$maxSize"
    }

    fun formatDurationFromSeconds(durationSeconds: Int?): String? {
        if (durationSeconds == null || durationSeconds <= 0) return null
        val hours = durationSeconds / 3600
        val minutes = (durationSeconds % 3600) / 60
        val seconds = durationSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Maps Subsonic/OpenSubsonic track fields into a [Song] row shaped like
     * local, WebDAV, SMB, and Jellyfin library tracks.
     */
    fun songFromFields(
        baseUrl: String,
        songId: String,
        title: String,
        artist: String,
        albumName: String?,
        albumArtist: String?,
        durationSeconds: Int?,
        coverArtId: String?,
        suffix: String?,
        genre: String?,
        year: Int?,
        sampleRateHz: Int?,
        bitDepth: Int?,
        channels: Int?,
        sizeBytes: Long?,
        discNumber: Int?,
        trackNumber: Int?,
        releaseDate: String? = null,
    ): Song {
        val cleanCoverId = coverArtId?.trim()?.takeIf { it.isNotEmpty() }
        val thumbUrl = cleanCoverId?.let { coverArtUrl(baseUrl, it) }
        val cleanFormat = suffix?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        return Song(
            videoId = idFor(songId),
            title = title.ifBlank { "Untitled" },
            artist = artist.ifBlank { albumArtist?.takeIf { it.isNotBlank() } ?: "Unknown Artist" },
            thumbnailUrl = thumbUrl,
            durationText = formatDurationFromSeconds(durationSeconds),
            albumName = albumName?.takeIf { it.isNotBlank() },
            localUri = streamUrl(baseUrl, songId),
            playbackSource = SOURCE_NAME,
            playbackSourceType = PlaybackSourceType.BROWSE,
            playbackSourceId = BROWSE_ID,
            localAlbumArtist = albumArtist?.takeIf { it.isNotBlank() },
            trackNumber = trackNumber?.takeIf { it > 0 },
            localDiscNumber = discNumber?.takeIf { it > 0 },
            localAlbumArtwork = thumbUrl,
            localGenre = genre?.takeIf { it.isNotBlank() },
            localYear = year?.takeIf { it > 0 } ?: FastAudioTagReader.parseYear(releaseDate),
            releaseDate = FastAudioTagReader.parseReleaseDate(releaseDate)
                ?: year?.takeIf { it in 1000..2999 }?.toString(),
            localSampleRateHz = sampleRateHz?.takeIf { it > 0 },
            localBitsPerSample = bitDepth?.takeIf { it > 0 },
            localChannels = channels?.takeIf { it > 0 },
            localFormat = cleanFormat,
            localFileSizeBytes = sizeBytes?.takeIf { it > 0L },
        )
    }

    private fun encodeQueryValue(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
}

/** Publishes the saved server's scheme, host, port, username, and password to [SubsonicAuth]. */
fun SubsonicAuth.updateFromUrl(url: String, username: String?, password: String?) {
    val normalized = SubsonicConfig.normalizeUrl(url)
    val hostPort = if (SubsonicConfig.hasValidServerUrl(normalized)) SubsonicConfig.hostPortOf(normalized) else null
    val isHttps = normalized.startsWith("https://", ignoreCase = true)
    val cleanUser = username?.trim()?.takeIf { it.isNotEmpty() }
    val cleanPass = password?.takeIf { it.isNotEmpty() }
    if (hostPort == null || cleanUser == null || cleanPass == null) {
        update(host = null, port = null, isHttps = true, username = null, password = null, basePath = "")
    } else {
        update(
            host = hostPort.first,
            port = hostPort.second,
            isHttps = isHttps,
            username = cleanUser,
            password = cleanPass,
            basePath = SubsonicConfig.basePathOf(normalized),
        )
    }
}
