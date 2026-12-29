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
 * Sets (or clears) the thumbs rating on [videoId] via [OnlineLikeCoordinator]
 * so phone UI, TV, notification, widget, watch, and Android Auto share one
 * per-`videoId` serialized write owner.
 */
internal fun MainViewModel.setLikeImpl(videoId: String, status: LikeStatus, song: Song? = null) {
    if (!requireSignIn()) return
    if (!videoId.isYouTubeVideoId()) return
    if (song != null && !song.hasYouTubeIdentity()) return
    val previous = likeStatusOf(videoId)
    if (previous == status && !OnlineLikeCoordinator.hasPendingMutation(videoId)) return
    val listener = playlistCacheListener()
    val resolvedSong = (song ?: findKnownSong(videoId))?.copy(
        setVideoId = null,
        playlistAddedOrdinal = null,
    )
    if (status == LikeStatus.LIKE) {
        prependToLikedListsUi(videoId, resolvedSong)
        if (listener != null && resolvedSong != null) {
            PlaylistSnapshotCache.recordPendingOnly(
                listener = listener,
                browseId = YtMusicRepository.LIKED_MUSIC,
                mutation = PlaylistSnapshotCache.pendingAdded(
                    resolvedSong,
                    com.music.bitchord.data.playlist.PlaylistInsertPosition.HEAD,
                ),
            )
        }
    } else if (previous == LikeStatus.LIKE) {
        dropFromLikedListsUi(videoId)
        if (listener != null) {
            PlaylistSnapshotCache.recordPendingOnly(
                listener = listener,
                browseId = YtMusicRepository.LIKED_MUSIC,
                mutation = PlaylistSnapshotCache.pendingRemoved(videoId),
            )
        }
    }
    OnlineLikeCoordinator.setLike(
        context = getApplication(),
        videoId = videoId,
        status = status,
        previousConfirmed = previous,
        song = song,
        listener = listener,
        songLookup = ::findKnownSong,
        onRollback = {
            // OnlineLikeCoordinator already restored LikeState to the true confirmed status.
            val rolledBackToLike = LikeState.overrides.value[videoId] == LikeStatus.LIKE
            if (listener != null) {
                PlaylistSnapshotCache.clearPendingForVideo(listener, YtMusicRepository.LIKED_MUSIC, videoId)
            }
            viewModelScope.launch {
                if (listener == null || listener == playlistCacheListener()) {
                    if (rolledBackToLike) {
                        prependToLikedListsUi(videoId, resolvedSong)
                    } else {
                        dropFromLikedListsUi(videoId)
                    }
                }
            }
        },
    )
}

internal fun MainViewModel.applyConfirmedLikeEvent(event: OnlineLikeCoordinator.LikeMutationEvent) {
    if (event.listener != null && event.listener != playlistCacheListener()) return
    libraryStale = true
    feedDelegate.markFeaturedDirty()
    if (event.status == LikeStatus.LIKE) {
        (event.song ?: findKnownSong(event.videoId))?.let {
            SessionTasteFeedback.recordCompletedOrLiked(it, isLike = true)
        }
        prependToLikedListsUi(event.videoId, event.song)
    } else {
        if (event.status == LikeStatus.DISLIKE) {
            (event.song ?: findKnownSong(event.videoId))?.let(SessionTasteFeedback::recordDislike)
        }
        dropFromLikedListsUi(event.videoId)
    }
    if (event.removedFromLibrary) {
        _songMenu.value = _songMenu.value?.copy(inLibrary = false)
    }
}

internal fun MainViewModel.findKnownSong(videoId: String): Song? {
    releasePages.all().forEach { page ->
        (page.songs as? UiState.Success)?.data?.firstOrNull { it.videoId == videoId }?.let { return it }
        page.suggestedSongs.firstOrNull { it.videoId == videoId }?.let { return it }
    }
    (_library.value as? UiState.Success)?.data?.let { lib ->
        lib.likedSongs.firstOrNull { it.videoId == videoId }?.let { return it }
        lib.librarySongs.firstOrNull { it.videoId == videoId }?.let { return it }
    }
    (_history.value as? UiState.Success)?.data?.firstOrNull { it.videoId == videoId }?.let { return it }
    return searchDelegate.findKnownSong(videoId)
}

/**
 * Prepends a newly liked track immediately into the Library Liked Music shelf
 * and any open Liked Music detail page. Snapshot cache writes are owned by
 * [OnlineLikeCoordinator].
 */
internal fun MainViewModel.prependToLikedListsUi(videoId: String, song: Song?) {
    val resolved = (song ?: findKnownSong(videoId))?.copy(
        setVideoId = null,
        playlistAddedOrdinal = null,
    ) ?: return
    _library.update { state ->
        val library = (state as? UiState.Success)?.data
        if (library == null || library.likedSongs.any { it.videoId == videoId }) state
        else UiState.Success(library.copy(likedSongs = listOf(resolved) + library.likedSongs))
    }
    releasePages.edit { page ->
        if (page.browseId != YtMusicRepository.LIKED_MUSIC) return@edit page
        val songs = (page.songs as? UiState.Success)?.data ?: return@edit page
        if (songs.any { it.videoId == videoId }) return@edit page
        val newestRank = songs.mapIndexed { i, entry ->
            entry.playlistAddedOrdinal ?: (songs.size - i).toLong()
        }.maxOrNull() ?: 0L
        page.copy(
            songs = UiState.Success(
                listOf(resolved.copy(playlistAddedOrdinal = newestRank + 1L)) + songs,
            ),
        )
    }
}

/**
 * Takes an un-liked or disliked track out of the Library Liked Music shelf
 * and any open Liked Music page. Snapshot cache writes are owned by
 * [OnlineLikeCoordinator].
 */
internal fun MainViewModel.dropFromLikedListsUi(videoId: String) {
    _library.update { state ->
        val library = (state as? UiState.Success)?.data
        if (library == null || library.likedSongs.none { it.videoId == videoId }) state
        else UiState.Success(library.copy(likedSongs = library.likedSongs.filterNot { it.videoId == videoId }))
    }
    releasePages.edit { page ->
        val songs = (page.songs as? UiState.Success)?.data
        if (page.browseId != YtMusicRepository.LIKED_MUSIC || songs == null) {
            page
        } else {
            page.copy(songs = UiState.Success(songs.filterNot { it.videoId == videoId }))
        }
    }
}


/** As [toggleLike], for the thumb-down. */
internal fun MainViewModel.toggleDislikeImpl(videoId: String): LikeStatus? {
    if (!requireSignIn()) return null
    val previous = likeStatusOf(videoId)
    setLike(
        videoId,
        if (previous == LikeStatus.DISLIKE) {
            LikeStatus.INDIFFERENT
        } else {
            LikeStatus.DISLIKE
        },
    )
    return previous
}

/** Optimistically toggles subscription for an artist page and rolls back on failure. */
internal fun MainViewModel.toggleSubscriptionImpl(browseId: String) {
    if (!requireSignIn()) return
    val current = releasePages.first(browseId)?.subscription ?: return
    val target = !current.subscribed
    setSubscribedOnPage(browseId, target)
    viewModelScope.launch {
        if (YtMusicRepository.setSubscribed(current.channelId, target).isSuccess) {
            // The Library tab's Subscriptions shelf is now out of date.
            libraryStale = true
        } else {
            setSubscribedOnPage(browseId, current.subscribed)
        }
    }
}

/** As [setSavedOnPage], for the artist header's subscribe button. */
internal fun MainViewModel.setSubscribedOnPage(browseId: String, subscribed: Boolean) {
    releasePages.edit { page ->
        val subscription = page.subscription
        if (page.browseId != browseId || subscription == null) {
            page
        } else {
            page.copy(subscription = subscription.copy(subscribed = subscribed))
        }
    }
}
