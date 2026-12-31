package com.music.bitchord.ui.screens

import com.music.bitchord.ui.components.uniqueKeys

import com.music.bitchord.R

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import com.music.bitchord.ui.components.PullToRefresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.playingRowMatcher
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.SongRow
import com.music.bitchord.ui.components.songListSkeleton
import com.music.bitchord.ui.components.chrome.topBarContentPadding
import com.music.bitchord.ui.components.glass.rechordGlassBanner
import com.music.bitchord.ui.screens.local.LocalFastScrollBar
import com.music.bitchord.ui.screens.local.label

/**
 * What the account has been listening to, most recent first.
 *
 * A plain list rather than a page with a header: no single cover stands for a
 * history, and borrowing one — the newest track's, say — would claim the page
 * belonged to it.
 *
 * Tapping a row plays it with the rest of the history behind it, so the list
 * doubles as a queue that has already been approved once. That is the useful
 * reading of a history: not a receipt, but everything worth playing again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    state: UiState<List<Song>>,
    listState: LazyListState,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
    onRetry: () -> Unit,
    contentPadding: PaddingValues,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    floatingBarsHeightPx: () -> Int = { 0 },
    trackSelectionHost: com.music.bitchord.ui.screens.detail.DetailTrackSelectionHost? = null,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    pullState: PullToRefreshState? = null,
    modifier: Modifier = Modifier,
) {
    val rows = (state as? UiState.Success)?.data.orEmpty()
    val keys = remember(rows) { uniqueKeys(rows) { it.videoId } }
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val trackSelection = remember { com.music.bitchord.ui.screens.detail.DetailTrackSelectionState() }
    val selectionVisible = trackSelectionHost != null && trackSelection.active
    androidx.activity.compose.BackHandler(enabled = selectionVisible) { trackSelection.clear() }
    var scrollPreview by remember { mutableStateOf<String?>(null) }
    val canScroll by remember(listState, rows.size) {
        derivedStateOf { rows.size >= 12 || listState.canScrollForward || listState.canScrollBackward }
    }
    val showBar by remember(listState) {
        derivedStateOf {
            scrollPreview != null || listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }
    val topInset = topBarContentPadding()
    val scrollOffsetPx = with(LocalDensity.current) { topInset.roundToPx() }
    val layoutDirection = LocalLayoutDirection.current
    val safeEndInset = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
        .asPaddingValues()
        .calculateEndPadding(layoutDirection)
    val gutter = if (rows.size >= 12) 32.dp else 0.dp
    com.music.bitchord.ui.components.ProvideShimmerClock(active = state is UiState.Loading) {
        val body: @Composable () -> Unit = {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val endMargin = safeEndInset + if (maxWidth > maxHeight) 8.dp else 6.dp
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = gutter),
                contentPadding = PaddingValues(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    top = contentPadding.calculateTopPadding() + if (selectionVisible) 60.dp else 0.dp,
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
            ) {
                when (state) {
                    is UiState.Loading -> songListSkeleton(count = 10, keyPrefix = "skeleton:history")

                    is UiState.Error -> item(key = "history:message") {
                        MessageState(
                            message = state.message,
                            actionLabel = stringResource(R.string.try_again),
                            onAction = onRetry,
                        )
                    }

                    is UiState.Success -> {
                        val songs = state.data
                        val isCurrentRow = playingRowMatcher(songs, currentSong)
                        itemsIndexed(songs, keys) { index, song ->
                            val isSelected = selectionVisible && song.videoId in trackSelection.selectedIds
                            SongRow(
                                song = song,
                                onClick = {
                                    if (selectionVisible) trackSelection.toggle(song)
                                    else onSongClick(songs, index)
                                },
                                onLongPress = if (trackSelectionHost != null) {
                                    {
                                        if (trackSelection.active) trackSelection.toggle(song)
                                        else trackSelection.start(song)
                                    }
                                } else {
                                    { onSongLongPress(song) }
                                },
                                onMore = if (trackSelectionHost != null) ({ onSongLongPress(song) }) else null,
                                onSwipeToQueue = if (selectionVisible) null else ({ onSongSwipe(song) }),
                                isCurrent = isCurrentRow(song),
                                isPlaying = isCurrentRow(song) && isPlaying,
                                searchPlayingStyle = true,
                                selected = isSelected,
                            )
                            if (index < songs.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = ROW_DIVIDER_INSET),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                )
                            }
                        }
                    }
                }
            }
            if (canScroll && rows.isNotEmpty()) {
                LocalFastScrollBar(
                    itemCount = rows.size,
                    columns = 1,
                    list = listState,
                    firstRowIndex = 0,
                    topInset = topInset + if (selectionVisible) 60.dp else 0.dp,
                    bottomInset = contentPadding.calculateBottomPadding(),
                    scrollOffsetPx = scrollOffsetPx,
                    visible = showBar,
                    reduceAnimation = reduceAnimation,
                    floatingBarsHeightPx = floatingBarsHeightPx,
                    previewLabelForIndex = { idx -> "${((idx + 1) * 100 / rows.size.coerceAtLeast(1))}%" },
                    onPreview = { scrollPreview = it },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = endMargin)
                        .width(24.dp),
                )
            }
            if (selectionVisible && trackSelectionHost != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(
                            top = topInset,
                            start = com.music.bitchord.ui.components.PAGE_GUTTER,
                            end = com.music.bitchord.ui.components.PAGE_GUTTER,
                            bottom = 6.dp,
                        ),
                ) {
                    com.music.bitchord.ui.screens.detail.DetailTrackSelectionBar(
                        state = trackSelection,
                        host = trackSelectionHost,
                        songs = rows,
                    )
                }
            }
            scrollPreview?.let { label ->
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = safeEndInset + 44.dp)
                        .rechordGlassBanner(RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        }
        if (onRefresh != null && pullState != null) {
            PullToRefresh(
                refreshing = refreshing,
                onRefresh = onRefresh,
                state = pullState,
                modifier = Modifier.fillMaxSize(),
                content = body,
            )
        } else {
            body()
        }
    }
}

/** Repeated plays keep distinct slots without tying every row to its index. */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexed(
    songs: List<Song>,
    keys: List<String>,
    row: @Composable (Int, Song) -> Unit,
) {
    items(count = songs.size, key = { keys[it] }, contentType = { "track" }) { index ->
        row(index, songs[index])
    }
}
