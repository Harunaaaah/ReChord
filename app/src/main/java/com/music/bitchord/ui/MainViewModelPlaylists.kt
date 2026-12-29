package com.music.bitchord.ui

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.music.bitchord.R
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.auth.SignedIn
import com.music.bitchord.auth.GoogleAccountSession
import com.music.bitchord.auth.YouTubeProfile
import com.music.bitchord.auth.profileId
import com.music.bitchord.auth.sessionId
import com.music.bitchord.auth.adjacentProfile
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.playlists.LibrarySnapshotCache
import com.music.bitchord.data.local.LocalMediaRepository
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.playlists.LikedOrderStore
import com.music.bitchord.data.playlists.OnlineLikeCoordinator
import com.music.bitchord.data.playlists.PlaylistMembershipIndex
import com.music.bitchord.data.playlists.PlaylistMutationCoordinator
import com.music.bitchord.data.playlists.PlaylistSnapshotCache
import com.music.bitchord.data.model.hasYouTubeIdentity
import com.music.bitchord.data.model.isYouTubeVideoId
import com.music.bitchord.data.playlist.PlaylistInsertPosition
import com.music.bitchord.data.playlist.PlaylistMetadata
import com.music.bitchord.data.playlist.dedupeSongsByVideoId
import com.music.bitchord.data.playlist.isNewestFirstPlaylist
import com.music.bitchord.data.playlist.playlistEntryKey
import com.music.bitchord.data.playlist.preservePlaylistAddedOrder
import com.music.bitchord.data.playlist.removePlaylistEntry
import com.music.bitchord.playback.SessionTasteFeedback
import com.music.bitchord.data.TopPicks
import com.music.bitchord.data.stats.ArtistFacts
import com.music.bitchord.data.AppleArtistPhotos
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.TopPick
import com.music.bitchord.data.model.TopPickKind
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import android.util.Log
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException
import com.music.bitchord.data.model.SPOTIFY_MISSING_PREFIX
import com.music.bitchord.data.model.SPOTIFY_PENDING_PREFIX
import com.music.bitchord.data.spotify.SPOTIFY_PAGE_PREFIX
import com.music.bitchord.data.spotify.SpotifyImporter
import com.music.bitchord.data.spotify.SpotifyLibrary
import com.music.bitchord.data.spotify.SpotifyTrack
import com.music.bitchord.data.lyrics.EmbeddedLyrics
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsRepository
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.navigation.AppNavigator
import com.music.bitchord.ui.navigation.ReleasePages
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.PlaybackTracker
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.auth.CapturedSession
import com.music.bitchord.auth.WebSessionMode
import com.music.bitchord.auth.BrowserSession
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.AccountChannel
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.KeyedMix
import com.music.bitchord.data.model.withoutRepeatsOf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.LibraryState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.PlaylistPrivacy
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SongMenu
import com.music.bitchord.data.model.SubscriptionState
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.EntityType
import com.music.bitchord.data.settings.SearchHistory
import com.music.bitchord.download.Downloads
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.music.bitchord.data.sources.AddonSource
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.playback.cache.AudioCache
import com.music.bitchord.playback.queue.BoundedContextRequests
import com.music.bitchord.playback.resolve.DirectSourceGate
import com.music.bitchord.playback.contextEntryKey
import com.music.bitchord.playback.resolve.StreamChoice
import com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.music.bitchord.data.local.LocalGroup
import com.music.bitchord.data.local.LocalGroups
import com.music.bitchord.data.playlists.OfflinePlaylists
import com.music.bitchord.data.local.matchesSearch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import com.music.bitchord.ui.viewmodel.AccountSessionViewModelDelegate
import com.music.bitchord.ui.viewmodel.FeedViewModelDelegate
import com.music.bitchord.ui.viewmodel.LocalLibraryViewModelDelegate
import com.music.bitchord.ui.viewmodel.LyricsViewModelDelegate
import com.music.bitchord.ui.viewmodel.PlaylistManagementViewModelDelegate
import com.music.bitchord.ui.viewmodel.SearchViewModelDelegate
import androidx.lifecycle.viewModelScope

/**
 * Loads the account state behind an opening track menu — the library
 * tokens, and any rating the response happens to state.
 *
 * The rating is only ever taken when it *adds* something: a LIKE or a
 * DISLIKE the library couldn't have told us, such as a disliked track or
 * one liked past the tenth page of Liked Music. An INDIFFERENT is
 * discarded.
 *
 * That asymmetry is not fussiness. This lookup reads a watch queue, and a
 * watch queue routinely renders a liked track with no rating on it at all;
 * believing that silence downgraded songs sitting in Liked Music to
 * "not liked" a beat after their menu opened — the label changing under
 * the user, with no request sent and nothing removed.
 */
internal fun MainViewModel.loadSongMenuImpl(videoId: String?) {
    songMenuJob?.cancel()
    _songMenu.value = null
    if (videoId == null || !_signedIn.value) return
    songMenuJob = viewModelScope.launch {
        val menu = YtMusicRepository.songMenu(videoId).getOrNull() ?: return@launch
        _songMenu.value = menu
        LikeState.rememberStated(videoId, menu.likeStatus)
    }
}

internal fun MainViewModel.songCountLabel(count: Int): String =
    getApplication<Application>().resources.getQuantityString(
        R.plurals.song_count_plural, count, count,
    )

internal fun MainViewModel.existingPlaylistCount(browseId: String): Int? {
    val subtitle = _playlists.value.firstOrNull { it.browseId == browseId }?.subtitle
        ?: (_library.value as? UiState.Success)?.data?.shelves
            ?.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
            ?.items?.firstOrNull { it.browseId == browseId }?.subtitle
    return PlaylistMetadata.fromHeader(subtitle).count
}

/** Re-fetched rather than cached for the session: playlists are edited here. */
internal fun MainViewModel.loadPlaylistsImpl() {
    if (!_signedIn.value || _playlistsLoading.value) return
    val identity = listenerKey()
    _playlistsLoading.value = true
    viewModelScope.launch {
        YtMusicRepository.userPlaylists().onSuccess { fetched ->
            if (identity == listenerKey()) {
                val listener = playlistCacheListener()
                val existingByBrowseId = _playlists.value.associateBy { it.browseId }
                val reconciled = PlaylistSnapshotCache.reconcileUserPlaylists(listener, fetched)
                _playlists.value = reconciled.map { pl ->
                    val local = existingByBrowseId[pl.browseId]
                    if (local != null && PlaylistSnapshotCache.hasPendingMutations(listener, pl.browseId)) {
                        pl.copy(
                            subtitle = local.subtitle.ifBlank { pl.subtitle },
                            thumbnailUrl = local.thumbnailUrl ?: pl.thumbnailUrl,
                        )
                    } else {
                        pl
                    }
                }
                if (listener != null && reconciled.isNotEmpty()) {
                    val cachedOwned = PlaylistSnapshotCache.cachedOwnershipMap(
                        getApplication(),
                        listener,
                        reconciled.map { it.browseId },
                    )
                    if (cachedOwned.isNotEmpty() && identity == listenerKey()) {
                        _playlistOwned.update { current ->
                            cachedOwned + current
                        }
                    }
                }
            }
        }.onFailure {
            if (identity == listenerKey() && _playlists.value.isEmpty()) {
                val cachedPlaylists = LibrarySnapshotCache.readUserPlaylists(getApplication(), identity)
                if (cachedPlaylists.isNotEmpty() && identity == listenerKey() && _playlists.value.isEmpty()) {
                    _playlists.value = PlaylistSnapshotCache.reconcileUserPlaylists(
                        playlistCacheListener(),
                        cachedPlaylists,
                    )
                }
            }
        }
        if (identity == listenerKey()) _playlistsLoading.value = false
    }
}

/**
 * The library feed's Playlists shelf, rewritten by [edit].
 *
 * Every playlist edit has to do this by hand, because the library tab reads
 * `_library` and nothing else — [playlists] is the picker's list, not the
 * tab's — so a rename that only updated that list left the card on screen
 * still bearing the old name.
 *
 * Re-fetching instead is what this replaces, and it did not work: YouTube's
 * `FEmusic_liked_playlists` is eventually consistent, and a fetch fired the
 * moment an edit returns reliably answers with the state from *before* it.
 * So the edit was applied, the feed denied it, and the denial is what
 * reached the screen — the bug this exists to fix. The re-fetch still
 * happens, via [libraryStale], once the tab is next opened and the feed has
 * caught up.
 *
 * A shelf that isn't there yet is created by [edit] returning rows for it
 * (a first playlist has no shelf to add to), and one left empty is dropped —
 * see [LibraryScreen], which draws the create tile with or without a shelf.
 */
internal fun MainViewModel.editPlaylistShelf(edit: (List<ShelfItem>) -> List<ShelfItem>) {
    val page = (_library.value as? UiState.Success)?.data ?: return
    val existing = page.shelves.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
    val items = edit(existing?.items.orEmpty())
    if (items == existing?.items) return
    val shelves = when {
        existing == null && items.isEmpty() -> return
        // No shelf yet: this is the account's first playlist, so the feed
        // has never had one to send. Leads the page, as the feed orders it.
        existing == null ->
            listOf(HomeShelf(YtMusicRepository.PLAYLISTS_SHELF, items)) + page.shelves
        // Emptied by deleting the last playlist. Dropped rather than left as
        // a heading over nothing; the create tile is drawn either way.
        items.isEmpty() -> page.shelves.filterNot { it === existing }
        else -> page.shelves.map { if (it === existing) existing.copy(items = items) else it }
    }
    _library.value = UiState.Success(page.copy(shelves = shelves))
}

/**
 * Restates a playlist's name everywhere it is currently drawn: its card in
 * the library, the picker's list, and its own open page — header and top
 * bar both, which read [DetailPage.title].
 */
internal fun MainViewModel.setPlaylistTitle(playlist: UserPlaylist, title: String) {
    _playlists.value = _playlists.value.map {
        if (it.playlistId == playlist.playlistId) it.copy(title = title) else it
    }
    editPlaylistShelf { items ->
        items.map { if (it.browseId == playlist.browseId) it.copy(title = title) else it }
    }
    releasePages.edit {
        if (it.browseId == playlist.browseId) it.copy(title = title) else it
    }
}

/**
 * Propagates refreshed playlist cover art, title, or subtitle from a completed
 * cache update to the Library tab's Playlists shelf and the Add-to-Playlist picker.
 */
internal fun MainViewModel.syncPlaylistPresentation(
    browseId: String,
    title: String?,
    subtitle: String?,
    thumbnailUrl: String?,
) {
    val nextTitle = title?.takeIf(String::isNotBlank)
    val nextSubtitle = subtitle?.takeIf(String::isNotBlank)
    val nextArt = thumbnailUrl?.takeIf(String::isNotBlank)
    if (nextTitle == null && nextSubtitle == null && nextArt == null) return
    val updatedPlaylists = _playlists.value.map { pl ->
        if (pl.browseId != browseId) pl
        else pl.copy(
            title = nextTitle ?: pl.title,
            subtitle = nextSubtitle ?: pl.subtitle,
            thumbnailUrl = nextArt ?: pl.thumbnailUrl,
        )
    }
    if (updatedPlaylists != _playlists.value) _playlists.value = updatedPlaylists
    editPlaylistShelf { items ->
        items.map { item ->
            if (item.browseId != browseId) item
            else item.copy(
                title = nextTitle ?: item.title,
                subtitle = nextSubtitle ?: item.subtitle,
                thumbnailUrl = nextArt ?: item.thumbnailUrl,
            )
        }
    }
    releasePages.edit { page ->
        if (page.browseId != browseId || page.type != BrowseType.PLAYLIST) page
        else page.copy(
            title = nextTitle ?: page.title,
            subtitle = nextSubtitle ?: page.subtitle,
            thumbnailUrl = nextArt ?: page.thumbnailUrl,
        )
    }
}

/**
 * Adds [song] to every playlist in [playlists] — the picker's ticked rows —
 * and reports how each went, once, when they all have.
 *
 * Not optimistic, unlike a rating: the picker waits for an acknowledged
 * result, and a playlist that shows a track it turned out not to have taken
 * is worse than one that shows it a moment late.
 *
 * Known duplicates are checked against the open page or complete snapshot.
 * An uncached playlist is not scanned in full before the write: doing so
 * can make one tap wait through thousands of continuation rows.
 *
 * One at a time rather than all at once: a burst of parallel edits is
 * exactly what YouTube answers with a rate limit. The check is per playlist, so a track
 * already in one of them is skipped there and still added to the rest.
 */
internal fun MainViewModel.addToPlaylistsImpl(
    playlists: List<UserPlaylist>,
    song: Song,
    allowDuplicates: Boolean = false,
    onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit = { _, _, _ -> },
) {
    if (!requireSignIn() || playlists.isEmpty() || !song.hasYouTubeIdentity()) return onResult(0, 0, 1)
    viewModelScope.launch {
        val outcomes = playlists.map { addOne(it, song, allowDuplicates = allowDuplicates) }
        onResult(
            outcomes.count { it == PlaylistMutationCoordinator.AddOutcome.ADDED },
            outcomes.count { it == PlaylistMutationCoordinator.AddOutcome.ALREADY_THERE },
            outcomes.count {
                it == PlaylistMutationCoordinator.AddOutcome.FAILED ||
                    it == PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED
            },
        )
    }
}

/** Adds [songs] to each selected playlist, serially, counting per-song outcomes rather than per-playlist multiples. */
internal fun MainViewModel.addSongsToPlaylistsImpl(
    playlists: List<UserPlaylist>,
    songs: List<Song>,
    allowDuplicates: Boolean = false,
    onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit = { _, _, _ -> },
) = playlistManagementDelegate.addSongsToPlaylists(playlists, songs, allowDuplicates, onResult)

internal suspend fun MainViewModel.addOne(
    playlist: UserPlaylist,
    song: Song,
    allowDuplicates: Boolean = false,
): PlaylistMutationCoordinator.AddOutcome {
    if (!PlaylistMutationCoordinator.tryBeginAdd(playlist.browseId, song.videoId)) {
        return PlaylistMutationCoordinator.AddOutcome.ALREADY_THERE
    }
    return try {
        PlaylistMutationCoordinator.withPlaylistLock(playlist.browseId) {
            if (!allowDuplicates && knownPlaylistSongs(playlist.browseId).any { it.videoId == song.videoId }) {
                return@withPlaylistLock PlaylistMutationCoordinator.AddOutcome.ALREADY_THERE
            }
            val res = PlaylistMutationCoordinator.addSingleTrack(
                playlistId = playlist.playlistId,
                browseId = playlist.browseId,
                song = song,
                allowDuplicates = allowDuplicates,
            )
            when (res.outcome) {
                PlaylistMutationCoordinator.AddOutcome.ADDED -> {
                    libraryStale = true
                    applyLocalPlaylistAdds(
                        browseId = playlist.browseId,
                        entries = listOf((res.song ?: song) to res.setVideoId),
                        allowDuplicates = allowDuplicates,
                    )
                }
                PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED -> {
                    resolvePlaylistOwnership(playlist.browseId, force = true)
                }
                else -> Unit
            }
            res.outcome
        }
    } finally {
        PlaylistMutationCoordinator.endAdd(playlist.browseId, song.videoId)
    }
}

/**
 * Creates a playlist, seeded with [song] when the flow started from a
 * track's menu — one request, so it can't half-succeed into an empty
 * playlist the user has to add to again.
 */
/** A failed edit keeps local data unchanged and gives a retry hint. */
internal fun MainViewModel.showPlaylistEditFailure() {
    Toast.makeText(getApplication(), R.string.playlist_edit_failed, Toast.LENGTH_SHORT).show()
}

internal fun MainViewModel.createPlaylistImpl(
    title: String,
    privacy: PlaylistPrivacy,
    song: Song? = null,
    onResult: (Boolean) -> Unit = {},
) {
    if (!requireSignIn()) {
        onResult(false)
        return
    }
    val validSong = song?.takeIf { it.hasYouTubeIdentity() }
    if (song != null && validSong == null) {
        showPlaylistEditFailure()
        onResult(false)
        return
    }
    val name = title.trim().ifBlank { text(R.string.new_playlist) }
    viewModelScope.launch {
        YtMusicRepository.createPlaylist(
            title = name,
            privacy = privacy,
            videoIds = listOfNotNull(validSong?.videoId),
        ).fold(
            onSuccess = { playlistId ->
                val seedSongs = PlaylistMutationCoordinator.sanitizeForNewPlaylist(listOfNotNull(validSong))
                publishCreatedPlaylist(
                    playlistId = playlistId,
                    title = name,
                    subtitle = if (seedSongs.isNotEmpty()) {
                        getApplication<Application>().resources.getQuantityString(
                            R.plurals.song_count_plural, seedSongs.size, seedSongs.size,
                        )
                    } else "",
                    thumbnailUrl = validSong?.thumbnailUrl,
                    songs = seedSongs,
                )
                onResult(true)
            },
            onFailure = {
                showPlaylistEditFailure()
                onResult(false)
            },
        )
    }
}

/** Account-only batch create; never falls back to a different destination. */
internal fun MainViewModel.createPlaylistImpl(
    title: String,
    privacy: PlaylistPrivacy,
    songs: List<Song>,
    onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit,
) {
    if (songs.isEmpty()) {
        onResult(0, 0, 0)
        return
    }
    if (!requireSignIn()) {
        onResult(0, 0, songs.size)
        return
    }
    val validSongs = songs.filter { it.hasYouTubeIdentity() }
    if (validSongs.isEmpty()) {
        onResult(0, 0, songs.size)
        return
    }
    val name = title.trim().ifBlank { text(R.string.new_playlist) }
    val uniqueSongs = validSongs.distinctBy { it.videoId }
    viewModelScope.launch {
        val initial = uniqueSongs.take(50)
        val playlistId = YtMusicRepository.createPlaylist(
            title = name,
            privacy = privacy,
            videoIds = initial.map { it.videoId },
        ).getOrNull()
        if (playlistId == null) {
            onResult(0, 0, songs.size)
            return@launch
        }
        val browseId = "VL$playlistId"
        val accepted = initial.mapTo(HashSet()) { it.videoId }
        val mintedIds = HashMap<String, String>()
        // Each later chunk has its own acknowledgement and bounded timeout verification.
        uniqueSongs.drop(50).chunked(50).forEach { chunk ->
            val res = PlaylistMutationCoordinator.addTrackChunk(
                playlistId = playlistId,
                browseId = browseId,
                chunk = chunk,
            )
            res.accepted.forEach { (song, setId) ->
                accepted.add(song.videoId)
                if (!setId.isNullOrBlank()) mintedIds[song.videoId] = setId
            }
        }
        val acceptedSongs = PlaylistMutationCoordinator.sanitizeForNewPlaylist(
            uniqueSongs.filter { it.videoId in accepted },
        ).map { s -> mintedIds[s.videoId]?.let { s.copy(setVideoId = it) } ?: s }
        publishCreatedPlaylist(
            playlistId = playlistId,
            title = name,
            subtitle = getApplication<Application>().resources.getQuantityString(
                R.plurals.song_count_plural, accepted.size, accepted.size,
            ),
            thumbnailUrl = acceptedSongs.firstOrNull()?.thumbnailUrl,
            songs = acceptedSongs,
        )
        val counted = HashSet<String>()
        var added = 0
        var alreadyThere = 0
        var failed = 0
        songs.forEach { song ->
            when {
                song.videoId !in accepted -> failed++
                counted.add(song.videoId) -> added++
                else -> alreadyThere++
            }
        }
        onResult(added, alreadyThere, failed)
    }
}

/** Publish only metadata established by an acknowledged account create. */
internal suspend fun MainViewModel.publishCreatedPlaylist(
    playlistId: String,
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    songs: List<Song> = emptyList(),
) {
    // The account owns a playlist it has just created; no lookup needed.
    val rawId = playlistId.removePrefix("VL")
    val browseId = "VL$rawId"
    val created = UserPlaylist(
        playlistId = rawId,
        title = title,
        subtitle = subtitle,
        thumbnailUrl = thumbnailUrl,
    )
    setPlaylistOwned(browseId, true)
    playlistCacheListener()?.let { listener ->
        PlaylistSnapshotCache.recordPlaylistCreated(listener, created)
        // Seed snapshot BEFORE updating `_playlists` so PlaylistMembershipIndex
        // sees the freshly seeded snapshot instead of racing with an uncached sync.
        PlaylistSnapshotCache.seed(
            context = getApplication(),
            listener = listener,
            browseId = browseId,
            songs = songs,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            owned = true,
        ).join()
    }
    libraryStale = true
    _playlists.value = listOf(created) +
        _playlists.value.filterNot { it.playlistId.removePrefix("VL") == rawId }
    editPlaylistShelf { items ->
        listOf(
            ShelfItem(
                title = created.title,
                subtitle = created.subtitle,
                thumbnailUrl = created.thumbnailUrl,
                videoId = null,
                browseId = created.browseId,
            ),
        ) + items.filterNot { it.browseId == created.browseId }
    }
}

internal fun MainViewModel.createPlaylistWithVideoIdsImpl(
    title: String,
    privacy: PlaylistPrivacy,
    videoIds: List<String>,
    songs: List<Song> = emptyList(),
    forceLocal: Boolean = false,
    coverUrl: String? = null,
    /** [savedLocally] is true when the playlist went to this device, not YouTube Music. */
    onResult: ((browseId: String?, title: String, savedLocally: Boolean) -> Unit)? = null,
) {
    val name = title.trim().ifBlank { text(R.string.new_playlist) }
    val cleanIds = videoIds.filter {
        it.isNotBlank() &&
            !it.startsWith(SPOTIFY_PENDING_PREFIX) &&
            !it.startsWith(SPOTIFY_MISSING_PREFIX) &&
            com.music.bitchord.data.sources.SourceRegistry.parseTrackKey(it) == null
    }.distinct()
    val uniqueSongs = songs.distinctBy { it.videoId }
    viewModelScope.launch {
        if (!forceLocal && authStore.isSignedIn && cleanIds.isNotEmpty()) {
            val initialBatch = cleanIds.take(50)
            YtMusicRepository.createPlaylist(
                title = name,
                privacy = privacy,
                videoIds = initialBatch,
            ).fold(
                onSuccess = { playlistId ->
                    val rawId = playlistId.removePrefix("VL")
                    val browseId = "VL$rawId"
                    val songsById = songs.associateBy { it.videoId }
                    val acceptedIds = LinkedHashSet(initialBatch)
                    val mintedIds = HashMap<String, String>()
                    var partialFailure = false
                    cleanIds.drop(50).chunked(50).forEach { chunk ->
                        val chunkSongs = chunk.map { id ->
                            songsById[id] ?: Song(videoId = id, title = "", artist = "", thumbnailUrl = null)
                        }
                        val res = PlaylistMutationCoordinator.addTrackChunk(
                            playlistId = rawId,
                            browseId = browseId,
                            chunk = chunkSongs,
                        )
                        res.accepted.forEach { (s, setId) ->
                            acceptedIds.add(s.videoId)
                            if (!setId.isNullOrBlank()) mintedIds[s.videoId] = setId
                        }
                        if (res.failedCount > 0) partialFailure = true
                    }
                    val seedSongs = PlaylistMutationCoordinator.sanitizeForNewPlaylist(
                        acceptedIds.mapNotNull { songsById[it] },
                    ).map { s -> mintedIds[s.videoId]?.let { s.copy(setVideoId = it) } ?: s }
                    val count = acceptedIds.size
                    publishCreatedPlaylist(
                        playlistId = rawId,
                        title = name,
                        subtitle = getApplication<Application>().resources.getQuantityString(
                            R.plurals.song_count_plural, count, count,
                        ),
                        thumbnailUrl = seedSongs.firstOrNull()?.thumbnailUrl,
                        songs = seedSongs,
                    )
                    if (partialFailure) showPlaylistEditFailure()
                    onResult?.invoke(browseId, name, false)
                },
                onFailure = {
                    val local = com.music.bitchord.data.spotify.LocalPlaylistStore.savePlaylist(name, uniqueSongs, coverUrl)
                    onResult?.invoke(local.browseId, local.title, true)
                },
            )
        } else {
            val local = com.music.bitchord.data.spotify.LocalPlaylistStore.savePlaylist(name, uniqueSongs, coverUrl)
            onResult?.invoke(local.browseId, local.title, true)
        }
    }
}

/**
 * Drops [song] from the playlist optimistically on screen and reconciles
 * with YouTube Music under the per-playlist mutation lock (rolling back on failure).
 */
internal fun MainViewModel.removeFromPlaylistImpl(
    browseId: String,
    song: Song,
    onRemoved: (resolvedSetVideoId: String?) -> Unit = {},
) {
    if (!requireSignIn()) return
    val guardKey = song.setVideoId ?: song.videoId
    if (!PlaylistMutationCoordinator.tryBeginRemove(browseId, guardKey)) return
    val playlistId = browseId.removePrefix("VL")
    val listener = playlistCacheListener()
    val priorSubtitle = _playlists.value.firstOrNull { it.browseId == browseId }?.subtitle
        ?: releasePages.first(browseId)?.subtitle
    var removedIndexOnOpen = -1
    var optimisticCount: Int? = null
    var priorCopyCountOnOpen = 0
    releasePages.edit { page ->
        val songs = (page.songs as? UiState.Success)?.data
        if (page.browseId != browseId || songs == null) {
            page
        } else {
            val (next, idx) = removePlaylistEntry(songs, song.videoId, song.setVideoId)
            if (idx < 0) {
                page
            } else {
                removedIndexOnOpen = idx
                priorCopyCountOnOpen = songs.count { it.videoId == song.videoId }
                optimisticCount = next.size
                page.copy(
                    songs = if (next.isEmpty()) UiState.Error(text(R.string.no_tracks_here))
                        else UiState.Success(next),
                    subtitle = songCountLabel(next.size),
                )
            }
        }
    }
    val immediateCount = optimisticCount ?: existingPlaylistCount(browseId)?.let { (it - 1).coerceAtLeast(0) }
    immediateCount?.let { count ->
        syncPlaylistPresentation(browseId, title = null, subtitle = songCountLabel(count), thumbnailUrl = null)
    }
    val optimisticRemoval = PlaylistSnapshotCache.pendingRemoved(song.videoId, song.setVideoId)
    val displacedPending = if (listener != null) {
        PlaylistSnapshotCache.recordPendingOnly(
            listener = listener,
            browseId = browseId,
            mutation = optimisticRemoval,
        )
    } else {
        emptyList()
    }

    fun rollbackRemoval() {
        if (listener != null) {
            PlaylistSnapshotCache.rollbackPending(
                listener = listener,
                browseId = browseId,
                mutation = optimisticRemoval,
                displaced = displacedPending,
            )
        }
        var restoredCount: Int? = null
        if (removedIndexOnOpen >= 0) {
            releasePages.edit { page ->
                if (page.browseId != browseId) return@edit page
                val current = when (val state = page.songs) {
                    is UiState.Success -> state.data
                    is UiState.Error -> if (state.message == text(R.string.no_tracks_here)) emptyList() else return@edit page
                    UiState.Loading -> return@edit page
                }
                val alreadyPresent = if (!song.setVideoId.isNullOrBlank()) {
                    current.any { it.setVideoId == song.setVideoId }
                } else {
                    current.count { it.videoId == song.videoId } >= priorCopyCountOnOpen
                }
                if (alreadyPresent) return@edit page
                val insertAt = removedIndexOnOpen.coerceIn(0, current.size)
                val restored = ArrayList<Song>(current.size + 1).apply {
                    addAll(current)
                    add(insertAt, song)
                }
                restoredCount = restored.size
                page.copy(
                    songs = UiState.Success(restored),
                    subtitle = songCountLabel(restored.size),
                )
            }
        }
        val rollbackSubtitle = restoredCount?.let(::songCountLabel)
            ?: priorSubtitle?.takeIf(String::isNotBlank)
        rollbackSubtitle?.let { sub ->
            syncPlaylistPresentation(browseId, title = null, subtitle = sub, thumbnailUrl = null)
        }
        showPlaylistEditFailure()
    }

    viewModelScope.launch {
        try {
            PlaylistMutationCoordinator.withPlaylistLock(browseId) {
                val resolvedSetVideoId = song.setVideoId
                    ?: listener?.let { activeListener ->
                        // Bypass the optimistic removal overlay so a cached row's real setVideoId
                        // can still be looked up without falling back to a full network scan.
                        PlaylistSnapshotCache.read(
                            getApplication(),
                            activeListener,
                            browseId,
                            applyPending = false,
                        )?.songs?.firstOrNull { it.videoId == song.videoId }?.setVideoId
                    }
                    ?: kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                        YtMusicRepository.playlistEntries(browseId).getOrNull()
                            ?.firstOrNull { it.videoId == song.videoId }?.setVideoId
                    }
                if (resolvedSetVideoId == null) {
                    rollbackRemoval()
                    return@withPlaylistLock
                }
                YtMusicRepository.removeFromPlaylist(
                    playlistId,
                    listOf(resolvedSetVideoId to song.videoId),
                ).fold(
                    onSuccess = {
                        libraryStale = true
                        var updatedCount: Int? = null
                        val needsCollageRefresh = java.util.concurrent.atomic.AtomicBoolean(false)
                        if (listener != null) {
                            PlaylistSnapshotCache.recordLocalEdit(
                                context = getApplication(),
                                listener = listener,
                                browseId = browseId,
                                mutation = PlaylistSnapshotCache.pendingRemoved(song.videoId, resolvedSetVideoId),
                                subtitleForSongs = { rows -> songCountLabel(rows.size) },
                            ) { rows ->
                                val (next, removedIndex) = removePlaylistEntry(rows, song.videoId, resolvedSetVideoId)
                                updatedCount = next.size
                                needsCollageRefresh.set(
                                    PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(
                                        removedIndex = if (removedIndex >= 0) removedIndex else removedIndexOnOpen,
                                        remainingCount = next.size,
                                    ),
                                )
                                next
                            }.join()
                            // If snapshot was uncached, keep PlaylistMembershipIndex in sync immediately
                            // when no other copy of this track remains on the open page.
                            if (updatedCount == null) {
                                val stillHasCopyOpen = (releasePages.first(browseId)
                                    ?.songs as? UiState.Success)?.data?.any { it.videoId == song.videoId } == true
                                if (!stillHasCopyOpen) {
                                    PlaylistMembershipIndex.onOnlineSongRemoved(listener, browseId, song.videoId)
                                }
                            }
                            val finalCount = updatedCount ?: immediateCount
                            finalCount?.let { count ->
                                syncPlaylistPresentation(
                                    browseId,
                                    title = null,
                                    subtitle = songCountLabel(count),
                                    thumbnailUrl = null,
                                )
                            }
                            if (needsCollageRefresh.get() ||
                                (updatedCount == null &&
                                    PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(
                                        removedIndex = removedIndexOnOpen,
                                        remainingCount = optimisticCount ?: Int.MAX_VALUE,
                                    ))
                            ) {
                                PlaylistSnapshotCache.requestSync(
                                    getApplication(), listener, browseId, force = true, bypassProbeCooldown = true,
                                )
                            }
                        }
                        onRemoved(resolvedSetVideoId)
                    },
                    onFailure = { rollbackRemoval() },
                )
            }
        } finally {
            PlaylistMutationCoordinator.endRemove(browseId, guardKey)
        }
    }
}

internal fun MainViewModel.addSuggestedSongImpl(browseId: String, song: Song) {
    if (!requireSignIn() || !song.hasYouTubeIdentity()) return
    if (!PlaylistMutationCoordinator.tryBeginAdd(browseId, song.videoId)) return
    val playlistId = browseId.removePrefix("VL")
    val openBefore = releasePages.first(browseId)
    val priorSubtitle = openBefore?.subtitle
        ?: _playlists.value.firstOrNull { it.browseId == browseId }?.subtitle
    val priorThumbnail = openBefore?.thumbnailUrl
    val newestFirst = isNewestFirstPlaylist(browseId)
    var optimisticallyInserted = false
    releasePages.edit { page ->
        if (page.browseId != browseId) return@edit page
        val filteredSuggestions = page.suggestedSongs.filterNot { it.videoId == song.videoId }
        val existing = when (val state = page.songs) {
            is UiState.Success -> state.data
            is UiState.Error -> if (state.message == text(R.string.no_tracks_here)) emptyList() else null
            UiState.Loading -> null
        }
        if (existing == null || existing.any { it.videoId == song.videoId }) {
            page.copy(suggestedSongs = filteredSuggestions)
        } else {
            val newestRank = existing.mapIndexed { i, entry ->
                entry.playlistAddedOrdinal ?: if (newestFirst) (existing.size - i).toLong() else (i + 1).toLong()
            }.maxOrNull() ?: 0L
            val optimistic = song.copy(
                setVideoId = null,
                playlistAddedOrdinal = newestRank + 1L,
                thumbnailUrl = song.thumbnailUrl ?: page.thumbnailUrl,
            )
            val next = existing + optimistic
            optimisticallyInserted = true
            page.copy(
                songs = UiState.Success(next),
                subtitle = songCountLabel(next.size),
                thumbnailUrl = page.thumbnailUrl ?: optimistic.thumbnailUrl,
                suggestedSongs = filteredSuggestions,
            )
        }
    }
    viewModelScope.launch {
        try {
            PlaylistMutationCoordinator.withPlaylistLock(browseId) {
                val res = PlaylistMutationCoordinator.addSingleTrack(
                    playlistId = playlistId,
                    browseId = browseId,
                    song = song,
                )
                if (res.outcome == PlaylistMutationCoordinator.AddOutcome.ADDED) {
                    libraryStale = true
                    applyLocalPlaylistAdds(browseId, listOf((res.song ?: song) to res.setVideoId))
                } else {
                    if (optimisticallyInserted) {
                        var revertedCount: Int? = null
                        releasePages.edit { page ->
                            if (page.browseId != browseId) return@edit page
                            val restoredSuggestions = if (page.suggestedSongs.any { it.videoId == song.videoId }) {
                                page.suggestedSongs
                            } else {
                                listOf(song) + page.suggestedSongs
                            }
                            val current = (page.songs as? UiState.Success)?.data
                            if (current == null) {
                                page.copy(suggestedSongs = restoredSuggestions)
                            } else {
                                val (reverted, _) = removePlaylistEntry(current, song.videoId, null)
                                revertedCount = reverted.size
                                page.copy(
                                    songs = if (reverted.isEmpty()) UiState.Error(text(R.string.no_tracks_here))
                                        else UiState.Success(reverted),
                                    subtitle = songCountLabel(reverted.size),
                                    thumbnailUrl = priorThumbnail,
                                    suggestedSongs = restoredSuggestions,
                                )
                            }
                        }
                        val rollbackSubtitle = revertedCount?.let(::songCountLabel)
                            ?: priorSubtitle?.takeIf(String::isNotBlank)
                        rollbackSubtitle?.let { sub ->
                            syncPlaylistPresentation(browseId, title = null, subtitle = sub, thumbnailUrl = null)
                        }
                    }
                    if (res.outcome == PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED) {
                        resolvePlaylistOwnership(browseId, force = true)
                    }
                    showPlaylistEditFailure()
                }
            }
        } finally {
            PlaylistMutationCoordinator.endAdd(browseId, song.videoId)
        }
    }
}

internal suspend fun MainViewModel.applyLocalPlaylistAdds(
    browseId: String,
    entries: List<Pair<Song, String?>>,
    allowDuplicates: Boolean = false,
) {
    if (entries.isEmpty()) return
    val newestFirst = isNewestFirstPlaylist(browseId)
    val cacheEntries = entries.map { (song, setVideoId) ->
        // Leave playlistAddedOrdinal null for cache/pending records so preservePlaylistAddedOrder
        // always assigns highest+1 on both cached and uncached first-load snapshots.
        song.copy(setVideoId = setVideoId, playlistAddedOrdinal = null)
    }
    PlaylistMembershipIndex.onOnlineSongsAdded(playlistCacheListener(), browseId, cacheEntries)
    var openCountAfter: Int? = null
    releasePages.edit { page ->
        if (page.browseId != browseId) return@edit page
        val songs = when (val state = page.songs) {
            is UiState.Success -> state.data
            is UiState.Error -> if (state.message == text(R.string.no_tracks_here)) emptyList() else return@edit page
            UiState.Loading -> return@edit page
        }
        val next = playlistManagementDelegate.mergeOpenPlaylistAdds(
            songs = songs,
            entries = cacheEntries,
            newestFirst = newestFirst,
            fallbackThumbnail = page.thumbnailUrl,
            allowDuplicates = allowDuplicates,
        )
        openCountAfter = next.size
        val nextArt = page.thumbnailUrl?.takeIf(String::isNotBlank)
            ?: cacheEntries.firstNotNullOfOrNull { it.thumbnailUrl }
        page.copy(
            songs = UiState.Success(next),
            subtitle = songCountLabel(next.size),
            thumbnailUrl = nextArt,
        )
    }
    val listener = playlistCacheListener()
    val needsCollageRefresh = java.util.concurrent.atomic.AtomicBoolean(false)
    var cachedCountAfter: Int? = null
    if (listener != null) {
        PlaylistSnapshotCache.recordLocalEdits(
            context = getApplication(),
            listener = listener,
            browseId = browseId,
            mutations = cacheEntries.map { PlaylistSnapshotCache.pendingAdded(it, PlaylistInsertPosition.TAIL) },
            subtitleForSongs = { rows -> songCountLabel(rows.size) },
            thumbnailForSongs = { rows, existing ->
                existing?.takeIf(String::isNotBlank) ?: rows.firstNotNullOfOrNull { it.thumbnailUrl }
            },
        ) { rows ->
            val next = playlistManagementDelegate.mergeCachedPlaylistAdds(rows, cacheEntries, allowDuplicates)
            cachedCountAfter = next.size
            needsCollageRefresh.set(next.size <= 4)
            next
        }.join()
    }
    val finalCount = cachedCountAfter
        ?: openCountAfter
        ?: existingPlaylistCount(browseId)?.let { it + cacheEntries.size }
    if (finalCount != null) {
        val fallbackArt = cacheEntries.firstNotNullOfOrNull { it.thumbnailUrl }
            .takeIf { finalCount <= cacheEntries.size }
        syncPlaylistPresentation(
            browseId,
            title = null,
            subtitle = songCountLabel(finalCount),
            thumbnailUrl = fallbackArt,
        )
    }
    if (listener != null && needsCollageRefresh.get()) {
        PlaylistSnapshotCache.requestSync(
            getApplication(), listener, browseId, force = true, bypassProbeCooldown = true,
        )
    }
}
