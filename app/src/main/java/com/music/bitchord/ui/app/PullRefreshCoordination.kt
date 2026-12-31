package com.music.bitchord.ui.app

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.music.bitchord.data.playlists.PlaylistSnapshotCache
import com.music.bitchord.data.spotify.SpotifySnapshotCache
import com.music.bitchord.ui.navigation.AppRoute

/**
 * Single source of truth for which page currently owns [FrostedTopBar]'s circular pull-to-refresh
 * spinner (`RefreshPuck`). Every manually refreshable screen in the app maps to one slot here so
 * no screen ever creates a disconnected local `PullToRefreshState`.
 */
internal enum class PullRefreshSlot {
    HOME,
    EXPLORE,
    MOOD_GENRE,
    LIBRARY,
    MIXES,
    HISTORY,
    SPOTIFY_LIBRARY,
    DETAIL_PLAYLIST,
    DETAIL_ONLINE,
    LOCAL_LIBRARY,
}

internal fun isRefreshablePlaylistBrowseId(browseId: String): Boolean =
    PlaylistSnapshotCache.isPlaylist(browseId) ||
        SpotifySnapshotCache.isSpotifyPlaylist(browseId)

internal fun isOnlineRefreshableDetail(
    browseId: String,
    isLocalDetail: Boolean,
): Boolean {
    if (isLocalDetail) return false
    if (browseId.isBlank()) return false
    if (browseId.startsWith("local:") || browseId.startsWith("remote:") || browseId.startsWith("offline:")) {
        return false
    }
    return !isRefreshablePlaylistBrowseId(browseId)
}

internal fun resolveActivePullSlot(
    route: AppRoute?,
    detailBrowseId: String?,
    isLocalDetail: Boolean,
    selectedTab: Int,
    hasSelectedMoodGenre: Boolean,
    isRefreshablePlaylist: Boolean,
    isOnlineDetail: Boolean,
    isConfiguredLocalRoot: Boolean,
    isSpotifyConnected: Boolean,
): PullRefreshSlot? {
    if (detailBrowseId != null) {
        return when {
            isRefreshablePlaylist -> PullRefreshSlot.DETAIL_PLAYLIST
            isOnlineDetail -> PullRefreshSlot.DETAIL_ONLINE
            detailBrowseId == "local:all" && isConfiguredLocalRoot -> PullRefreshSlot.LOCAL_LIBRARY
            else -> null
        }
    }
    if (route != null) {
        return when (route) {
            AppRoute.Explore -> if (hasSelectedMoodGenre) PullRefreshSlot.MOOD_GENRE else PullRefreshSlot.EXPLORE
            AppRoute.Radio -> PullRefreshSlot.MIXES
            AppRoute.History -> PullRefreshSlot.HISTORY
            AppRoute.Spotify -> if (isSpotifyConnected) PullRefreshSlot.SPOTIFY_LIBRARY else null
            else -> null
        }
    }
    return when (selectedTab) {
        TAB_HOME -> PullRefreshSlot.HOME
        TAB_LIBRARY -> PullRefreshSlot.LIBRARY
        TAB_LOCAL -> if (isConfiguredLocalRoot) PullRefreshSlot.LOCAL_LIBRARY else null
        else -> null
    }
}

/**
 * Pure latch state for manual pull-to-refresh on async cache-backed screens (Online Playlists,
 * Spotify Library, Local Scan) where the underlying `syncing`/`loading` StateFlow may turn `true`
 * a frame after `onRefresh` fires or return immediately when offline/no-op.
 */
@Immutable
internal data class DetailPullLatchState(
    val active: Boolean = false,
    val observedSync: Boolean = false,
    val triggeredAtMs: Long = 0L,
)

internal object DetailPullRefreshLatch {
    const val MIN_PULSE_MS: Long = 600L
    const val MAX_TIMEOUT_MS: Long = 15_000L

    fun trigger(nowMs: Long): DetailPullLatchState = DetailPullLatchState(
        active = true,
        observedSync = false,
        triggeredAtMs = nowMs,
    )

    fun onSyncState(
        state: DetailPullLatchState,
        syncing: Boolean,
        nowMs: Long,
        minPulseMs: Long = MIN_PULSE_MS,
        maxTimeoutMs: Long = MAX_TIMEOUT_MS,
    ): DetailPullLatchState {
        if (!state.active) return state
        val elapsed = (nowMs - state.triggeredAtMs).coerceAtLeast(0L)
        if (elapsed >= maxTimeoutMs) return DetailPullLatchState()
        if (syncing) return state.copy(observedSync = true)
        if (state.observedSync) return DetailPullLatchState()
        return if (elapsed >= minPulseMs) DetailPullLatchState() else state
    }

    fun remainingGraceMs(
        state: DetailPullLatchState,
        nowMs: Long,
        minPulseMs: Long = MIN_PULSE_MS,
    ): Long {
        if (!state.active || state.observedSync) return 0L
        return (minPulseMs - (nowMs - state.triggeredAtMs).coerceAtLeast(0L)).coerceAtLeast(0L)
    }
}

/**
 * Pure visual alpha/translation fraction for [FrostedTopBar]'s `RefreshPuck` so manual or
 * menu-triggered refreshes stay visible even on frame 1 when `distanceFraction` is still `0f`.
 */
internal fun resolveRefreshPuckFraction(
    distanceFraction: Float,
    refreshing: Boolean,
): Float {
    val clamped = distanceFraction.coerceIn(0f, 2f)
    return if (refreshing && clamped < 1f) 1f else clamped
}

/** Hoisted pull-to-refresh states shared between page hosts and [FrostedTopBar]. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
internal class AppPullRefreshStates(
    val home: PullToRefreshState,
    val explore: PullToRefreshState,
    val moodGenre: PullToRefreshState,
    val library: PullToRefreshState,
    val mixes: PullToRefreshState,
    val history: PullToRefreshState,
    val spotify: PullToRefreshState,
    val detail: PullToRefreshState,
    val local: PullToRefreshState,
    val detailPlaylistRefreshing: Boolean,
    val detailOnlineRefreshing: Boolean,
    val spotifyRefreshing: Boolean,
    val localRefreshing: Boolean,
    val onTriggerPlaylistPull: () -> Unit,
    val onTriggerSpotifyPull: () -> Unit,
    val onTriggerLocalPull: () -> Unit,
)
