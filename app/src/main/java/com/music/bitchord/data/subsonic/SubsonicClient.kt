package com.music.bitchord.data.subsonic

import com.music.bitchord.data.Http
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.cleartextPermitted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Thin REST client for Subsonic / OpenSubsonic servers (Navidrome, Gonic, etc.).
 *
 * Uses a short-timeout clone of [Http.transportClient] guarded by
 * [Http.subsonicRedirectGuard] for explicit `ping` / connection tests so editor
 * credentials never mix with saved credentials, and [Http.client] for library
 * pagination. Response bodies are strictly size-bounded to prevent OOM on
 * malformed or untrusted servers.
 */
object SubsonicClient {

    private const val PAGE_SIZE = 500
    private const val MAX_ITEMS = 25_000
    private const val MAX_PLAYLISTS = 200
    private const val DETAIL_CONCURRENCY = 4
    private const val TRANSIENT_RETRY_BACKOFF_MS = 250L
    private const val MAX_SMALL_BODY_BYTES = 1 * 1024 * 1024
    private const val MAX_PAGE_BODY_BYTES = 16 * 1024 * 1024

    internal val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val probeClient by lazy {
        Http.transportClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .addNetworkInterceptor(Http.subsonicRedirectGuard)
            .build()
    }

    /** Server capabilities reported by `ping.view`. */
    data class PingInfo(
        val serverType: String?,
        val serverVersion: String?,
        val openSubsonic: Boolean,
    )

    /** A Subsonic/OpenSubsonic playlist with its resolved tracks. */
    data class SubsonicPlaylist(
        val id: String,
        val name: String,
        val comment: String?,
        val coverArtUrl: String?,
        val songs: List<Song>,
    )

    /** Typed Subsonic API-level error (HTTP 200 with `status == "failed"`). */
    class SubsonicApiException(val code: Int, message: String) : IOException(message)

    private class NonRetryableHttpException(message: String) : Exception(message)

    private fun isTransientHttpStatus(code: Int): Boolean = code == 502 || code == 503 || code == 504

    private fun readBoundedBody(body: ResponseBody?, maxBytes: Int): String {
        if (body == null) return ""
        val contentLength = body.contentLength()
        if (contentLength > maxBytes) {
            throw IOException("Subsonic response too large ($contentLength bytes)")
        }
        val source = body.source()
        if (source.request(maxBytes.toLong() + 1L)) {
            throw IOException("Subsonic response exceeded $maxBytes byte limit")
        }
        return source.readUtf8()
    }

    private fun buildEndpointUrl(
        normalizedBaseUrl: String,
        endpoint: String,
        username: String,
        password: String,
        extraParams: Map<String, String> = emptyMap(),
    ): String {
        val base = "$normalizedBaseUrl/rest/$endpoint".toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Subsonic server URL")
        val auth = SubsonicAuth.computeAuthParams(username, password)
        return base.newBuilder().apply {
            setQueryParameter("u", auth.username)
            setQueryParameter("t", auth.token)
            setQueryParameter("s", auth.salt)
            setQueryParameter("v", auth.apiVersion)
            setQueryParameter("c", auth.clientName)
            setQueryParameter("f", "json")
            for ((key, value) in extraParams) {
                setQueryParameter(key, value)
            }
        }.build().toString()
    }

    private fun validateSubsonicEnvelope(envelope: SubsonicEnvelope): SubsonicBody {
        val body = envelope.response
            ?: throw IOException("Server did not return a valid Subsonic response")
        if (body.status.equals("ok", ignoreCase = true)) {
            return body
        }
        val code = body.error?.code ?: 0
        val rawMessage = body.error?.message?.takeIf { it.isNotBlank() }
        val userMessage = when (code) {
            40 -> "Invalid username or password"
            41 -> "Server requires token authentication support"
            50 -> "User is not authorized for this operation"
            else -> rawMessage ?: "Subsonic server returned an error (code $code)"
        }
        throw SubsonicApiException(code, userMessage)
    }

    private suspend fun executeJsonRequest(
        client: okhttp3.OkHttpClient,
        url: String,
        maxBytes: Int,
        retryOnTransient: Boolean,
    ): SubsonicBody {
        var lastError: Throwable? = null
        val maxAttempt = if (retryOnTransient) 1 else 0
        for (attempt in 0..maxAttempt) {
            coroutineContext.ensureActive()
            if (attempt > 0) delay(TRANSIENT_RETRY_BACKOFF_MS)
            try {
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    when (response.code) {
                        401 -> throw SubsonicApiException(40, "Invalid username or password")
                        403 -> throw NonRetryableHttpException("Access denied by Subsonic server")
                    }
                    if (!response.isSuccessful) {
                        val msg = "Failed to reach Subsonic server (HTTP ${response.code})"
                        if (retryOnTransient && isTransientHttpStatus(response.code) && attempt == 0) {
                            lastError = IOException(msg)
                            return@use
                        }
                        throw NonRetryableHttpException(msg)
                    }
                    val raw = readBoundedBody(response.body, maxBytes)
                    val parsed = json.decodeFromString<SubsonicEnvelope>(raw)
                    return validateSubsonicEnvelope(parsed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SubsonicApiException) {
                throw e
            } catch (e: NonRetryableHttpException) {
                throw IOException(e.message, e.cause)
            } catch (e: IOException) {
                if (retryOnTransient && attempt == 0) {
                    lastError = e
                    continue
                }
                throw e
            }
        }
        throw lastError ?: IOException("Failed to reach Subsonic server")
    }

    /** Verifies connectivity and credentials against `/rest/ping.view`. */
    suspend fun ping(
        baseUrl: String,
        username: String,
        password: String,
    ): Result<PingInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }
            require(password.isNotEmpty()) { "Password is required" }

            val url = buildEndpointUrl(normalized, "ping.view", cleanUser, password)
            val body = executeJsonRequest(
                client = probeClient,
                url = url,
                maxBytes = MAX_SMALL_BODY_BYTES,
                retryOnTransient = false,
            )
            PingInfo(
                serverType = body.type?.takeIf { it.isNotBlank() },
                serverVersion = body.serverVersion?.takeIf { it.isNotBlank() } ?: body.version,
                openSubsonic = body.openSubsonic == true,
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Fetches the server's audio library as [Song] rows.
     *
     * Prefers paginated `search3` with an empty query (supported by Navidrome,
     * Gonic, and OpenSubsonic servers in O(tracks / 500) requests). Falls back
     * to paginated `getAlbumList2` + `getAlbum` for legacy Subsonic servers that
     * return empty results for an empty `search3` query.
     */
    suspend fun listAudioSongs(
        baseUrl: String,
        username: String,
        password: String,
    ): Result<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }
            require(password.isNotEmpty()) { "Password is required" }

            val viaSearch = listViaSearch3(normalized, cleanUser, password)
            if (viaSearch.isNotEmpty()) {
                return@withContext Result.success(viaSearch)
            }
            val viaAlbums = listViaAlbumList(normalized, cleanUser, password)
            Result.success(viaAlbums)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private suspend fun listViaSearch3(
        normalizedBaseUrl: String,
        username: String,
        password: String,
    ): List<Song> {
        val collected = ArrayList<Song>()
        val seenIds = HashSet<String>()
        var offset = 0
        while (collected.size < MAX_ITEMS && offset < MAX_ITEMS) {
            coroutineContext.ensureActive()
            val url = buildEndpointUrl(
                normalizedBaseUrl = normalizedBaseUrl,
                endpoint = "search3.view",
                username = username,
                password = password,
                extraParams = mapOf(
                    "query" to "",
                    "artistCount" to "0",
                    "albumCount" to "0",
                    "songCount" to PAGE_SIZE.toString(),
                    "songOffset" to offset.toString(),
                ),
            )
            val body = executeJsonRequest(
                client = Http.client,
                url = url,
                maxBytes = MAX_PAGE_BODY_BYTES,
                retryOnTransient = true,
            )
            val songs = body.searchResult3?.song.orEmpty()
            if (songs.isEmpty()) break
            var addedInPage = 0
            for (item in songs) {
                if (collected.size >= MAX_ITEMS) break
                val id = item.id?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                if (!seenIds.add(id)) continue
                if (mapSong(normalizedBaseUrl, item)?.let(collected::add) == true) {
                    addedInPage++
                }
            }
            // Stop immediately if a server ignores `songOffset` and repeats the same page.
            if (addedInPage == 0) break
            offset += songs.size
            if (songs.size < PAGE_SIZE) break
        }
        return collected
    }

    private suspend fun listViaAlbumList(
        normalizedBaseUrl: String,
        username: String,
        password: String,
    ): List<Song> {
        val collected = ArrayList<Song>()
        val seenIds = HashSet<String>()
        var albumOffset = 0
        while (collected.size < MAX_ITEMS && albumOffset < MAX_ITEMS) {
            coroutineContext.ensureActive()
            val listUrl = buildEndpointUrl(
                normalizedBaseUrl = normalizedBaseUrl,
                endpoint = "getAlbumList2.view",
                username = username,
                password = password,
                extraParams = mapOf(
                    "type" to "alphabeticalByName",
                    "size" to PAGE_SIZE.toString(),
                    "offset" to albumOffset.toString(),
                ),
            )
            val listBody = executeJsonRequest(
                client = Http.client,
                url = listUrl,
                maxBytes = MAX_PAGE_BODY_BYTES,
                retryOnTransient = true,
            )
            val albums = listBody.albumList2?.album.orEmpty()
            if (albums.isEmpty()) break
            val semaphore = Semaphore(DETAIL_CONCURRENCY)
            val albumTracks = coroutineScope {
                albums.map { album ->
                    async {
                        val albumId = album.id?.trim()?.takeIf { it.isNotEmpty() } ?: return@async emptyList()
                        semaphore.withPermit {
                            coroutineContext.ensureActive()
                            val albumUrl = buildEndpointUrl(
                                normalizedBaseUrl = normalizedBaseUrl,
                                endpoint = "getAlbum.view",
                                username = username,
                                password = password,
                                extraParams = mapOf("id" to albumId),
                            )
                            val albumBody = try {
                                executeJsonRequest(
                                    client = Http.client,
                                    url = albumUrl,
                                    maxBytes = MAX_SMALL_BODY_BYTES,
                                    retryOnTransient = true,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: SubsonicApiException) {
                                throw e
                            } catch (_: Exception) {
                                return@withPermit emptyList()
                            }
                            albumBody.album?.song.orEmpty().mapNotNull { item ->
                                mapSong(
                                    baseUrl = normalizedBaseUrl,
                                    item = item,
                                    fallbackAlbumName = album.name,
                                    fallbackAlbumArtist = album.artist,
                                    fallbackCoverArt = album.coverArt,
                                )
                            }
                        }
                    }
                }.awaitAll()
            }
            var addedInPage = 0
            for (tracks in albumTracks) {
                for (song in tracks) {
                    if (collected.size >= MAX_ITEMS) break
                    if (!seenIds.add(song.videoId)) continue
                    collected.add(song)
                    addedInPage++
                }
            }
            if (addedInPage == 0) break
            albumOffset += albums.size
            if (albums.size < PAGE_SIZE) break
        }
        return collected
    }

    /** Fetches starred (favorite) songs from `/rest/getStarred2.view`. */
    suspend fun getStarredSongs(
        baseUrl: String,
        username: String,
        password: String,
    ): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }
            require(password.isNotEmpty()) { "Password is required" }

            val url = buildEndpointUrl(normalized, "getStarred2.view", cleanUser, password)
            val body = executeJsonRequest(
                client = Http.client,
                url = url,
                maxBytes = MAX_PAGE_BODY_BYTES,
                retryOnTransient = true,
            )
            body.starred2?.song.orEmpty().mapNotNull { mapSong(normalized, it) }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Stars or unstars a single song on the server (`/rest/star.view` or `/rest/unstar.view`). */
    suspend fun setStarred(
        baseUrl: String,
        username: String,
        password: String,
        songId: String,
        starred: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            val cleanSongId = songId.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }
            require(password.isNotEmpty()) { "Password is required" }
            require(cleanSongId.isNotEmpty()) { "Song ID is required" }

            val endpoint = if (starred) "star.view" else "unstar.view"
            val url = buildEndpointUrl(
                normalizedBaseUrl = normalized,
                endpoint = endpoint,
                username = cleanUser,
                password = password,
                extraParams = mapOf("id" to cleanSongId),
            )
            executeJsonRequest(
                client = Http.client,
                url = url,
                maxBytes = MAX_SMALL_BODY_BYTES,
                retryOnTransient = false,
            )
            Unit
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Fetches playlists and their tracks via `/rest/getPlaylists.view` + `/rest/getPlaylist.view`. */
    suspend fun listPlaylists(
        baseUrl: String,
        username: String,
        password: String,
    ): Result<List<SubsonicPlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }
            require(password.isNotEmpty()) { "Password is required" }

            val listUrl = buildEndpointUrl(normalized, "getPlaylists.view", cleanUser, password)
            val listBody = executeJsonRequest(
                client = Http.client,
                url = listUrl,
                maxBytes = MAX_PAGE_BODY_BYTES,
                retryOnTransient = true,
            )
            val summaries = listBody.playlists?.playlist.orEmpty().take(MAX_PLAYLISTS)
            val semaphore = Semaphore(DETAIL_CONCURRENCY)
            coroutineScope {
                summaries.map { summary ->
                    async {
                        val plId = summary.id?.trim()?.takeIf { it.isNotEmpty() } ?: return@async null
                        val detail = if (summary.songCount == 0) {
                            emptyList()
                        } else {
                            semaphore.withPermit {
                                coroutineContext.ensureActive()
                                getPlaylistSongs(normalized, cleanUser, password, plId).getOrNull()
                            } ?: return@async null
                        }
                        val coverUrl = summary.coverArt?.trim()?.takeIf { it.isNotEmpty() }
                            ?.let { SubsonicConfig.coverArtUrl(normalized, it) }
                            ?: detail.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
                        SubsonicPlaylist(
                            id = plId,
                            name = summary.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Playlist",
                            comment = summary.comment?.trim()?.takeIf { it.isNotEmpty() },
                            coverArtUrl = coverUrl,
                            songs = detail,
                        )
                    }
                }.awaitAll().filterNotNull()
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Fetches tracks for a single playlist via `/rest/getPlaylist.view`. */
    suspend fun getPlaylistSongs(
        baseUrl: String,
        username: String,
        password: String,
        playlistId: String,
    ): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            val cleanId = playlistId.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }
            require(password.isNotEmpty()) { "Password is required" }
            require(cleanId.isNotEmpty()) { "Playlist ID is required" }

            val url = buildEndpointUrl(
                normalizedBaseUrl = normalized,
                endpoint = "getPlaylist.view",
                username = cleanUser,
                password = password,
                extraParams = mapOf("id" to cleanId),
            )
            val body = executeJsonRequest(
                client = Http.client,
                url = url,
                maxBytes = MAX_PAGE_BODY_BYTES,
                retryOnTransient = true,
            )
            body.playlist?.entry.orEmpty().mapNotNull { mapSong(normalized, it) }
        }.onFailure { if (it is CancellationException) throw it }
    }

    internal fun mapSong(
        baseUrl: String,
        item: SubsonicSong,
        fallbackAlbumName: String? = null,
        fallbackAlbumArtist: String? = null,
        fallbackCoverArt: String? = null,
    ): Song? {
        val id = item.id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val genre = item.genres
            ?.mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(", ")
            ?: item.genre?.trim()?.takeIf { it.isNotEmpty() }
        val albumArtist = item.albumArtist?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.displayAlbumArtist?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackAlbumArtist?.trim()?.takeIf { it.isNotEmpty() }
        val artist = item.displayArtist?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.artist?.trim()?.takeIf { it.isNotEmpty() }
            ?: albumArtist.orEmpty()
        val coverArtId = item.coverArt?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackCoverArt?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.albumId?.trim()?.takeIf { it.isNotEmpty() }
        return SubsonicConfig.songFromFields(
            baseUrl = baseUrl,
            songId = id,
            title = item.title.orEmpty(),
            artist = artist,
            albumName = item.album?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackAlbumName,
            albumArtist = albumArtist,
            durationSeconds = item.duration,
            coverArtId = coverArtId,
            suffix = item.suffix,
            genre = genre,
            year = item.year,
            sampleRateHz = item.samplingRate,
            bitDepth = item.bitDepth,
            channels = item.channelCount,
            sizeBytes = item.size,
            discNumber = item.discNumber,
            trackNumber = item.track,
        )
    }

    private fun validateBaseUrl(raw: String): String {
        require(SubsonicConfig.hasValidServerUrl(raw)) { "Enter a valid Subsonic server URL" }
        val normalized = SubsonicConfig.normalizeUrl(raw)
        SubsonicConfig.cleartextRefusal(normalized, cleartextPermitted(normalized))?.let {
            throw IOException(it)
        }
        return normalized
    }

    @Serializable
    internal data class SubsonicEnvelope(
        @SerialName("subsonic-response") val response: SubsonicBody? = null,
    )

    @Serializable
    internal data class SubsonicBody(
        @SerialName("status") val status: String? = null,
        @SerialName("version") val version: String? = null,
        @SerialName("type") val type: String? = null,
        @SerialName("serverVersion") val serverVersion: String? = null,
        @SerialName("openSubsonic") val openSubsonic: Boolean? = null,
        @SerialName("error") val error: SubsonicError? = null,
        @SerialName("searchResult3") val searchResult3: SearchResult3? = null,
        @SerialName("albumList2") val albumList2: AlbumList2? = null,
        @SerialName("album") val album: AlbumDetail? = null,
        @SerialName("starred2") val starred2: Starred2? = null,
        @SerialName("playlists") val playlists: PlaylistsWrapper? = null,
        @SerialName("playlist") val playlist: PlaylistDetail? = null,
    )

    @Serializable
    internal data class SubsonicError(
        @SerialName("code") val code: Int? = null,
        @SerialName("message") val message: String? = null,
    )

    @Serializable
    internal data class SearchResult3(
        @SerialName("song") val song: List<SubsonicSong>? = null,
    )

    @Serializable
    internal data class AlbumList2(
        @SerialName("album") val album: List<SubsonicAlbum>? = null,
    )

    @Serializable
    internal data class SubsonicAlbum(
        @SerialName("id") val id: String? = null,
        @SerialName("name") val name: String? = null,
        @SerialName("artist") val artist: String? = null,
        @SerialName("coverArt") val coverArt: String? = null,
    )

    @Serializable
    internal data class AlbumDetail(
        @SerialName("id") val id: String? = null,
        @SerialName("name") val name: String? = null,
        @SerialName("song") val song: List<SubsonicSong>? = null,
    )

    @Serializable
    internal data class Starred2(
        @SerialName("song") val song: List<SubsonicSong>? = null,
    )

    @Serializable
    internal data class PlaylistsWrapper(
        @SerialName("playlist") val playlist: List<PlaylistSummary>? = null,
    )

    @Serializable
    internal data class PlaylistSummary(
        @SerialName("id") val id: String? = null,
        @SerialName("name") val name: String? = null,
        @SerialName("comment") val comment: String? = null,
        @SerialName("coverArt") val coverArt: String? = null,
        @SerialName("songCount") val songCount: Int? = null,
    )

    @Serializable
    internal data class PlaylistDetail(
        @SerialName("id") val id: String? = null,
        @SerialName("name") val name: String? = null,
        @SerialName("entry") val entry: List<SubsonicSong>? = null,
    )

    @Serializable
    internal data class SubsonicGenre(
        @SerialName("name") val name: String? = null,
    )

    @Serializable
    internal data class SubsonicSong(
        @SerialName("id") val id: String? = null,
        @SerialName("title") val title: String? = null,
        @SerialName("album") val album: String? = null,
        @SerialName("albumId") val albumId: String? = null,
        @SerialName("artist") val artist: String? = null,
        @SerialName("displayArtist") val displayArtist: String? = null,
        @SerialName("albumArtist") val albumArtist: String? = null,
        @SerialName("displayAlbumArtist") val displayAlbumArtist: String? = null,
        @SerialName("track") val track: Int? = null,
        @SerialName("discNumber") val discNumber: Int? = null,
        @SerialName("year") val year: Int? = null,
        @SerialName("genre") val genre: String? = null,
        @SerialName("genres") val genres: List<SubsonicGenre>? = null,
        @SerialName("coverArt") val coverArt: String? = null,
        @SerialName("size") val size: Long? = null,
        @SerialName("suffix") val suffix: String? = null,
        @SerialName("duration") val duration: Int? = null,
        @SerialName("samplingRate") val samplingRate: Int? = null,
        @SerialName("bitDepth") val bitDepth: Int? = null,
        @SerialName("channelCount") val channelCount: Int? = null,
    )
}
