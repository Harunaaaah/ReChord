package com.music.bitchord.data.subsonic

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Subsonic / OpenSubsonic library exposed as [Song] rows, shaped like the
 * on-device, WebDAV, SMB, and Jellyfin libraries so the same Songs / Artists /
 * Albums / Playlists views can draw it.
 *
 * Synchronizes track favorites (`star.view` / `unstar.view` / `getStarred2.view`)
 * and server playlists (`getPlaylists.view`) directly with the connected server.
 * All in-memory collection updates are serialized and guarded by a session
 * generation counter so disconnecting or switching servers can never be
 * overwritten by stale in-flight responses.
 */
object SubsonicRepository {

    private val sessionMutex = Mutex()
    private val stateLock = Any()
    private val mutationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sessionGeneration = AtomicLong(0L)
    private val mutationCounter = AtomicLong(0L)
    private val latestStarSeq = ConcurrentHashMap<String, Long>()
    private var collectionsJob: Job? = null

    private val _starredSongs = MutableStateFlow<List<Song>>(emptyList())
    val starredSongs: StateFlow<List<Song>> = _starredSongs.asStateFlow()

    private val _starredIds = MutableStateFlow<Set<String>>(emptySet())
    val starredIds: StateFlow<Set<String>> = _starredIds.asStateFlow()

    /** Compose-observable mirror of [starredIds] for reactive heart icons without plumbing extra state. */
    private val _starredIdsCompose = mutableStateOf<Set<String>>(emptySet())
    val starredIdsComposeState: State<Set<String>> get() = _starredIdsCompose

    private val _playlists = MutableStateFlow<List<SubsonicClient.SubsonicPlaylist>>(emptyList())
    val playlists: StateFlow<List<SubsonicClient.SubsonicPlaylist>> = _playlists.asStateFlow()

    fun isStarred(song: Song): Boolean = song.videoId in _starredIds.value

    suspend fun getSongs(): List<Song> {
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) return emptyList()
        val songs = SubsonicClient.listAudioSongs(
            baseUrl = url,
            username = username,
            password = password,
        ).getOrThrow()
        // Best-effort refresh of server favorites and playlists alongside the library listing.
        refreshCollectionsAsync(url, username, password)
        return songs
    }

    suspend fun getStarredSongs(): List<Song> {
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) return emptyList()
        val gen = sessionGeneration.get()
        val songs = SubsonicClient.getStarredSongs(url, username, password).getOrThrow()
        commitStarredIfCurrent(gen, songs)
        return songs
    }

    suspend fun getPlaylistSongs(playlistId: String): List<Song> {
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) return emptyList()
        return SubsonicClient.getPlaylistSongs(url, username, password, playlistId).getOrThrow()
    }

    /**
     * Toggles a track's starred state optimistically in memory and persists it
     * to the Subsonic server via `star.view` / `unstar.view`. Reverts local
     * state only if this toggle is still the newest mutation for [song] within
     * the same server session.
     */
    fun toggleStar(song: Song) {
        val songId = SubsonicConfig.songIdOf(song.videoId) ?: return
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) return

        val gen = sessionGeneration.get()
        val seq = mutationCounter.incrementAndGet()
        val wasStarred: Boolean
        val targetStarred: Boolean
        synchronized(stateLock) {
            if (sessionGeneration.get() != gen) return
            latestStarSeq[songId] = seq
            wasStarred = song.videoId in _starredIds.value
            targetStarred = !wasStarred
            applyStarredLocked(song, targetStarred)
        }

        mutationScope.launch {
            val result = SubsonicClient.setStarred(url, username, password, songId, targetStarred)
            if (result.isFailure) {
                synchronized(stateLock) {
                    if (sessionGeneration.get() == gen && latestStarSeq[songId] == seq) {
                        applyStarredLocked(song, wasStarred)
                    }
                }
            }
        }
    }

    private fun applyStarredLocked(song: Song, starred: Boolean) {
        if (starred) {
            val next = _starredIds.value + song.videoId
            _starredIds.value = next
            _starredIdsCompose.value = next
            if (_starredSongs.value.none { it.videoId == song.videoId }) {
                _starredSongs.value = listOf(song) + _starredSongs.value
            }
        } else {
            val next = _starredIds.value - song.videoId
            _starredIds.value = next
            _starredIdsCompose.value = next
            _starredSongs.value = _starredSongs.value.filterNot { it.videoId == song.videoId }
        }
    }

    private fun commitStarredIfCurrent(gen: Long, songs: List<Song>) {
        synchronized(stateLock) {
            if (sessionGeneration.get() != gen) return
            _starredSongs.value = songs
            val ids = songs.mapTo(HashSet(songs.size)) { it.videoId }
            _starredIds.value = ids
            _starredIdsCompose.value = ids
        }
    }

    private fun refreshCollectionsAsync(url: String, username: String, password: String) {
        val gen = sessionGeneration.get()
        synchronized(stateLock) {
            collectionsJob?.cancel()
            collectionsJob = mutationScope.launch {
                try {
                    SubsonicClient.getStarredSongs(url, username, password).onSuccess { starred ->
                        commitStarredIfCurrent(gen, starred)
                    }
                    SubsonicClient.listPlaylists(url, username, password).onSuccess { lists ->
                        synchronized(stateLock) {
                            if (sessionGeneration.get() == gen) {
                                _playlists.value = lists
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                }
            }
        }
    }

    suspend fun checkSavedConnection(): Result<Unit> {
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) {
            return Result.failure(IllegalStateException("Not configured"))
        }
        return SubsonicClient.ping(url, username, password).map { Unit }
    }

    suspend fun testConnection(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> = SubsonicClient.ping(url.trim(), username.trim(), password).map { Unit }

    /**
     * Verifies credentials with `ping.view` before persisting them so a typo
     * never overwrites a working server configuration.
     */
    suspend fun signInAndSave(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> = sessionMutex.withLock {
        withContext(Dispatchers.IO) {
            val cleanUrl = SubsonicConfig.normalizeUrl(url)
            val cleanUser = username.trim()
            SubsonicClient.ping(cleanUrl, cleanUser, password)
                .getOrElse { return@withContext Result.failure(it) }
            clearCollectionsLocked()
            AppSettings.saveSubsonicSession(
                url = cleanUrl,
                username = cleanUser,
                password = password,
            )
            refreshCollectionsAsync(cleanUrl, cleanUser, password)
            Result.success(Unit)
        }
    }

    suspend fun disconnect() {
        sessionMutex.withLock {
            clearCollectionsLocked()
            AppSettings.clearSubsonic()
        }
    }

    private fun clearCollectionsLocked() {
        synchronized(stateLock) {
            sessionGeneration.incrementAndGet()
            collectionsJob?.cancel()
            collectionsJob = null
            latestStarSeq.clear()
            _starredSongs.value = emptyList()
            _starredIds.value = emptySet()
            _starredIdsCompose.value = emptySet()
            _playlists.value = emptyList()
        }
    }
}
