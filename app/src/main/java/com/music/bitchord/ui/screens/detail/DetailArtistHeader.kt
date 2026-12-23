package com.music.bitchord.ui.screens.detail

import com.music.bitchord.ui.components.uniqueKeys

import com.music.bitchord.ui.components.trackArtSize
import android.os.Build
import com.music.bitchord.R

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import com.music.bitchord.ui.components.chrome.horizontalSafeInsets
import com.music.bitchord.ui.components.chrome.liquidGlassRim
import com.music.bitchord.ui.components.chrome.continuous
import com.music.bitchord.ui.components.FadingText
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.components.menuAnchor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import com.music.bitchord.data.model.LibraryState
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import com.music.bitchord.ui.components.PullToRefresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.ui.graphics.takeIfKnownArtwork
import coil3.request.transformations
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.Surface
import com.music.bitchord.data.local.LocalAlphabet
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.local.LocalGroups
import com.music.bitchord.data.playlists.OfflinePlaylists
import com.music.bitchord.data.local.matchesSearch
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.local.recentlyAddedTracks
import com.music.bitchord.data.local.sortedForDetailPage
import com.music.bitchord.data.local.sortedForLibrary
import com.music.bitchord.data.local.sortedLocalGroups
import com.music.bitchord.data.local.useTrackTags
import com.music.bitchord.ui.components.CoverPlaceholder
import com.music.bitchord.ui.components.rememberRemoteArtworkUrl
import com.music.bitchord.ui.components.rememberRemoteGroupArtworkUrl
import com.music.bitchord.data.canvas.AppleArtistArt
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.canvas.AppleArtistArtRepository
import com.music.bitchord.data.canvas.appleCatalogue
import com.music.bitchord.data.canvas.ArtistSignature
import com.music.bitchord.data.canvas.ArtistSignatureRepository
import com.music.bitchord.data.canvas.SignatureInkTransformation
import com.music.bitchord.data.canvas.keyColors
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.HEADER_ART_PX
import com.music.bitchord.data.model.PLAYER_ART_MEMORY_CACHE_KEY_EXTRA
import com.music.bitchord.data.model.PLAYER_ART_PX
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SubscriptionState
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.model.playingRowMatcher
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.DownloadedBadge
import com.music.bitchord.ui.components.ExplicitSongTitle
import com.music.bitchord.ui.components.LIBRARY_GRID_SPACING
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.NUMBERED_ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.RowMoreButton
import com.music.bitchord.ui.components.ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.SHELF_CARD_WIDTH
import com.music.bitchord.ui.components.SongRow
import com.music.bitchord.ui.components.SearchPlayingBars
import com.music.bitchord.ui.components.libraryGrid
import com.music.bitchord.ui.components.chrome.LocalAppBackdrop
import com.music.bitchord.ui.components.chrome.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.backdrop.backdrops.layerBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.music.bitchord.ui.components.chrome.glassIndicatorColor
import com.music.bitchord.ui.components.chrome.isGlassSupported
import com.music.bitchord.ui.components.chrome.lightweightLiquidGlass
import com.music.bitchord.ui.components.chrome.liquidGlass
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.components.detailSkeleton
import com.music.bitchord.ui.components.chrome.topBarContentPadding
import com.music.bitchord.ui.components.trackColumnWidth
import com.music.bitchord.ui.effects.effectShadow
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.graphics.FADE_CURVE_STOPS
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.ui.player.CanvasArtworkPlayer
import com.music.bitchord.ui.theme.ArtworkPalette
import com.music.bitchord.ui.theme.rememberArtworkPalette
import kotlin.math.roundToInt
import java.util.Locale

/** Apple's title logo wins; the signature is used only after Apple has answered with none. */
internal fun artistHeaderArtUrl(
    appleArt: AppleArtistArt?,
    signature: ArtistSignature?,
    appleChecked: Boolean,
): String? = appleArt?.logoUrl ?: signature?.imageUrl?.takeIf { appleChecked }

/**
 * An artist: their name across the foot of the photo [PageBackground] is
 * drawing behind this.
 *
 * The photograph itself is not here — it is pinned behind the list while this
 * scrolls over it. What this item holds in its place is a spacer of exactly
 * the picture's height, which is what keeps the two in step: the list
 * reserves the room, the background fills it.
 */
@Composable
internal fun ArtistHeader(
    page: DetailPage,
    palette: ArtworkPalette,
    artHeight: Dp,
    appleArt: AppleArtistArt?,
    signature: ArtistSignature?,
    appleChecked: Boolean,
    fullBleed: Boolean = true,
    sleeveSize: Dp = 220.dp,
    heroUrl: String? = null,
    canvas: CanvasArtwork? = null,
) {
    val logoUrl = appleArt?.logoUrl
    val imageUrl = artistHeaderArtUrl(appleArt, signature, appleChecked)
    val isSignature = logoUrl == null && signature != null
    val tint = when {
        isSignature && !fullBleed -> ColorFilter.tint(palette.onBackground)
        isSignature && signature?.format == "svg" -> ColorFilter.tint(Color.White)
        else -> null
    }
    var logoShown by remember(imageUrl) { mutableStateOf(false) }

    val titlePlate: @Composable (Modifier) -> Unit = { plateModifier ->
        Box(plateModifier, contentAlignment = Alignment.BottomCenter) {
            if (imageUrl != null) {
                val context = LocalPlatformContext.current
                var attempt by remember(imageUrl) { mutableIntStateOf(0) }
                var failed by remember(imageUrl) { mutableStateOf(false) }
                val isSignatureSvg = logoUrl == null && signature?.format == "svg"
                val isSignatureScan = logoUrl == null && signature != null && !isSignatureSvg
                val aspect = (if (logoUrl != null) appleArt?.logoAspect else signature?.aspect)
                    ?.coerceIn(0.4f, 6f) ?: 1f
                val request = remember(imageUrl, attempt) {
                    ImageRequest.Builder(context).data(imageUrl).apply {
                        if (isSignatureSvg) {
                            size(SVG_DECODE_WIDTH, (SVG_DECODE_WIDTH / aspect).roundToInt())
                        } else if (isSignatureScan) {
                            size(1024, 512)
                        } else {
                            size(coil3.size.Size.ORIGINAL)
                        }
                        if (isSignatureScan) transformations(SignatureInkTransformation)
                    }.build()
                }
                LaunchedEffect(failed) {
                    if (failed && attempt < LOGO_RETRIES) {
                        delay(LOGO_RETRY_DELAY_MS)
                        failed = false
                        attempt++
                    }
                }
                val isSignature = logoUrl == null && signature != null
                val sizeFactor = if (isSignature) SIGNATURE_SCALE else 1f
                val maxLogoHeight = (if (fullBleed) artHeight else sleeveSize) * ARTIST_LOGO_MAX_HEIGHT * sizeFactor
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(
                        model = request,
                        contentDescription = page.title,
                        contentScale = ContentScale.Fit,
                        colorFilter = tint,
                        onState = { state ->
                            when (state) {
                                is AsyncImagePainter.State.Success -> logoShown = true
                                is AsyncImagePainter.State.Error -> {
                                    val cause = (state as? AsyncImagePainter.State.Error)
                                        ?.result?.throwable?.let { "${it.javaClass.simpleName}: ${it.message}" }
                                    Log.d("ArtistHeader", "image load failed: $imageUrl attempt $attempt cause=$cause")
                                    failed = true
                                }
                                else -> Unit
                            }
                        },
                        modifier = Modifier
                            .padding(top = if (fullBleed) 14.dp else 4.dp, bottom = if (isSignature) 6.dp else 14.dp)
                            .layout { measurable, constraints ->
                                val widest = constraints.maxWidth * ARTIST_LOGO_WIDTH * sizeFactor
                                val height = minOf(widest / aspect, maxLogoHeight.toPx()).roundToInt()
                                val width = (height * aspect).roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(width, height))
                                layout(width, height) { placeable.place(0, 0) }
                            },
                    )
                    if (isSignature && logoShown) {
                        SignedByCaption(
                            name = page.title,
                            palette = palette,
                            modifier = Modifier.padding(horizontal = HEADER_GUTTER).padding(bottom = 14.dp),
                        )
                    }
                }
            }
            if (!logoShown) Text(
                text = page.title,
                style = if (fullBleed) MaterialTheme.typography.displayLarge else MaterialTheme.typography.headlineMedium,
                color = palette.onBackground,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    start = HEADER_GUTTER,
                    end = HEADER_GUTTER,
                    top = if (fullBleed) 14.dp else 0.dp,
                    bottom = 7.dp,
                ),
            )
        }
    }

    if (!fullBleed) {
        val sleeveMaxPx = with(LocalDensity.current) {
            sleeveSize.roundToPx().coerceIn(HEADER_ART_PX, 1600)
        }
        val framedArt = rememberHighResArtRequest(heroUrl ?: page.thumbnailUrl, maxPx = sleeveMaxPx)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topBarContentPadding(), bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(sleeveSize)
                    .effectShadow(SLEEVE_SHADOW, SLEEVE_SHAPE)
                    .background(palette.elevated)
                    .thumbnailBorder(SLEEVE_SHAPE),
            ) {
                CoverPlaceholder(
                    icon = page.placeholderIcon(),
                    base = palette.elevated,
                    tint = palette.onBackgroundVariant,
                    modifier = Modifier.fillMaxSize(),
                )
                if (framedArt != null) {
                    AsyncImage(
                        model = framedArt,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                canvas?.let { clip ->
                    CanvasArtworkPlayer(
                        canvas = clip,
                        isPlaying = true,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            titlePlate(Modifier.fillMaxWidth())
        }
        return
    }

    Box(Modifier.fillMaxWidth()) {
        Spacer(Modifier.fillMaxWidth().height(artHeight + HEADER_DROP - ARTIST_HEADER_LIFT))
        titlePlate(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
    }
}

