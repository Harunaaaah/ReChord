package com.music.bitchord.ui.screens.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.components.chrome.LocalStartRailClearance
import com.music.bitchord.ui.components.chrome.horizontalSafeInsets
import com.music.bitchord.ui.components.glass.ReChordTwoPaneLayout
import com.music.bitchord.ui.components.glass.resolveReChordWindowClass

@Immutable
internal data class DetailAdaptiveMetrics(
    val safeWidth: Dp,
    val artHeight: Dp,
    val sleeveSize: Dp,
    val isCompactLandscape: Boolean,
    val useTwoPane: Boolean,
    val fullBleedMaxHeight: Dp,
)

@Composable
internal fun rememberDetailAdaptiveMetrics(
    maxWidth: Dp,
    maxHeight: Dp,
    isArtistLayout: Boolean,
    isLocalHub: Boolean,
    grouped: Boolean,
    isLocalRootLibrary: Boolean,
    tabCount: Int,
): DetailAdaptiveMetrics {
    val layoutDir = LocalLayoutDirection.current
    val safeHorizontal = horizontalSafeInsets.asPaddingValues()
    val startRailClearance = LocalStartRailClearance.current
    val safeWidth = (
        maxWidth -
            safeHorizontal.calculateStartPadding(layoutDir) -
            safeHorizontal.calculateEndPadding(layoutDir) -
            startRailClearance
        ).coerceAtLeast(240.dp)
    val windowClass = resolveReChordWindowClass(safeWidth.value, maxHeight.value)
    val isCompact = windowClass.isCompactHeight
    return DetailAdaptiveMetrics(
        safeWidth = safeWidth,
        artHeight = (maxWidth / ARTIST_PHOTO_RATIO).coerceAtMost(maxHeight * 0.6f),
        sleeveSize = (maxWidth * SLEEVE_FRACTION).coerceAtMost(maxHeight * SLEEVE_MAX_HEIGHT),
        isCompactLandscape = isCompact,
        useTwoPane = windowClass.isTwoPane && !isArtistLayout && !isLocalHub && !grouped && !isLocalRootLibrary && tabCount <= 1,
        fullBleedMaxHeight = maxHeight * if (isCompact) FULL_BLEED_COMPACT_MAX_HEIGHT else FULL_BLEED_MAX_HEIGHT,
    )
}

/**
 * Adaptive 2-pane layout host for Album and Playlist detail screens.
 *
 * Extracted into a sibling file so `DetailScreen.kt` stays strictly within its 1,700-line
 * zero-growth budget. In portrait or compact Flip cover windows, renders the standard single
 * [LazyColumn] with [DetailHeaderSlot] as item 0. In landscape phones, unfolded Z Fold inner
 * screens, and tablets (`isTwoPane`), pins the album/playlist sleeve + Play/Shuffle header in a
 * scrollable left column beside a full-height independently scrolling tracklist.
 */
@Composable
internal fun DetailAdaptiveListHost(
    useTwoPane: Boolean,
    searching: Boolean,
    paneHeight: Dp,
    headerBundle: DetailHeaderBundle,
    listState: LazyListState,
    backdropModifier: Modifier,
    bottomPadding: Dp,
    topBarClearance: Dp,
    listBody: LazyListScope.() -> Unit,
) {
    val startRailClearance = LocalStartRailClearance.current
    val singlePaneModifier = Modifier
        .fillMaxSize()
        .then(backdropModifier)
        .windowInsetsPadding(horizontalSafeInsets)
        .padding(start = startRailClearance)
    // Track top-of-list state across single-pane <-> two-pane transitions so Compose's key-based
    // scroll tracking neither hides the header when folding at top nor carries header scroll offset
    // onto row 0 when unfolding. Skip while searching so active search results never jump away.
    var lastTwoPane by remember { mutableStateOf<Boolean?>(null) }
    var wasOnHeader by remember { mutableStateOf(true) }
    var wasAtTracklistTop by remember { mutableStateOf(true) }

    LaunchedEffect(useTwoPane, listState) {
        if (!searching) {
            if (lastTwoPane == true && !useTwoPane && wasAtTracklistTop) {
                listState.scrollToItem(0, 0)
            } else if (lastTwoPane == false && useTwoPane && wasOnHeader) {
                listState.scrollToItem(0, 0)
            }
        }
        lastTwoPane = useTwoPane
        if (useTwoPane) {
            snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
                .collect { wasAtTracklistTop = it }
        } else {
            snapshotFlow { listState.firstVisibleItemIndex == 0 }
                .collect { wasOnHeader = it }
        }
    }

    if (!useTwoPane) {
        LazyColumn(
            state = listState,
            modifier = singlePaneModifier,
            contentPadding = PaddingValues(bottom = bottomPadding),
        ) {
            item(key = "header") {
                DetailHeaderSlot(headerBundle)
            }
            listBody()
        }
        return
    }

    ReChordTwoPaneLayout(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(horizontalSafeInsets)
            .padding(start = startRailClearance),
        startFraction = 0.38f,
        minStartDp = 240.dp,
        maxStartDp = 360.dp,
        forceTwoPane = true,
        singlePane = {
            LazyColumn(
                state = listState,
                modifier = singlePaneModifier,
                contentPadding = PaddingValues(bottom = bottomPadding),
            ) {
                item(key = "header") {
                    DetailHeaderSlot(headerBundle)
                }
                listBody()
            }
        },
        startPane = { spec ->
            // Scale artwork against both pane width and viewport height so on compact landscape
            // phones (e.g. 844x390) the cover, title, and stacked Play/Shuffle buttons sit above
            // the fold without needing to scroll the header column.
            val heightFraction = if (spec.windowClass.isCompactHeight) 0.28f else 0.38f
            val minSleeve = if (spec.windowClass.isCompactHeight) 92f else 104f
            val paneSleeve = minOf(
                spec.startWidthDp * 0.62f,
                paneHeight.value * heightFraction,
            ).coerceIn(minSleeve, 224f).dp
            val compactHeader = spec.windowClass.isCompactHeight
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = bottomPadding),
            ) {
                DetailHeaderSlot(
                    headerBundle.withTwoPaneHeader(
                        sleeveSize = paneSleeve,
                        compactLandscape = compactHeader,
                    ),
                )
            }
        },
        endPane = {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().then(backdropModifier),
                contentPadding = PaddingValues(top = topBarClearance, bottom = bottomPadding),
                content = listBody,
            )
        },
    )
}

private fun DetailHeaderBundle.withTwoPaneHeader(
    sleeveSize: Dp,
    compactLandscape: Boolean,
): DetailHeaderBundle = DetailHeaderBundle(
    isArtistLayout = isArtistLayout,
    page = page,
    palette = palette,
    artHeight = artHeight,
    appleArt = appleArt,
    signature = signature,
    appleChecked = appleChecked,
    sleeveSize = sleeveSize,
    fullBleed = false,
    fullBleedMaxHeight = fullBleedMaxHeight,
    showSleeve = showSleeve,
    allowFallbackBestCover = allowFallbackBestCover,
    heroUrl = heroUrl,
    compactLandscape = compactLandscape,
    inTwoPane = true,
    isSyncing = isSyncing,
    manualRefreshing = manualRefreshing,
    collageCovers = collageCovers,
    fallbackRemoteCover = fallbackRemoteCover,
    canvas = canvas,
    songs = songs,
    onPlay = onPlay,
    onShuffle = onShuffle,
    showActions = showActions,
    onArtistClick = onArtistClick,
    onToggleLibrary = onToggleLibrary,
    onDownloadAll = onDownloadAll,
)
