package com.music.bitchord.ui.player.layouts.standard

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
import com.music.bitchord.ui.player.layouts.NowPlayingLayoutHost
import com.music.bitchord.ui.player.layouts.common.LayoutAutoMixHost
import com.music.bitchord.ui.player.layouts.common.LayoutPlayerArgs
import com.music.bitchord.ui.player.layouts.common.openLayoutOnHold
import com.music.bitchord.ui.player.layouts.common.swipeIdentity
import com.music.bitchord.ui.player.layouts.layoutAccent
import com.music.bitchord.ui.player.layouts.layoutAccentMs
import com.music.bitchord.ui.player.layouts.layoutBlendsSongs
import com.music.bitchord.ui.player.layouts.poster.LocalPosterTitleTarget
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
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreHoriz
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
import androidx.compose.foundation.layout.BoxScope
import com.music.bitchord.ui.haptics.Haptics
import com.music.bitchord.ui.player.ART_BOX_TOP_PAD
import com.music.bitchord.ui.player.DISMISS_STRIP_HEIGHT
import com.music.bitchord.ui.player.NowPlayingArgs
import com.music.bitchord.ui.player.NowPlayingMediaState
import com.music.bitchord.ui.player.NowPlayingModals
import com.music.bitchord.ui.player.NowPlayingPanelState
import com.music.bitchord.ui.player.NowPlayingPrefs
import com.music.bitchord.ui.player.PlayerArtwork
import com.music.bitchord.ui.player.PlayerPlatform
import com.music.bitchord.ui.player.SPOTIFY_CANVAS_CONTROLS_IDLE_MS
import com.music.bitchord.ui.player.automix.AutoMixAmbient
import com.music.bitchord.ui.player.automix.AutoMixAmbientMix
import com.music.bitchord.ui.player.automix.AutoMixCanvasTracks
import com.music.bitchord.ui.player.automix.AutoMixCoverFrames
import com.music.bitchord.ui.player.automix.DecodedAutoMixCover
import com.music.bitchord.ui.player.automix.FullArtworkBlurBackdrop
import com.music.bitchord.ui.player.automix.cachedFullArtworkBlur
import com.music.bitchord.ui.player.automix.prewarmTrackBackdrop
import com.music.bitchord.ui.player.automix.rememberAmbientSnapKey
import com.music.bitchord.ui.player.automix.rememberAutoMixAmbient
import com.music.bitchord.ui.player.automix.rememberAutoMixCover
import com.music.bitchord.ui.player.automix.rememberFullArtworkBlurImage
import com.music.bitchord.ui.player.computeHeroFadeFraction
import com.music.bitchord.ui.player.controls.PlayerDock
import com.music.bitchord.ui.player.controls.songInfoNeighbour
import com.music.bitchord.ui.player.fullBleedArtworkAvailable
import com.music.bitchord.ui.player.playerFillsWindow
import com.music.bitchord.ui.player.rememberRemoteArtworkUrl


internal class NowPlayingHeroAndDockState(
    val artPx: Int,
    val remoteArt: String?,
    val art: PlayerArtwork,
    val resolvedAccent: Color?,
    val accentTarget: Color,
    val artworkStatusScrimAlpha: Float,
    val dock: PlayerDock?,
    val spotifyCanvasOnPhone: Boolean,
    val heroMode: Boolean,
    val autoMixFrames: AutoMixCoverFrames?,
    val heroIncomingStill: DecodedAutoMixCover?,
    val coverLoaded: () -> Boolean,
    val heroClip: CanvasArtwork?,
    val spotifyCanvasFullscreen: Boolean,
    val spotifyCanvasPresentation: Boolean,
    val heroClipMounted: CanvasArtwork?,
    val clipFullscreen: Boolean,
    val clipPortrait: Boolean,
    val heroT: State<Float>,
    val spotifyChromeAlpha: Float,
    val heroHeightState: androidx.compose.runtime.MutableState<Dp>,
    val playerBoundsState: androidx.compose.runtime.MutableState<IntSize>,
    val expandedSquareState: androidx.compose.runtime.MutableState<Rect>,
    val activeHeroFadeFraction: () -> Float,
    val portraitFade: (Float) -> PortraitCanvasFade,
    val clipBottom: Dp,
    val statusBarTop: Dp,
    val topStrip: Dp,
    val dismissBandTopState: MutableFloatState,
    val dismissBandBottomState: MutableFloatState,
    val openPlaybackOrigin: () -> Unit,
    val deckCreditsCall: DefaultDeckCreditsCall,
    val defaultCoverSwipe: DefaultCoverSwipeState,
    val skipSwipeGesture: Modifier,
    val onScrub: (Float) -> Unit,
    val onScrubFinished: () -> Unit,
    val playerPanelGestures: Modifier,
    val onVolumeChange: (Float) -> Unit,
    val onVolumeChangeFinished: () -> Unit,
    val openLayoutPicker: (() -> Unit)?,
    val layoutHold: Modifier,
    val ambient: AutoMixAmbient,
    val blurMix: AutoMixAmbientMix?,
    val blurAvailable: Boolean,
    val fullArtworkBlurContent: @Composable (Modifier) -> Unit,
    val dockFrame: DockFrame,
    val dockT: () -> Float,
    val docking: () -> Boolean,
    val dockMoving: Boolean,
    val dockFade: () -> Float,
    val clipTransitionAlpha: () -> Float,
    val stillClip: CanvasArtwork?,
    val still: () -> CanvasStill?,
    val stillMoving: Boolean,
    val gestureArtwork: Boolean,
    val gesturePair: AutoMixCanvasTracks?,
    val captureStandby: (CanvasArtwork) -> Boolean,
    val retainGestureStill: (CanvasArtwork, Boolean, ImageBitmap?, Long) -> Unit,
    val staticHeroUnderlay: DecodedAutoMixCover?,
    val stillTakesOver: () -> Boolean,
    val stillBottomPx: () -> Float,
    val sleeveStillBottomPx: () -> Float,
    val stillFadeFraction: () -> Float,
    val stillAtMount: () -> CanvasStill?,
    val onStillCaptured: (ImageBitmap?, Long) -> Unit,
    val onClipResumed: () -> Unit,
    val sleeveLayer: GraphicsLayer,
    val dockHost: Modifier,
) {
    var heroHeight by heroHeightState
    var playerBounds by playerBoundsState
    var expandedSquare by expandedSquareState
    var dismissBandTop by dismissBandTopState
    var dismissBandBottom by dismissBandBottomState
}

@Composable
internal fun rememberNowPlayingHeroAndDockState(
    args: NowPlayingArgs,
    prefs: NowPlayingPrefs,
    modals: NowPlayingModals,
    media: NowPlayingMediaState,
    panel: NowPlayingPanelState,
    artPx: Int,
    remoteArt: String?,
    art: PlayerArtwork,
    resolvedAccent: Color?,
    accentTarget: Color,
    artworkStatusScrimAlpha: Float,
    dock: PlayerDock?,
    openSettled: Boolean,
    haptics: Haptics,
): NowPlayingHeroAndDockState = with(args) {
    with(prefs) {
        with(modals) {
            with(media) {
                with(panel) {
                    val density = LocalDensity.current
                    val swipeThreshold = with(density) { 72.dp.toPx() }
                    val swipeTargets = remember { Channel<Float>(Channel.CONFLATED) }
                    LaunchedEffect(swipeTargets) {
                        for (target in swipeTargets) {
                            val newest = swipeTargets.tryReceive().getOrNull() ?: target
                            launch {
                                if (newest != swipeSettle.targetValue) {
                                    swipeSettle.animateTo(newest, spring(stiffness = Spring.StiffnessMediumLow))
                                }
                            }
                        }
                    }
                    val setSwipeOffset: (Float) -> Unit = { swipeTargets.trySend(it) }
                    val heroHeightState = remember { mutableStateOf(0.dp) }
                    var heroHeight by heroHeightState
                    val playerBoundsState = remember { mutableStateOf(IntSize.Zero) }
                    var playerBounds by playerBoundsState
                    val expandedSquareState = remember { mutableStateOf(Rect.Zero) }
                    var expandedSquare by expandedSquareState
                    val dismissBandTopState = remember { mutableFloatStateOf(0f) }
                    var dismissBandTop by dismissBandTopState
                    val dismissBandBottomState = remember { mutableFloatStateOf(0f) }
                    var dismissBandBottom by dismissBandBottomState
    // Full-bleed is a phone idiom. What the width has to rule out is a player
    // running a foot wider than the column of controls under it — edge to edge
    // meaning "a picture, and separately some controls" rather than "the
    // artwork *is* the player".
    //
    // One question for the still cover and the clip both, rather than two that
    // could disagree — and they did, twice over. Dissolving a TextureView's
    // bottom edge needs a RenderEffect, so below API 31 the clip was held in its
    // sleeve while the cover behind it went edge to edge, and the artwork
    // changed shape the moment a clip arrived. In the other direction the clip
    // ignored [fullBleedArt] entirely, so turning the setting off still left a
    // clip running the full screen. CanvasArtworkPlayer masks itself on every
    // API level now, and both layers answer to this.
    val spotifyCanvasOnPhone = !alternateLayout && canvas?.source == CanvasSource.SPOTIFY &&
        playerFillsWindow(windowWidth)
    // Spotify Canvas is the player background on a phone, independent of the
    // still-art full-bleed preference. Other providers and static artwork keep
    // answering to that preference exactly as before.
    // A music video sits in the card's place at its own 16:9, never full bleed.
    val heroMode = !videoPresentation && (
        spotifyCanvasOnPhone ||
            (fullBleedArt && fullBleedArtworkAvailable(windowWidth))
        )

    // Whether there's a still image to blow out — a placeholder tile is a card
    // or it is nothing, and going full-bleed with one would just tint the top
    // third of the screen.
    //
    // Keyed on the artwork rather than on the track, because that is what it
    // actually describes and because only Coil can set it back to true. Two
    // tracks off one album share a cover, so skipping between them leaves the
    // request below byte-identical: the painter keeps the Success it already
    // had and never re-emits, so the `onState` that is the sole writer here
    // never fires again. Keyed on the cover there is nothing to reset: the
    // bitmap really is still loaded, so the state stays true.
    val autoMixCover = rememberAutoMixCover(coverEntry, art, artworkGate)
    val autoMixFrames = autoMixCover.framesFor(coverEntry, artworkGate)
    val heroIncomingStill = autoMixFrames?.incoming.takeIf {
        heroMode && pair?.liveOutgoing == true && !pair.liveIncoming
    }
    fun coverLoaded() = autoMixFrames != null || art.loaded
    // Sticky, unlike [PlayerArtwork.loaded]: the banner is the shape of the player rather
    // than a property of the track in it. Waiting on each new cover would
    // collapse the banner into a card and blow it back out on every skip —
    // twice the length of the whole screen's worth of movement for a change the
    // artwork itself already announces. The frame stays; the cover arrives in
    // it, fading in as Coil fades in everywhere else.
    //
    // Latched off the clip as well as the still art, for a cover that never
    // arrives at all and leaves the banner standing on the clip alone: the clip
    // gives its frame up and takes it back every time the app leaves the screen,
    // and a banner that answered only to that would collapse behind the user's
    // back and blow itself out again in front of them on the way in.
    //
    // Carried across opens too — see [lastHeroSettled]. Settling afresh on
    // every open would be the card visibly growing into the banner each time.
    var heroSettled by remember { mutableStateOf(lastHeroSettled) }
    // Listened for rather than keyed on. As keys, a clip's first frame — which
    // can land in the middle of the sleeve coming back out of a panel —
    // recomposed this whole screen to run a block that, every time after the
    // first, had nothing left to do.
    LaunchedEffect(art, coverEntry, canvasRenderedState, artworkGate) {
        if (heroSettled) return@LaunchedEffect
        snapshotFlow {
            autoMixCover.framesFor(coverEntry, artworkGate) != null || art.loaded || canvasRenderedState.value
        }.first { it }
        heroSettled = true
        lastHeroSettled = true
    }
    // The clip that gets the banner, if any. Hoisted because the sleeve keys
    // its opacity on exactly what is mounted here: both are decided in the same
    // composition pass, so the still art is whole again in the very frame the
    // clip goes, rather than a frame later with no artwork anywhere.
    val heroClip = canvas?.takeIf { heroMode && !collapsePastHalf }
    val spotifyCanvasFullscreen = spotifyCanvasOnPhone &&
        heroClip?.source == CanvasSource.SPOTIFY
    val spotifyCanvasPresentation = spotifyCanvasFullscreen && canvasRendered
    // The clip's player, which outlives [heroClip] by the second half of a
    // collapse: mounted from the moment the player is asked back, and let go
    // of once the sleeve has settled into the header. Faded out by the half
    // either way (see its `presentationAlpha`), so nothing on screen tells
    // the two apart — but tearing a decoder and its TextureView down at the
    // half, and building them again there on the way back, blocked the main
    // thread in the middle of the one movement the eye was following. At rest
    // it costs a frame nobody is watching; on the way back it rides the
    // composition the tap already pays for.
    //
    // Everything it is handed is worked out for this clip rather than read off
    // [heroClip], which has gone by the time it is still lingering: re-read
    // off that, its last few frames would resize the view and rebuild its
    // fade for a picture nobody can see.
    val heroClipMounted = canvas?.takeIf {
        heroMode && (!(lyricsOpen || queueOpen) || !collapseDone)
    }
    val clipFullscreen = spotifyCanvasOnPhone &&
        heroClipMounted?.source == CanvasSource.SPOTIFY
    val clipPortrait = !clipFullscreen &&
        heroClipMounted != null && canvasAspect > 0f && canvasAspect < 1f

    // The setting defaults on, restoring the five-second stand-down, but the
    // listener can keep the deck open indefinitely from Spotify integration.
    // Pausing or interacting with a continuous control suspends the countdown;
    // it starts fresh once playback/interaction resumes.
    LaunchedEffect(
        spotifyCanvasPresentation,
        spotifyCanvasControlsOpen,
        spotifyCanvasAutoHide,
        isPlaying,
        scrub.scrubbing,
        volume.dragging,
        lyricsOpen,
        queueOpen,
        mixing,
    ) {
        if (!spotifyCanvasPresentation || !spotifyCanvasControlsOpen ||
            !spotifyCanvasAutoHide || !isPlaying || scrub.scrubbing || volume.dragging ||
            lyricsOpen || queueOpen || mixing
        ) return@LaunchedEffect
        delay(SPOTIFY_CANVAS_CONTROLS_IDLE_MS)
        spotifyCanvasControlsOpen = false
    }

    // Returning from a subview, or regaining the TextureView after backgrounding,
    // is a fresh visit, so show the deck again before any optional countdown.
    LaunchedEffect(spotifyCanvasPresentation, lyricsOpen, queueOpen) {
        if (spotifyCanvasPresentation && !lyricsOpen && !queueOpen) {
            spotifyCanvasControlsOpen = true
        }
    }
    // A transition can begin while Canvas is standing alone. Restore and pin
    // the compact deck so both the outgoing and incoming song are identified;
    // normal tap/idle collapsing resumes as soon as the mix finishes.
    LaunchedEffect(spotifyCanvasPresentation, mixing) {
        if (spotifyCanvasPresentation && mixing) spotifyCanvasControlsOpen = true
    }
    // Whether the banner is the presentation at all: full-bleed is on, and there
    // is something to blow out. The collapse is deliberately *not* part of this:
    // the sleeve goes from banner to thumbnail as one movement, rather than the
    // banner waiting on a threshold and then dissolving into a finished
    // thumbnail — see `sleeveRect` down in the layout.
    val settlingToSquare = !fullBleedArt && pair?.selectedStill == true && heroIncomingStill != null
    val heroT = animateFloatAsState(
        targetValue = if (
            // Latched first, so a clip coming and going isn't listened for
            // once the banner has settled — see [heroSettled].
            heroMode && (heroSettled || coverLoaded() || canvasRendered) &&
                !settlingToSquare
        ) 1f else 0f,
        // Keep the ordinary sleeve at the square endpoint after promotion, too.
        animationSpec = if (settlingToSquare) snap() else tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "heroCanvas",
    )
    val spotifyChromeAlpha by animateFloatAsState(
        targetValue = if (!spotifyCanvasPresentation || spotifyCanvasControlsOpen) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "spotifyCanvasChrome",
    )
    // How tall that banner is, worked out down in the layout where the sleeve's
    // own geometry is known. Zero until the first measure, which is fine: there
    // is nothing to show that early either.
    // Single owner for the active full-bleed fade fraction across static covers,
    // stills, and Apple Music canvases; preserves the fallback fraction for video
    // and Spotify Canvas presentations where heroHeight stops at bannerBottom.
    fun activeHeroFadeFraction(): Float = computeHeroFadeFraction(
        bannerEnd = heroHeight,
        creditsBlockHeight = portraitHeaderHeight + portraitOriginHeight,
        includeCredits = heroMode && !videoPresentation && !spotifyCanvasPresentation,
        fallback = heroFadeFraction,
    )
    // The bottom and dissolve of a top-aligned, contained clip in the full-player view.
    // 3:4-class covers dissolve cleanly before the lyrics line; taller < 0.7 clips run full height.
    fun portraitFade(aspect: Float): PortraitCanvasFade = computePortraitCanvasFade(
        aspect = aspect,
        viewWidthPx = playerBounds.width.toFloat(),
        viewHeightPx = playerBounds.height.toFloat(),
        heroHeightPx = with(density) { heroHeight.toPx() },
        heroFadeFraction = activeHeroFadeFraction(),
        compactPortrait = compactPortrait,
    )
    // For the mounted clip — see [heroClipMounted].
    val clipBottom = if (clipPortrait) with(density) { portraitFade(canvasAspect).fadeEndPx.toDp() } else 0.dp
    val statusBarTop = if (layoutPreview) {
        0.dp
    } else {
        stableStatusBarInsets().asPaddingValues().calculateTopPadding()
    }
    // What sits between the status bar and the artwork: the drag strip. Read
    // in three places — the strip itself,
    // the scrim drawn over it and the banner's own height — which all have to
    // agree or the artwork and the credits under it move.
    val topStrip = DISMISS_STRIP_HEIGHT

    // The band of the player a vertical drag belongs to rather than to whatever
    // is under it: from the top of the artwork to the bottom of the credits, in
    // root coordinates. Everything in between is one block — the full sleeve
    // with the title and artist beneath it — and a drag on it closes the player
    // downwards and opens the queue upwards.
    //
    // Read off the layout rather than recomputed, so it stays the block's own
    // shape whatever the screen: a height-bound sleeve on a tablet, a full-bleed
    // banner on a phone.
    //
    // Only ever the *expanded* block, though. Once a panel is up the band is not
    // this pair at all but the header, worked out from the state instead — see
    // the gesture below. The two edges do travel with the sleeve as it collapses,
    // which reads like the band could simply follow them the whole way, and that
    // is exactly what went wrong: the sleeve takes [QUEUE_TRAVEL_MS] to get
    // there, and for that whole half second the queue was already listed and
    // scrollable underneath a band still lying across it. A drag on a row came
    // out as the player closing.
    //
    // Bare numbers rather than a rect: the band runs the full width of the
    // player either way, and on a height-bound sleeve the bare backdrop down
    // each side of it should close the player too — it is part of the same
    // gesture, and a hole there would be a strip the finger mysteriously
    // slides off.
    //
    // Both start at zero, which is a band with no height and so no hole at all
    // until the first layout pass. There is nothing on screen to drag then
    // either.
    // The suppressing Column's own coordinates, to put a pointer's local
    // position into the same space as the two edges above.
    var dismissBandSpace by remember { mutableStateOf<LayoutCoordinates?>(null) }

    // Where the caption above the credits leads: the party for a track someone
    // else queued, the queue itself for a queue-built session, and otherwise
    // back to the album or playlist the session was started from.
    val openPlaybackOrigin: () -> Unit = {
        if (playedBy != null) {
            onListenTogether()
        } else if (song.playbackSourceType == PlaybackSourceType.QUEUE) {
            queueOpen = true
            closeLyrics()
        } else {
            onOpenPlaybackSource()
        }
    }
    // Bundled once here rather than at the deck's call site: the deck's content
    // lambda is a large method and the DEX register budget is easy to overshoot.
    val deckCreditsCall = DefaultDeckCreditsCall(
        args = args,
        prefs = prefs,
        media = media,
        infoTransition = infoTransition,
        showRevertCue = { showRevertCue },
        openPlaybackOrigin = openPlaybackOrigin,
        overlayOpen = { overlayOpen.value },
        scrolls = creditsScrolls,
        show = { !collapseDone },
        showActions = { !collapsePastHalf },
        collapse = p,
        canvasDeck = { if (spotifyCanvasPresentation) playerDeckReveal.value else 1f },
        onBandBottom = { dismissBandBottom = it },
    )

    // Horizontal fling skips tracks. The portrait player hangs it on the whole
    // screen, the landscape one on the sleeve alone — the right column there is
    // full of horizontal sliders and a lyric list that should not be one stray
    // sideways drag away from changing the song.
    val defaultCoverSwipe = rememberDefaultCoverSwipeState(
        song = song,
        queue = queue,
        queueIndex = queueIndex,
        hasPrevious = hasPrevious,
        hasNext = hasNext,
        animate = !reduceAnimation && !videoPresentation,
        artPx = artPx,
        prefetch = !layoutPreview && !videoPresentation,
    )
    // Pre-warm palette accent, mesh, and 64px full-blur backdrops for next & previous tracks
    // in a single 120px software decode so all 3 skins crossfade gradients on frame 0.
    val prewarmNextRawUrl = rememberRemoteArtworkUrl(defaultCoverSwipe.nextSong)
    val prewarmPrevRawUrl = rememberRemoteArtworkUrl(defaultCoverSwipe.previousSong)
    val prewarmContext = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(prewarmContext, prewarmNextRawUrl, prewarmPrevRawUrl, artPx, layoutPreview, videoPresentation, layout, openSettled) {
        if (layoutPreview || videoPresentation || !openSettled) return@LaunchedEffect
        // Let the current track's transition animation finish before using CPU for neighbor prewarm.
        delay(350L)
        val needFullBlur = layout == NowPlayingLayout.DEFAULT
        if (prewarmNextRawUrl != null) {
            prewarmTrackBackdrop(prewarmContext, prewarmNextRawUrl, artPx, includeFullBlur = needFullBlur)
        }
        if (prewarmPrevRawUrl != null) {
            prewarmTrackBackdrop(prewarmContext, prewarmPrevRawUrl, artPx, includeFullBlur = needFullBlur)
        }
    }

    val startInfoDrag by rememberUpdatedState {
        infoTransition.beginDrag(
            song = song,
            next = songInfoNeighbour(queue, queueIndex, next = true, available = hasNext && !controlsLocked),
            // Freeze the preview decision for this gesture, not the transport's
            // existing release-time restart decision.
            previous = songInfoNeighbour(
                queue, queueIndex, next = false,
                available = !controlsLocked && !previousRestarts(),
            ),
        )
    }
    val releaseInfoDrag by rememberUpdatedState { total: Float ->
        val crossed = total <= -swipeThreshold || total >= swipeThreshold
        when {
            controlsLocked -> {
                defaultCoverSwipe.swipe.end(0f, 0f, null, reduceAnimation) {}
                infoTransition.cancelDrag()
                if (crossed) onBlockedControl()
            }
            total <= -swipeThreshold -> {
                defaultCoverSwipe.swipe.end(-1f, 0f, defaultCoverSwipe.nextSong, reduceAnimation) {}
                haptics.play(Haptic.SkipNext)
                infoTransition.finishDrag(
                    next = true, currentSong = currentPlaybackSong, canSlide = { true }, action = onNext,
                )
            }
            total >= swipeThreshold -> {
                val restarts = previousRestarts()
                defaultCoverSwipe.swipe.end(
                    if (restarts) 0f else 1f, 0f,
                    if (restarts) null else defaultCoverSwipe.previousSong, reduceAnimation,
                ) {}
                haptics.play(Haptic.SkipPrevious)
                infoTransition.finishDrag(
                    next = false, currentSong = currentPlaybackSong,
                    canSlide = { !previousRestarts() }, action = onPrevious,
                )
            }
            else -> {
                defaultCoverSwipe.swipe.end(0f, 0f, null, reduceAnimation) {}
                infoTransition.cancelDrag()
            }
        }
    }
    // A picker preview is a still picture inside a pager: it must never
    // compete with the pager's own swipe.
    val skipSwipeGesture = if (layoutPreview) Modifier else Modifier.pointerInput(showAudioPipeline, showCast, panelScrolling, controlsLocked, queueOpen) {
        if (showAudioPipeline || showCast || panelScrolling || queueOpen) return@pointerInput
        var total = 0f
        var acceptsDrag = false
        detectHorizontalDragGestures(
            onDragStart = {
                total = 0f
                acceptsDrag = startInfoDrag()
                if (acceptsDrag && !videoPresentation) defaultCoverSwipe.swipe.start()
            },
            onDragCancel = {
                if (!acceptsDrag) return@detectHorizontalDragGestures
                defaultCoverSwipe.swipe.end(0f, 0f, null, reduceAnimation) {}
                setSwipeOffset(0f)
                infoTransition.cancelDrag()
            },
            onDragEnd = {
                if (!acceptsDrag) return@detectHorizontalDragGestures
                releaseInfoDrag(total)
                setSwipeOffset(0f)
            },
            onHorizontalDrag = { _, delta ->
                if (!acceptsDrag) return@detectHorizontalDragGestures
                total += delta
                if (videoPresentation) {
                    // Damped: it's a hint, not a drag-to-position.
                    setSwipeOffset(total * 0.35f)
                } else {
                    val stride = defaultCoverSwipe.artworkWidthPx.coerceAtLeast(300f)
                    defaultCoverSwipe.swipe.drag(
                        delta = delta / stride,
                        canPrevious = !controlsLocked && !previousRestarts(),
                        canNext = !controlsLocked && hasNext,
                    )
                }
                infoTransition.dragBy(total)
            },
        )
    }

    // The scrubber's two halves, shared by both layouts so a drop point is held
    // the same way in each — see [PlayerScrub.pendingSeek].
    val scrubControlsLocked = rememberUpdatedState(controlsLocked)
    val onScrub: (Float) -> Unit = { fraction ->
        if (!scrubControlsLocked.value) PlayerPlatform.host.onAutoMixScrubIntent()
        scrub.drag(fraction)
    }
    val onScrubFinished: () -> Unit = {
        // On release only. Ticking the whole way along the bar turns a scrub
        // into a rattle, and the beat that matters is the one that says where
        // the playhead landed.
        haptics.play(Haptic.Select)
        scrub.release(onSeekFraction)
    }
    val playerPanelGestures = if (layoutPreview) Modifier else Modifier
        .onGloballyPositioned { dismissBandSpace = it }
        .pointerInput(showAudioPipeline, showCast, panelScrolling) {
            if (showAudioPipeline || showCast || panelScrolling) return@pointerInput
            awaitEachGesture {
                // Unconsumed on purpose, as the blanket version was:
                // the collapsed sleeve's own clickable — the way back
                // out of the queue — has taken the press by the time
                // an ancestor sees it.
                val down = awaitFirstDown(requireUnconsumed = false)
                val space = dismissBandSpace
                val y = space?.localToRoot(down.position)?.y
                    ?: down.position.y
                // A panel is up from the moment it is asked for to
                // the moment the sleeve has finished growing back —
                // never mind where the sleeve is in between.
                val panelUp = queueOpen || lyricsOpen ||
                    queueSlide.floatValue > 0.01f
                val bandTop: Float
                val bandBottom: Float
                if (panelUp) {
                    bandTop = space?.positionInRoot()?.y ?: 0f
                    bandBottom = bandTop +
                        (ART_BOX_TOP_PAD + portraitHeaderHeight).toPx()
                } else {
                    bandTop = dismissBandTop
                    bandBottom = dismissBandBottom
                }
                if (y >= bandTop && y <= bandBottom) {
                    if (!panelUp && !down.isConsumed) {
                        dragQueueIn(
                            down = down,
                            travel = bandBottom - bandTop -
                                portraitHeaderHeight.toPx(),
                            slide = queueSlide,
                            onHold = { queueDragging = it },
                            onSettle = { open ->
                                if (open != queueOpen) {
                                    haptics.play(
                                        if (open) Haptic.Expand else Haptic.Tap,
                                    )
                                    if (open) queueControlsOpen = true
                                    queueOpen = open
                                }
                                queueReleased++
                            },
                        )
                    }
                    return@awaitEachGesture
                }
                // A down already taken means the sheet grabbed it
                // while "settling" after a scroll (see
                // guardSheetFromContentTouches), and the guard is
                // about to hand it back to the list under the
                // finger. Holding it here would strand that list
                // mid-handback, and the list would never scroll.
                if (down.isConsumed) return@awaitEachGesture
                // What detectVerticalDragGestures does, minus the
                // callbacks: cross the slop, then hold the gesture
                // to the end so nothing downstream of the first
                // event reaches the sheet either.
                val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                    change.consume()
                }
                if (drag != null) verticalDrag(drag.id) { it.consume() }
            }
        }

    val onVolumeChange: (Float) -> Unit = volume::drag
    val onVolumeChangeFinished: () -> Unit = volume::release

    // Lyrics, output and queue, with the output name under them — the row both
    // layouts end on, and the only thing in the landscape player's left column
    // besides the sleeve.
    val openLayoutPicker = onOpenLayoutPicker?.takeIf { !lyricsOpen && !queueOpen }?.let { open ->
        { haptics.play(Haptic.Select); open() }
    }
    val layoutHold = if (layoutPreview) Modifier else Modifier.openLayoutOnHold(openLayoutPicker)


    // A landscape window — a tablet, or a phone on its side — takes an entirely
    // different shape from the portrait player below: two columns rather than
    // one, see [landscapePlayerAvailable] and [LandscapePlayerLayout].
    //
    // A separate branch rather than something woven into the layout below:
    // the portrait player's collapsing sleeve, hero banner and vertical drag
    // gesture exist to let one tall column be the player, the lyrics and the
    // queue in turn, and in landscape none of them has anything to do — the
    // sleeve never has to get out of anything's way.
    val landscape = sideways
    // Owned by the song-level player composition, not by any one screen state.
    // Opening lyrics/queue, and rotating into or out of landscape, therefore
    // reuse the same tiny pre-blurred bitmap instead of running a screen-sized
    // effect.
    val ambient = rememberAutoMixAmbient(coverEntry, remoteArt, artworkGate)
    val ambientBlurUrl = remoteArt ?: ambient.incoming?.resolvedUrl
    val blurSeed = ambient.incoming?.blur
    val blurSnapKey = rememberAmbientSnapKey(ambient.snapKey(blurSeed != null))
    val fullArtworkBlurImage = rememberFullArtworkBlurImage(
        imageUrl = ambientBlurUrl,
        artPx = artPx,
        seed = blurSeed,
        currentSelectionOnly = ambient.direct != null,
        prepare = playerTheme == PlayerTheme.SIMPLE ||
            lyricsOpen || queueOpen || playerPrewarmStage >= 1,
    )
    val blurMix = ambient.mixFor(blurSeed != null)
    val heldBlurAvailable = remember(blurMix) {
        blurMix != null && (cachedFullArtworkBlur(blurMix.outgoingUrl) != null ||
            (coverEntry == blurMix.outgoing && fullArtworkBlurImage != null))
    }
    val blurAvailable = if (blurMix != null) heldBlurAvailable else
        ambient.direct != null || blurSeed != null || fullArtworkBlurImage != null
    // One movable Image node, not two backdrop call sites. Compose carries it
    // between the portrait and landscape players; only the cached bitmap
    // changes when the artwork preparation above completes for another song.
    val currentFullArtworkBlurImage = rememberUpdatedState(
        blurSeed ?: (if (ambient.cancelled) cachedFullArtworkBlur(ambientBlurUrl) else null) ?: fullArtworkBlurImage,
    )
    val currentBlurMix = rememberUpdatedState(blurMix)
    val currentBlurSnapKey = rememberUpdatedState(blurSnapKey)
    val currentBlurIsOutgoing = rememberUpdatedState(coverEntry == blurMix?.outgoing)
    val directBlur = rememberUpdatedState(ambient.direct != null)
    val fullArtworkBlurContent = remember {
        movableContentOf<Modifier> { backdropModifier ->
            key(currentBlurSnapKey.value) {
                FullArtworkBlurBackdrop(
                    currentFullArtworkBlurImage.value, backdropModifier,
                    currentBlurMix.value, currentBlurIsOutgoing.value,
                    immediate = directBlur.value,
                )
            }
        }
    }

    if (dock != null) {
        // Attached on first placement below rather than here: until then the
        // sheet's window may not have drawn anything, and the mini player's
        // cover is the only artwork on screen.
        DisposableEffect(dock) {
            onDispose { dock.attached = false }
        }
    }
    val dockFrame = remember { DockFrame() }
    // 1 with the player fully open, falling to 0 as the sheet reaches the mini
    // player. Held at 1 — the player exactly as it always was — with no dock,
    // no cover to dock into, or before the sheet's first placement has told
    // this where on screen it is.
    //
    // The sheet's fraction is read first and always, whatever comes of it: the
    // layout and draw blocks calling this are re-run only for the state they
    // read, and one that bailed out before reading it would never hear the
    // sheet move.
    val dockT: () -> Float = {
        if (dock == null) {
            1f
        } else {
            val open = dock.openFraction()
            if (dockFrame.anchor != null && dock.hasMiniArt()) open else 1f
        }
    }
    val docking: () -> Boolean = { dockT() < 1f }
    // The same, for composition: derived, so it recomposes the player twice a
    // trip — as the sheet leaves fully open and as it gets back — rather than
    // on each frame between.
    //
    // What it is for: a clip decoding behind the player while the artwork is
    // flying is work nobody can see — the player is fading out round it — and
    // it was costing frames of exactly the movement the eye is on. Paused for
    // the trip, as for the collapse into the lyrics or the queue; a paused
    // clip keeps its last frame, so nothing blinks.
    val dockMoving by remember { derivedStateOf { docking() } }
    // The rest of the player gets out of the way a little ahead of the artwork,
    // so the cover lands on the bar rather than on a ghost of the player.
    val dockFade: () -> Float = { ((dockT() - DOCK_FADE_LEAD) / (1f - DOCK_FADE_LEAD)).coerceIn(0f, 1f) }
    val clipTransitionAlpha: () -> Float = { (1f - 2f * p()).coerceIn(0f, 1f) * dockFade() }

    // The clip's own frame, standing in for it while the sleeve moves — so
    // opening, closing, and collapsing into the lyrics or the queue carry
    // the frame that was on screen rather than swapping to the still cover
    // and back. The clip already holds still for each of these; this is a copy
    // of that held frame, taken as it pauses (see [CanvasArtworkPlayer]'s
    // captureStill) and drawn by the sleeve, which is what actually moves.
    // Kept across the player closing, so the next open starts on it and the
    // clip is started from the same point, taking over unseen when it paints.
    //
    // Not for a full-screen Spotify Canvas: the sleeve is not where that is.
    //
    // Everything below is read where it is drawn, laid out or handed to the
    // clip's view, never here in composition: a still lands a few frames into
    // the movement, and reading it here would recompose this whole screen in
    // the middle of it.
    // The song's clip, not the banner's mounted player: that one is let go of
    // once the lyrics or the queue are up, and the header thumbnail they leave
    // is the still too.
    val stillClip = canvas?.takeIf { !clipFullscreen }
    val stillUrl = stillClip?.url
    fun still(): CanvasStill? = CanvasStills.current?.takeIf { it.url == stillUrl }
    // The moves the still is for. Not the drawers and popups, under which the
    // clip pauses but nothing moves.
    val stillMoving = collapseStarted || dockMoving || lyricsOpen || queueOpen || queueDragging
    val queueArtworkMoving by remember { derivedStateOf { queueSlide.floatValue > 0f } }
    val gestureArtwork = dockMoving || (!lyricsOpen && (queueDragging || queueOpen || queueArtworkMoving))
    val gesturePair = pair?.takeIf { it.usesGestureSleeve(gestureArtwork) }

    fun captureStandby(clip: CanvasArtwork): Boolean {
        val tracks = pair ?: return false
        return gestureArtwork && !collapseDone && tracks.incomingClip?.url == clip.url &&
            tracks.incomingReady && tracks.gestureIncoming == null
    }

    fun retainGestureStill(clip: CanvasArtwork, standby: Boolean, image: ImageBitmap?, position: Long) {
        val tracks = pair ?: return
        if (image == null || canvasPair.visual !== tracks) return
        val still = CanvasStill(clip.url, image, position)
        if (standby) {
            if (tracks.incomingClip?.url == clip.url && tracks.incomingReady) tracks.gestureIncoming = still
        } else if (tracks.pinnedClip?.url == clip.url) {
            tracks.gestureOutgoing = still
        }
    }

    // In-place promotion keeps the existing decoder. If the gesture is still
    // held, hand its last frame to the ordinary current-clip still path.
    SideEffect {
        val captured = promotedCanvas?.gestureIncoming ?: return@SideEffect
        if (gestureArtwork && captured.url == stillUrl) {
            CanvasStills.current = captured
            CanvasStills.fresh = true
        }
        promotedCanvas.gestureIncoming = null
    }
    // The hero TextureView sits behind the control/sleeve subtree. Move only the
    // frozen still pixels below that host; the live slot stays where it will be promoted.
    val staticHeroUnderlay = autoMixFrames?.takeIf { frames ->
        pair?.liveIncoming == true && pair.pinnedClip == null && frames.generation == pair.generation &&
            !canvasRetiring && !stillMoving && !overlayOpen.value &&
            (if (heroMode) heroHeight > 0.dp else incomingFullWindow && !expandedSquare.isEmpty)
    }?.base
    // Whether the still is on screen in the clip's place: while it moves, and
    // until the clip has painted the same frame again.
    fun stillTakesOver(): Boolean = still() != null && CanvasStills.fresh &&
        (collapseStarted || dockMoving || lyricsOpen || queueOpen || queueDragging || !canvasRendered)
    // A portrait still uses the same dissolve edge and band as live playback so
    // collapse, docking, and swipe handoffs never pop between fade heights.
    fun stillPortraitFade(): PortraitCanvasFade {
        val image = still()?.image ?: return PortraitCanvasFade(0f, 0f, false)
        if (!heroMode || image.width >= image.height || playerBounds.width <= 0 || playerBounds.height <= 0) {
            return PortraitCanvasFade(0f, 0f, false)
        }
        return computePortraitCanvasFade(
            aspect = image.width.toFloat() / image.height.toFloat(),
            viewWidthPx = playerBounds.width.toFloat(),
            viewHeightPx = playerBounds.height.toFloat(),
            heroHeightPx = with(density) { heroHeight.toPx() },
            heroFadeFraction = activeHeroFadeFraction(),
            compactPortrait = compactPortrait,
        )
    }
    fun stillBottomPx(): Float = stillPortraitFade().fadeEndPx
    fun sleeveStillBottomPx(): Float = if (heroIncomingStill != null || gesturePair != null) 0f else stillBottomPx()
    fun stillFadeFraction(): Float {
        val activeHeroFade = activeHeroFadeFraction()
        if (heroIncomingStill != null || gesturePair != null) return activeHeroFade
        val fade = stillPortraitFade()
        return if (fade.fadeEndPx > 0f) fade.fadeFraction else activeHeroFade
    }
    // Where a clip starts, read once as it mounts — see each — from its still,
    // so the first frame it paints is the one already on screen.
    fun stillAtMount(): CanvasStill? = Snapshot.withoutReadObservation { still() }
    val onStillCaptured: (ImageBitmap?, Long) -> Unit = { image, position ->
        val url = stillClip?.url
        if (image != null && url != null) {
            CanvasStills.current = CanvasStill(url, image, position)
            CanvasStills.fresh = true
        } else {
            CanvasStills.current = null
        }
    }
    val onClipResumed: () -> Unit = { CanvasStills.fresh = false }
    // The sleeve, drawn over the faded player while it docks — see the sleeve.
    val sleeveLayer = rememberGraphicsLayer()

    // The player's own end of the docking, for whichever shape it takes: where
    // it sits on screen, the fade, and the artwork drawn over that fade.
    val dockHost: Modifier = Modifier
        .then(
            if (dock != null) {
                Modifier.onGloballyPositioned { coordinates ->
                    dockFrame.host = coordinates
                    // Where the player would be fully open, on screen: its
                    // position now, less the sheet's offset that placed it
                    // there. Constant for the life of the sheet, and that
                    // plus the offset of any later frame is where the
                    // player is in that frame.
                    //
                    // Measured once, and again only if the player's size
                    // changes: this is called on every frame the sheet
                    // moves, with the same answer each time. Measuring it
                    // each time also walked the artwork back and forth by a
                    // pixel, the sheet rounding its offset its own way.
                    if (dockFrame.anchor != null && dockFrame.anchorFor == coordinates.size) {
                        return@onGloballyPositioned
                    }
                    val offset = dock.offset() ?: return@onGloballyPositioned
                    dockFrame.anchorFor = coordinates.size
                    dockFrame.anchor = coordinates.positionOnScreen() - Offset(0f, offset.toInt().toFloat())
                    if (!alternateLayout && !dock.attached) dock.attached = true
                }
            } else {
                Modifier
            },
        )
        // Outside the fade below, so the artwork is the one thing on the
        // player that doesn't fade on its way to the bar. Drawn on top of
        // everything while it travels, as the one thing still moving.
        .drawWithContent {
            drawContent()
            if (docking() && !alternateLayout) {
                translate(dockFrame.portalLeft, dockFrame.portalTop) {
                    val portalScale = dockFrame.portalScale
                    scale(portalScale, portalScale, pivot = Offset.Zero) { drawLayer(sleeveLayer) }
                }
            }
        }
        // Never quite zero while docking. A layer at alpha 0 is skipped
        // outright, children and all — and the sleeve records itself for
        // the draw above from inside it, so for the last stretch of the
        // way home the cover went on being drawn from a stale recording,
        // bigger and higher than the bar's. One step of 255 is nothing to
        // look at and keeps the subtree drawing.
        .graphicsLayer { alpha = if (docking() && !alternateLayout) dockFade().coerceAtLeast(DOCK_FADE_FLOOR) else 1f }

    // The ⋯ menu's frost for the drawers and popups over the player — see
                    NowPlayingHeroAndDockState(
                        artPx = artPx,
                        remoteArt = remoteArt,
                        art = art,
                        resolvedAccent = resolvedAccent,
                        accentTarget = accentTarget,
                        artworkStatusScrimAlpha = artworkStatusScrimAlpha,
                        dock = dock,
                        spotifyCanvasOnPhone = spotifyCanvasOnPhone,
                        heroMode = heroMode,
                        autoMixFrames = autoMixFrames,
                        heroIncomingStill = heroIncomingStill,
                        coverLoaded = ::coverLoaded,
                        heroClip = heroClip,
                        spotifyCanvasFullscreen = spotifyCanvasFullscreen,
                        spotifyCanvasPresentation = spotifyCanvasPresentation,
                        heroClipMounted = heroClipMounted,
                        clipFullscreen = clipFullscreen,
                        clipPortrait = clipPortrait,
                        heroT = heroT,
                        spotifyChromeAlpha = spotifyChromeAlpha,
                        heroHeightState = heroHeightState,
                        playerBoundsState = playerBoundsState,
                        expandedSquareState = expandedSquareState,
                        activeHeroFadeFraction = ::activeHeroFadeFraction,
                        portraitFade = ::portraitFade,
                        clipBottom = clipBottom,
                        statusBarTop = statusBarTop,
                        topStrip = topStrip,
                        dismissBandTopState = dismissBandTopState,
                        dismissBandBottomState = dismissBandBottomState,
                        openPlaybackOrigin = openPlaybackOrigin,
                        deckCreditsCall = deckCreditsCall,
                        defaultCoverSwipe = defaultCoverSwipe,
                        skipSwipeGesture = skipSwipeGesture,
                        onScrub = onScrub,
                        onScrubFinished = onScrubFinished,
                        playerPanelGestures = playerPanelGestures,
                        onVolumeChange = onVolumeChange,
                        onVolumeChangeFinished = onVolumeChangeFinished,
                        openLayoutPicker = openLayoutPicker,
                        layoutHold = layoutHold,
                        ambient = ambient,
                        blurMix = blurMix,
                        blurAvailable = blurAvailable,
                        fullArtworkBlurContent = fullArtworkBlurContent,
                        dockFrame = dockFrame,
                        dockT = dockT,
                        docking = docking,
                        dockMoving = dockMoving,
                        dockFade = dockFade,
                        clipTransitionAlpha = clipTransitionAlpha,
                        stillClip = stillClip,
                        still = ::still,
                        stillMoving = stillMoving,
                        gestureArtwork = gestureArtwork,
                        gesturePair = gesturePair,
                        captureStandby = ::captureStandby,
                        retainGestureStill = ::retainGestureStill,
                        staticHeroUnderlay = staticHeroUnderlay,
                        stillTakesOver = ::stillTakesOver,
                        stillBottomPx = ::stillBottomPx,
                        sleeveStillBottomPx = ::sleeveStillBottomPx,
                        stillFadeFraction = ::stillFadeFraction,
                        stillAtMount = ::stillAtMount,
                        onStillCaptured = onStillCaptured,
                        onClipResumed = onClipResumed,
                        sleeveLayer = sleeveLayer,
                        dockHost = dockHost,
                    )
                }
            }
        }
    }
}
