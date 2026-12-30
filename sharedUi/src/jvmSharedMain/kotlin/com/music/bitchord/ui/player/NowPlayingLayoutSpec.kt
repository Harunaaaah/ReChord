package com.music.bitchord.ui.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.Constraints
import com.music.bitchord.ui.graphics.FADE_CURVE_STOPS
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.sharedui.resources.*

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import com.music.bitchord.ui.components.glass.resolveLandscapePlayerAvailable
import com.music.bitchord.ui.player.layouts.NowPlayingLayoutHost
import com.music.bitchord.ui.player.layouts.common.LayoutAutoMixHost
import com.music.bitchord.ui.player.layouts.common.LayoutPlayerArgs
import com.music.bitchord.ui.player.layouts.common.openLayoutOnHold
import com.music.bitchord.ui.player.layouts.common.swipeIdentity
import com.music.bitchord.ui.player.layouts.layoutAccent
import com.music.bitchord.ui.player.layouts.layoutAccentMs
import com.music.bitchord.ui.player.layouts.layoutBlendsSongs
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.delay
import kotlin.math.abs
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import com.music.bitchord.ui.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import com.music.bitchord.ui.icons.rounded.IosShare
import com.music.bitchord.ui.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.music.bitchord.ui.components.ExplicitBadge
import com.music.bitchord.ui.components.VideoThumbnails
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.theme.HideStatusBar
import com.music.bitchord.ui.theme.StatusBarIcons
import com.music.bitchord.ui.theme.stableStatusBarInsets
import com.music.bitchord.ui.theme.rememberArtworkTopBandLuminance
import com.music.bitchord.ui.theme.topBandScrimAlpha
import com.music.bitchord.ui.LyricsProviderState
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.BitChordIcons
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.settings.LastPlayerScreen
import com.music.bitchord.data.settings.LyricsStyle
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.PlayerTheme
import com.music.bitchord.data.settings.SeekbarStyle
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.playerArtPx
import com.music.bitchord.data.model.PLAYER_ART_PX
import com.music.bitchord.data.model.QueueEntryIdentity
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.BACK_RESTARTS_AFTER_MS
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import com.music.bitchord.ui.components.optimizedHazeEffect
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Collapsed-header geometry, shared by the layout and its animation. */
/**
 * Comfortably over the sleeve's drawn size on a phone, without wasting bytes.
 *
 * A rung on the app-wide ladder rather than a number of the player's own, so a
 * large home-screen widget asks for the same copy — see [PLAYER_ART_PX].
 */
internal const val ART_PX = PLAYER_ART_PX

/**
 * How many further goes a cover that failed to load gets.
 *
 * Small on purpose. This is here for the connection that drops for a moment or
 * the request that loses a race with the app coming back to the foreground, not
 * for a track whose artwork has genuinely gone: past a few tries the answer is
 * not going to change, and the placeholder tile is the honest thing to draw.
 */
internal const val ART_RETRIES = 3

/** How long to leave it before trying a failed cover again. */
internal const val ART_RETRY_DELAY_MS = 1_500L

/**
 * How long a canvas lookup waits for the track's album name before giving up
 * on it. Long enough to cover the album lookup on a normal connection, short
 * enough not to be noticed on a track that has no album to find.
 */
internal const val ALBUM_SETTLE_MS = 700L

/** Long enough for the post-upgrade rollback cue to be noticed without lingering. */
internal const val REVERT_CUE_MS = 2_600L

/**
 * How close the player's reported position has to get to a released scrub
 * handle before the handle stops being drawn where it was dropped. Wide enough
 * to swallow a coarse progress tick, tight enough that the handle doesn't hand
 * over while it is still visibly wrong.
 */
internal const val SEEK_SETTLE_TOLERANCE_MS = 1_500L

/**
 * How long that handle is held at the drop point regardless. A backstop, not a
 * schedule: a seek normally settles in a tick or two, and this only decides how
 * long a seek that never settles can freeze the bar for. Generous enough that a
 * slow buffer still hands over smoothly rather than snapping back.
 */
internal const val SEEK_SETTLE_TIMEOUT_MS = 4_000L

internal val THUMB_SIZE = 54.dp
internal val HEADER_HEIGHT = 60.dp

/** How much lower the sleeve's foot (stats, Best Part) sits over full-screen art than on the card. */
internal val BANNER_FOOT_DROP = 26.dp
/**
 * How long the sleeve takes to travel the whole way between the full player and
 * the queue's header.
 *
 * Spent in proportion rather than in full: a drag released four fifths of the
 * way up has a fifth of the journey left and gets a fifth of the time for it.
 * Only the toggle, which travels end to end, ever spends all of it.
 */
internal const val QUEUE_TRAVEL_MS = 280
/**
 * How far up the sleeve has to have been dragged for a release to carry on
 * opening the queue rather than falling back, as a share of the sleeve's travel.
 *
 * Well under half, because the gesture is only ever *started* deliberately —
 * there is nothing else an upward drag on the artwork could have meant — so the
 * doubt a halfway line exists to settle isn't there.
 */
internal const val QUEUE_CARRY_FRACTION = 0.3f
/**
 * How fast a release has to be moving, in pixels a second, to decide the queue
 * on its own and overrule [QUEUE_CARRY_FRACTION].
 *
 * A flick is a whole gesture in its own right: it says "open" without ever
 * asking the finger to travel, and the distance it covered is beside the point.
 */
internal const val QUEUE_FLICK_VELOCITY = 450f
/**
 * The handle strip above the artwork, which always hands drags to the sheet.
 *
 * It isn't the only place that does — the artwork and the credits under it pass
 * theirs on as well, which is what makes the whole top of the player closable
 * rather than just its topmost 32dp. See the dismiss band in `NowPlayingScreen`.
 */
internal val DISMISS_STRIP_HEIGHT = 32.dp

internal fun playerHandleTop(panelFraction: Float) =
    lerp(6.dp, (DISMISS_STRIP_HEIGHT - 5.dp) / 2, panelFraction)
/** The breathing room above the sleeve, needed twice: once to apply, once to measure past. */
internal val ART_BOX_TOP_PAD = 8.dp
/**
 * How far below the sleeve's top edge the video/audio pill floats.
 *
 * Far enough to clear the artwork's rounded corners, so the pill reads as
 * something laid on the cover rather than something clipped by it.
 */
internal val VERSION_PILL_ART_INSET = 12.dp
/**
 * How far above [bannerBottom] (`titleTop - artTitleGap / 2`) the full-bleed
 * cover dissolve begins (~30 dp above the title text), softening bright pastel
 * covers before reaching the title/artist text while keeping upper artwork crisp.
 */
internal val HERO_FADE_LEAD_IN = 24.dp

/** Fallback share of the full-bleed cover banner's height (and non-credits presentations). */
internal const val HERO_FADE_FRACTION = 0.38f

/** [HERO_FADE_FRACTION] on a short portrait window, where the banner is smaller. */
internal const val COMPACT_HERO_FADE_FRACTION = 0.32f

/**
 * Computes the dissolve fraction for a full-bleed banner of height [bannerEnd]
 * (ending right before the lyrics line) so the smootherstep fade starts
 * [fadeLeadIn] above `bannerBottom` and reaches 0% opacity cleanly at [bannerEnd].
 * Returns [fallback] when the banner does not extend through the credits block
 * (e.g. unmeasured, video presentation, or Spotify Canvas).
 */
internal fun computeHeroFadeFraction(
    bannerEnd: Dp,
    creditsBlockHeight: Dp,
    includeCredits: Boolean = true,
    fallback: Float = HERO_FADE_FRACTION,
    fadeLeadIn: Dp = HERO_FADE_LEAD_IN,
): Float {
    if (!includeCredits || bannerEnd <= 0.dp) return fallback
    return ((creditsBlockHeight + fadeLeadIn) / bannerEnd).coerceIn(0.14f, 0.45f)
}

/** How far the sleeve shrinks back while paused: the Apple Music touch. */
internal const val PAUSED_ART_SCALE = 0.86f

/**
 * How much the stats line is held at its paused position: only on a short
 * portrait window, where the title is close under it, and only with the
 * full-bleed banner behind the card ([bannerShown]) and no Spotify Canvas. A
 * phone with room to spare is left exactly as it is.
 */
internal fun sleeveFootShare(bannerShown: Float, spotifyCanvas: Boolean, shortPortrait: Boolean): Float =
    if (spotifyCanvas || !shortPortrait) 0f else bannerShown

private const val MIN_VALID_SCALE = 0.01f

/**
 * Guards a `graphicsLayer` scale or translation against `NaN` / `Infinity`.
 * Android 9 (SDK 28) delegates layer properties to `View.setScaleX()` /
 * `View.setTranslationX()`, which throw `IllegalArgumentException` on non-finite floats.
 */
internal fun Float.finiteScale(fallback: Float = 1f): Float = if (isFinite()) this else fallback

/**
 * What a line that sits on the sleeve's foot has to add, in pixels, so that it
 * stays where it is drawn while paused instead of riding the sleeve's shrink.
 *
 * The line is a child of the card, which the paused shrink scales about its
 * centre, so its own offset is scaled with it: this is the offset that lands it
 * on the same screen position at every [cardScale] as when paused
 * ([PAUSED_ART_SCALE]), the farther from the title. [restingFromCentre] is where
 * it is laid out, from the card's centre, before any scaling. Zero when
 * [share] is zero, so a card without a banner behind it is unchanged.
 */
internal fun sleeveFootHold(restingFromCentre: Float, cardScale: Float, share: Float): Float =
    if (!share.isFinite() || share <= 0f || !cardScale.isFinite() || cardScale < MIN_VALID_SCALE || !restingFromCentre.isFinite()) 0f
    else (share * restingFromCentre * (PAUSED_ART_SCALE / cardScale - 1f)).finiteScale(0f)

/**
 * The size that undoes the sleeve's own scaling on that line, so it reads the
 * same whether the sleeve is full size or shrunk.
 */
internal fun sleeveFootCounterScale(cardScale: Float, share: Float): Float =
    if (!share.isFinite() || share <= 0f || !cardScale.isFinite() || cardScale < MIN_VALID_SCALE) 1f
    else (1f + (1f / cardScale - 1f) * share).finiteScale()

/**
 * How tall the full-bleed banner is aimed to be on a short portrait window, as a
 * share of the player's width. A 16:9 screen leaves the square sleeve less room
 * than the width, so the banner stopped at about three quarters of it and cut
 * the cover; running it on behind the credits shows the cover as a phone does.
 */
internal const val SHORT_BANNER_ASPECT = 0.90f

internal data class PortraitExpandedLayout(
    val wantArt: Dp,
    val fullArt: Dp,
    val slack: Dp,
    val artTop: Dp,
    val titleTop: Dp,
    val artAreaTop: Dp = artTop,
    val artAreaHeight: Dp = fullArt,
)

/**
 * Fits artwork with native aspect ratio [aspect] (`width / height`) strictly
 * inside `[maxWidth] × [maxHeight]` with zero overflow or overlap.
 */
internal fun fitNativeAspectBox(
    maxWidth: Float,
    maxHeight: Float,
    aspect: Float,
): Size {
    if (!maxWidth.isFinite() || !maxHeight.isFinite() || maxWidth <= 0f || maxHeight <= 0f) {
        return Size.Zero
    }
    val ratio = if (aspect.isFinite() && aspect > 0f) aspect.coerceIn(0.45f, 2.5f) else 1f
    val fitW = minOf(maxWidth, maxHeight * ratio)
    val fitH = (fitW / ratio).coerceAtMost(maxHeight)
    return Size(fitW, fitH)
}

/**
 * Computes expanded Portrait Default vertical geometry.
 *
 * Anchors the expanded credits block (`Title + Artist + Playing from …`) directly
 * to the foot of the artwork box (`maxHeight - expandedHeaderHeight`) so there is
 * never a floating dead gap above the lyrics strip, and lets framed (non-hero)
 * square artwork lift upward by [topLift] to just below the camera cutout while
 * staying vertically centered in the space above `artTitleGap`.
 */
internal fun computePortraitExpandedLayout(
    maxHeight: Dp,
    roomy: Dp,
    maxArtWidth: Dp,
    artTitleGap: Dp,
    expandedHeaderHeight: Dp,
    topLift: Dp,
): PortraitExpandedLayout {
    val availRoomy = (roomy + topLift - artTitleGap - expandedHeaderHeight).coerceAtLeast(0.dp)
    val availNow = (maxHeight + topLift - artTitleGap - expandedHeaderHeight).coerceAtLeast(0.dp)
    val wantArt = minOf(maxArtWidth, availRoomy).coerceAtLeast(0.dp)
    val fullArt = minOf(wantArt, availNow).coerceAtLeast(0.dp)
    val slack = (availRoomy - wantArt).coerceAtLeast(0.dp)
    val titleTop = (maxHeight - expandedHeaderHeight).coerceAtLeast(0.dp)
    val artAreaTop = -topLift
    val artAreaBottom = (titleTop - artTitleGap).coerceAtLeast(artAreaTop)
    val artAreaHeight = (artAreaBottom - artAreaTop).coerceAtLeast(0.dp)
    val artTop = artAreaTop + ((artAreaHeight - fullArt).coerceAtLeast(0.dp) / 2)
    return PortraitExpandedLayout(
        wantArt = wantArt,
        fullArt = fullArt,
        slack = slack,
        artTop = artTop,
        titleTop = titleTop,
        artAreaTop = artAreaTop,
        artAreaHeight = artAreaHeight,
    )
}

/**
 * Where the full-bleed banner ends. Today that is the bottom of the sleeve
 * ([bannerBottom]); on a short portrait window it runs on past it, towards
 * [SHORT_BANNER_ASPECT] of [playerWidth], and never further than the credits row
 * is tall, so the album link and the scrubber stay on their own background.
 * Anything else, and an unmeasured width, keeps [bannerBottom] exactly.
 */
internal fun shortPortraitBannerBottom(
    bannerBottom: Dp,
    playerWidth: Dp,
    creditsHeight: Dp,
    shortPortrait: Boolean,
): Dp {
    if (!shortPortrait || playerWidth <= 0.dp) return bannerBottom
    val wanted = playerWidth * SHORT_BANNER_ASPECT
    return bannerBottom + (wanted - bannerBottom).coerceIn(0.dp, creditsHeight)
}

/** The player's side margin. Scrollable panels reach back across it. */
internal val PLAYER_GUTTER = 30.dp
/**
 * How wide the player's content is ever allowed to get. A sleeve and a volume
 * slider stretched right across a tablet aren't a bigger player, just a coarser
 * one; past this the column stops growing and centres itself instead. Phones
 * are narrower than this, so for them it does nothing.
 */
internal val PLAYER_MAX_WIDTH = 560.dp
/**
 * The width from which the player counts as tablet-sized: its backdrop is
 * the full-cover blur in every state, legacy mesh or not, and Settings keeps
 * the full-bleed artwork switch listed — see
 * [fullBleedArtworkAvailable].
 *
 * 700dp is the figure the docked-player layout used to call "tablet sized"
 * (a 360dp page beside a 340dp pane). That layout is gone; the number stays,
 * so removing it moved no breakpoint.
 */
internal val TABLET_PLAYER_MIN_WIDTH = 700.dp

/**
 * The least a landscape window has to offer before the player splits into its
 * two columns: enough that each half still holds what it is given — the sleeve
 * above the lyrics / output / queue row on the left, the credits and transport
 * on the right — with the bottom row's three-up capsule still fitting across
 * the narrower half.
 *
 * Low enough to take in a phone turned sideways, which is the point: a phone in
 * landscape and a tablet in landscape are the same shape, and they get the same
 * layout rather than the portrait player squashed into a window it was never
 * drawn for.
 */
internal val LANDSCAPE_PLAYER_MIN_WIDTH = 560.dp

/**
 * The artwork's own play/pause/scrub pose in the landscape layout. Three flat
 * scales and one priority rule: paused always wins outright over a scrub in
 * progress, rather than the two combining — there is one artwork, in one of
 * three settled poses, never a blend of two.
 */
internal const val ARTWORK_EXPANDED_SCALE = 1f
internal const val ARTWORK_PAUSE_SHRINK_SCALE = 0.88f
internal const val ARTWORK_DRAG_SHRINK_SCALE = 0.94f

/**
 * The curve and duration those three poses move between — an ease-out cubic
 * over 500ms rather than a spring. A spring reads wrong for a press-and-release
 * gesture specifically: it visibly lags a quick scrub and keeps settling after
 * the finger has already lifted.
 *
 * The phone layout keeps its own bouncy spring ([artScale]) — it is answering a
 * different thing there, a sleeve that also collapses into a header, and the
 * bounce is the signature.
 */
internal val ArtworkScaleEasing = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)
internal const val ARTWORK_SCALE_DURATION_MS = 250

/**
 * How far a tall screen is allowed to push the transport from the blocks either
 * side of it.
 *
 * The spare height has to land somewhere, and above and below the play button is
 * where it reads as room rather than as a hole. Past this it stops reading as one
 * group of controls, so the rest goes back to the artwork block.
 */
internal val CONTROL_GAP_SPREAD_MAX = 24.dp

/**
 * Whether the full-bleed artwork switch is worth listing in Settings for a
 * window this wide. Public so the settings sheet can leave the switch out
 * entirely where it would do nothing.
 *
 * A window narrow enough that the player fills it is where the setting
 * acts: edge to edge there means the artwork *is* the screen. The tablet
 * half is left from the docked player, whose phone-width pane ran the
 * artwork edge to edge too; with the pane gone the portrait player no
 * longer goes full bleed at these widths, but the switch is still listed
 * there, unchanged, until that is decided on its own.
 */
fun fullBleedArtworkAvailable(windowWidth: Dp): Boolean =
    playerFillsWindow(windowWidth) || tabletSizedPlayer(windowWidth)

/**
 * Whether a player given the whole of a window this wide is still narrow enough
 * to run its artwork edge to edge.
 */
internal fun playerFillsWindow(windowWidth: Dp): Boolean =
    windowWidth <= PLAYER_MAX_WIDTH + PLAYER_GUTTER * 2

/**
 * Whether the player is tablet-sized — see [TABLET_PLAYER_MIN_WIDTH].
 *
 * [windowWidth] is the width of the *window*, measured rather than read off
 * `Configuration.screenWidthDp`: in a freeform or desktop window that can
 * report the display instead of the window, and it lands a beat late when
 * the window is dragged.
 */
internal fun tabletSizedPlayer(windowWidth: Dp): Boolean =
    windowWidth >= TABLET_PLAYER_MIN_WIDTH

/**
 * Whether the player takes its landscape shape: the sleeve and the lyrics /
 * output / queue row in the left column, and the right column showing the
 * credits and transport, the lyrics or the queue — one of the three at a time.
 *
 * The same answer for a tablet and a phone on its side. Both are asked the
 * same question, the window's own proportions, rather than what kind of
 * device this is.
 *
 * Width alone isn't enough: a tablet held upright can be as wide as a phone
 * held sideways, and the two-column layout is a landscape shape, not a "wide
 * enough" one. Upright, every device gets the portrait player — a tall window
 * is the shape it was drawn for.
 */
fun landscapePlayerAvailable(windowWidth: Dp, windowHeight: Dp): Boolean =
    resolveLandscapePlayerAvailable(windowWidth.value, windowHeight.value)

/**
 * The smallest window side from which a music video's full screen is a layout
 * switched in place rather than a turn of the screen: Android's large-screen
 * line, past which it ignores an app's orientation requests anyway.
 */
internal val IN_PLACE_VIDEO_FULLSCREEN_MIN_SIDE = 600.dp

/**
 * Whether a music video goes full screen where it stands — a tablet, an
 * unfolded foldable — rather than by turning the screen, as on a phone. Asked
 * of the window's shorter side, so the answer doesn't flip with the device.
 */
internal fun videoFullscreenInPlace(windowWidth: Dp, windowHeight: Dp): Boolean =
    minOf(windowWidth, windowHeight) >= IN_PLACE_VIDEO_FULLSCREEN_MIN_SIDE

/** How long the player stands under the lyrics untouched before standing down. */
internal const val LYRICS_CONTROLS_IDLE_MS = 5_000L
/** Default Spotify Canvas delay before its optional automatic collapse. */
internal const val SPOTIFY_CANVAS_CONTROLS_IDLE_MS = 5_000L
/** One shared travel time keeps the deck, credits and stats moving as a unit. */
internal const val SPOTIFY_CANVAS_CONTROLS_ANIMATION_MS = 280
/** The deck's fade back in on returning from lyrics or the queue. */
internal const val PLAYER_DECK_FADE_IN_MS = 320
/** Shared top-only scrim transition for the Canvas lower deck. */
internal const val SPOTIFY_DECK_TOP_FADE_FRACTION = 0.28f

// The lower glass and the controls use one piece of motion. Keeping the slide
// specification here prevents a busy frame from exposing slightly different
// timings between the surface and the player drawn over it.
internal fun playerDeckSlideIn() = slideInVertically(
    animationSpec = tween(
        SPOTIFY_CANVAS_CONTROLS_ANIMATION_MS,
        easing = FastOutSlowInEasing,
    ),
    initialOffsetY = { it },
)

internal fun playerDeckSlideOut() = slideOutVertically(
    animationSpec = tween(
        SPOTIFY_CANVAS_CONTROLS_ANIMATION_MS,
        easing = FastOutSlowInEasing,
    ),
    targetOffsetY = { it },
)
