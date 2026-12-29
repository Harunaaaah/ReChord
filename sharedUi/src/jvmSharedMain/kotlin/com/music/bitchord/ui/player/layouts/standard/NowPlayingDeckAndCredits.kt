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
import com.music.bitchord.ui.player.NowPlayingArgs
import com.music.bitchord.ui.player.NowPlayingMediaState
import com.music.bitchord.ui.player.NowPlayingPrefs
import com.music.bitchord.ui.player.PLAYER_DECK_FADE_IN_MS
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.QUEUE_CARRY_FRACTION
import com.music.bitchord.ui.player.QUEUE_FLICK_VELOCITY
import com.music.bitchord.ui.player.QUEUE_TRAVEL_MS
import com.music.bitchord.ui.player.SPOTIFY_CANVAS_CONTROLS_ANIMATION_MS
import com.music.bitchord.ui.player.controls.ArtistCreditsMarquee
import com.music.bitchord.ui.player.controls.CircleGlyph
import com.music.bitchord.ui.player.controls.GlassDiscPair
import com.music.bitchord.ui.player.controls.LocalPlayerAccent
import com.music.bitchord.ui.player.controls.MARQUEE_ARTIST_STAGGER_MS
import com.music.bitchord.ui.player.controls.MarqueeText
import com.music.bitchord.ui.player.controls.PlaybackOriginCaption
import com.music.bitchord.ui.player.controls.SlidingSongInfo
import com.music.bitchord.ui.player.controls.SongInfoTransition
import com.music.bitchord.ui.player.controls.opensPage
import com.music.bitchord.ui.player.controls.playbackOriginText
import com.music.bitchord.ui.player.lyrics.LyricPlayhead
import com.music.bitchord.ui.player.lyrics.LyricsSubTrack
import com.music.bitchord.ui.player.lyrics.PosterLyricSpotlight
import com.music.bitchord.ui.player.lyrics.PosterPlainLyricsPreview
import com.music.bitchord.ui.player.panels.artistCredits

/**
 * One lower-deck component, with one animation value owning both its pixels
 * and the space it occupies.
 *
 * A slide-only AnimatedVisibility kept the full height until its last frame;
 * combining slide and size transitions fixed that but let two transition
 * layers overlap when the presentation mode changed while returning to main.
 * This layout reports a fraction of the deck's real height instead. Since the
 * weighted player/panel above it consumes the remainder, the deck's top and
 * everything drawn from it move together. The subtree is removed only after
 * the exit reaches zero, retaining neither an invisible player nor a duplicate.
 *
 * [fadeIn], read at the moment [visible] turns true, reveals the deck at its
 * full height at once and fades it up instead. Returning to the main player
 * with the deck stood down, the sleeve sized itself against the deck's missing
 * height and was then squeezed as the deck slid up under it — the artwork
 * swelling to fill the screen and shrinking back over one 420ms trip.
 */
@Composable
internal fun SlidingPlayerDeck(
    visible: Boolean,
    reveal: Animatable<Float, AnimationVector1D>,
    modifier: Modifier = Modifier,
    fadeIn: () -> Boolean = { false },
    reduced: Boolean = false,
    blockBehindTouches: Boolean = true,
    content: @Composable () -> Unit,
) {
    var mounted by remember { mutableStateOf(visible) }
    val alpha = remember { Animatable(1f) }

    LaunchedEffect(visible, reduced) {
        if (reduced) {
            alpha.snapTo(1f)
            reveal.snapTo(if (visible) 1f else 0f)
            mounted = visible
            return@LaunchedEffect
        }
        if (visible) {
            if (fadeIn() && reveal.value < 1f) {
                alpha.snapTo(0f)
                reveal.snapTo(1f)
                mounted = true
                // Slower than the slide, and linear: on FastOutSlowIn the deck
                // was most of the way up within a few frames and read as
                // simply being there.
                alpha.animateTo(
                    1f,
                    tween(PLAYER_DECK_FADE_IN_MS, easing = LinearEasing),
                )
            } else {
                // Hidden part-way through a fade: the slide starts from
                // wherever the height is, with the pixels whole again.
                alpha.snapTo(1f)
                mounted = true
                reveal.animateTo(
                    1f,
                    tween(
                        SPOTIFY_CANVAS_CONTROLS_ANIMATION_MS,
                        easing = FastOutSlowInEasing,
                    ),
                )
            }
        } else {
            reveal.animateTo(
                0f,
                tween(
                    SPOTIFY_CANVAS_CONTROLS_ANIMATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
            mounted = false
        }
    }

    if (mounted) {
        Box(
            modifier = modifier
                .graphicsLayer {
                    this.alpha = alpha.value
                    // No buffer of its own to fade through: one would cut the
                    // glyphs' blend off from the backdrop, and they would jump
                    // brighter on the fade's last frame.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    val animatedHeight = (placeable.height * reveal.value)
                        .roundToInt()
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
                    layout(placeable.width, animatedHeight) {
                        // No second translation: the weighted sibling above moves
                        // this component's origin as its reported height changes.
                        placeable.placeRelative(0, 0)
                    }
                }
                // A hit target across the whole deck, gaps included. The queue
                // and the lyrics are laid out full height, running on behind
                // the deck, and Compose hands a touch nothing on top claims to
                // whatever sits under it — so a tap in the space round the
                // transport went straight through to a queue row hidden there
                // and played a song five or six places down. Only observed,
                // never consumed: the glyphs and sliders inside still take
                // their own taps, and the player's tap and swipe handlers
                // further up still see every gesture that starts here.
                .then(
                    if (blockBehindTouches) {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent()
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            content()
        }
    }
}

/**
 * Everything [DefaultDeckCreditsSection] reads, bundled so the deck's content
 * lambda only hands over one reference.
 */
internal class DefaultDeckCreditsCall(
    val args: NowPlayingArgs,
    val prefs: NowPlayingPrefs,
    val media: NowPlayingMediaState,
    val infoTransition: SongInfoTransition,
    val showRevertCue: () -> Boolean,
    val openPlaybackOrigin: () -> Unit,
    val overlayOpen: () -> Boolean,
    val scrolls: () -> Boolean,
    val show: () -> Boolean,
    val showActions: () -> Boolean,
    val collapse: () -> Float,
    val canvasDeck: () -> Float,
    val onBandBottom: (Float) -> Unit,
)

/**
 * The expanded Default player's credits block at the head of the bottom deck:
 * title, artist, like/menu, stats for nerds and the "Playing from" caption.
 */
@Composable
internal fun DefaultDeckCreditsSection(call: DefaultDeckCreditsCall) = with(call) {
    with(args) {
        with(prefs) {
            WhileShown(show) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { onBandBottom(it.boundsInRoot().bottom) }
                        .graphicsLayer {
                            alpha = (1f - collapse() * 2f).coerceIn(0f, 1f) *
                                canvasDeck().coerceIn(0f, 1f)
                        },
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        DefaultDeckCreditsRow(
                            args = args,
                            infoTransition = infoTransition,
                            showRevertCue = showRevertCue(),
                            playerHaze = media.playerHaze,
                            overlayOpen = overlayOpen,
                            scrolls = scrolls,
                            showActions = showActions,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(portraitHeaderHeight),
                        )
                        if (!hideSongStatus) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(portraitOriginHeight),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                PlaybackOriginCaption(
                                    text = playbackOriginText(song, playedBy),
                                    onClick = { if (showActions()) openPlaybackOrigin() },
                                    textAlign = TextAlign.Start,
                                    contentPadding = PaddingValues(top = 2.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The expanded Default player's title/artist row and its like/menu discs,
 * drawn at the head of the bottom deck above the lyrics and controls.
 */
@Composable
internal fun DefaultDeckCreditsRow(
    args: NowPlayingArgs,
    infoTransition: SongInfoTransition,
    showRevertCue: Boolean,
    playerHaze: HazeState,
    overlayOpen: () -> Boolean,
    scrolls: () -> Boolean,
    showActions: () -> Boolean,
    modifier: Modifier = Modifier,
) = with(args) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            SlidingSongInfo(
                song = song,
                transition = infoTransition,
                modifier = Modifier,
            ) { infoSong ->
                val song = infoSong
                var titleOverflowing by remember { mutableStateOf(false) }
                val scrolling = scrolls()
                val artistColor = LocalPlayerAccent.current.copy(alpha = 0.72f)
                Column {
                    MarqueeText(
                        text = song.title,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1f), 4f),
                        ),
                        color = LocalPlayerAccent.current,
                        enabled = scrolling,
                        leading = if (song.isExplicit == true) {
                            { ExplicitBadge(color = artistColor) }
                        } else {
                            null
                        },
                        onOverflowChange = { titleOverflowing = it },
                        modifier = Modifier.opensPage(song.albumId) { if (showActions()) onOpenAlbum(it) },
                    )
                    ArtistCreditsMarquee(
                        text = song.artist,
                        credits = remember(song.artist, song.artists, song.artistId) {
                            artistCredits(song.artist, song.artists, song.artistId)
                        },
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.W500,
                            fontSize = 20.sp,
                            shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1f), 4f),
                        ),
                        color = artistColor,
                        enabled = scrolling,
                        startDelayMillis = if (titleOverflowing) MARQUEE_ARTIST_STAGGER_MS else 0L,
                        onOpenArtist = { id, name -> if (showActions()) onOpenArtist(id, name) },
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        WhileShown(showActions) {
            GlassDiscPair(
                hazeState = playerHaze,
                overlayOpen = overlayOpen,
            ) {
                if (canLike) {
                    val liked = likeStatus == LikeStatus.LIKE
                    CircleGlyph(
                        icon = if (liked) BitChordIcons.HeartFilled else BitChordIcons.Heart,
                        contentDescription = stringResource(
                            if (liked) Res.string.remove_from_liked else Res.string.like,
                        ),
                        onClick = onToggleLike,
                        active = liked,
                        haptic = if (liked) Haptic.ToggleOff else Haptic.ToggleOn,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                CircleGlyph(
                    icon = if (showRevertCue) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.MoreHoriz,
                    contentDescription = stringResource(Res.string.more),
                    onClick = onOpenMenu,
                    haptic = Haptic.Tap,
                    modifier = Modifier.menuAnchor(),
                )
            }
        }
    }
}

/**
 * The upward half of the sleeve's vertical gesture: dragged up, the artwork
 * block pulls the queue in behind it, following the finger the whole way and
 * settling to whichever end it was nearer on release.
 *
 * Downward is deliberately not ours. The sheet the player sits in is what closes
 * when the sleeve is dragged that way, and it can only read a drag it was
 * allowed to see — so a downward crossing of the touch slop is left entirely
 * alone and this returns having consumed nothing at all.
 *
 * Which of the two it is can only be known at the crossing, which is why the
 * decision is made there rather than at the press. A pointer event reaches a
 * child before its parent, so consuming the very event that crossed the slop is
 * enough to keep the sheet out of an upward drag, and letting that one event
 * through is enough to hand it a downward one — the sheet's own slop detector
 * gives up the moment it sees a change already spoken for.
 *
 * @param travel how far the sleeve has to be dragged for the queue to arrive.
 * @param slide the 0..1 the player's whole layout reads off.
 * @param onHold true while the finger owns [slide] and false when it hands it
 *   back; the settling animation is parked in between so the two never write the
 *   same value on alternate frames.
 * @param onSettle the state the release decided on, which that animation then
 *   finishes reaching from wherever the finger left off.
 */
internal suspend fun AwaitPointerEventScope.dragQueueIn(
    down: PointerInputChange,
    travel: Float,
    slide: MutableFloatState,
    onHold: (Boolean) -> Unit,
    onSettle: (Boolean) -> Unit,
) {
    // A block with nowhere to travel — a player not yet measured — would divide
    // by nothing and snap the queue open on the first pixel of movement.
    if (travel < 1f) return

    var pulled = 0f
    val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop ->
        if (overSlop < 0f) {
            pulled = -overSlop
            change.consume()
        }
    }
    if (drag == null || pulled <= 0f) return

    onHold(true)
    val velocity = VelocityTracker()
    velocity.addPointerInputChange(drag)
    slide.floatValue = (pulled / travel).coerceIn(0f, 1f)
    verticalDrag(drag.id) { change ->
        velocity.addPointerInputChange(change)
        pulled -= change.positionChange().y
        slide.floatValue = (pulled / travel).coerceIn(0f, 1f)
        change.consume()
    }

    // A flick decides on its own — it says "open" without asking the finger to
    // travel at all. Anything slower goes to whichever end it got nearer to.
    val flick = -velocity.calculateVelocity().y
    val open = when {
        flick >= QUEUE_FLICK_VELOCITY -> true
        flick <= -QUEUE_FLICK_VELOCITY -> false
        else -> slide.floatValue >= QUEUE_CARRY_FRACTION
    }
    onHold(false)
    onSettle(open)
}

@Composable
internal fun PosterLyricsSlot(
    spotlightLines: List<LyricLine>,
    spotlightSubTracks: List<LyricsSubTrack>,
    displayedLines: List<LyricLine>,
    syncedLyricsEnabled: Boolean,
    hideLyricsPreview: Boolean,
    title: String,
    trackKey: String,
    playhead: LyricPlayhead,
    isPlaying: Boolean,
    lyricsUnavailable: Boolean,
    loadingText: String,
    onOpenLyrics: () -> Unit,
    titleTargetCoords: (() -> androidx.compose.ui.layout.LayoutCoordinates?)?,
    landscape: Boolean,
) {
    if (hideLyricsPreview) return
    val interactiveLyrics by PlayerSettings.posterInteractiveLyrics.collectAsStateWithLifecycle()
    if (interactiveLyrics) {
        PosterLyricSpotlight(
            lines = spotlightLines,
            subTracks = spotlightSubTracks,
            title = title,
            trackKey = trackKey,
            playhead = playhead,
            isPlaying = isPlaying,
            onOpenLyrics = onOpenLyrics,
            titleTargetCoords = titleTargetCoords,
            landscape = landscape,
        )
    } else if (syncedLyricsEnabled && !hideLyricsPreview) {
        PosterPlainLyricsPreview(
            lines = displayedLines,
            trackKey = trackKey,
            playhead = playhead,
            isPlaying = isPlaying,
            lyricsUnavailable = lyricsUnavailable,
            loadingText = loadingText,
            onClick = onOpenLyrics,
            landscape = landscape,
        )
    }
}

@Composable
internal fun rememberSleeveCollapse(
    lyricsOpen: Boolean,
    queueOpen: Boolean,
    queueSlide: MutableFloatState,
): State<Float> {
    val collapse = remember {
        Animatable(if (lyricsOpen || queueOpen) 1f else 0f)
    }
    var prevLyricsOpen by remember { mutableStateOf(lyricsOpen) }
    LaunchedEffect(lyricsOpen, queueOpen) {
        val wasLyricsOpen = prevLyricsOpen
        prevLyricsOpen = lyricsOpen
        val target = if (lyricsOpen || queueOpen) 1f else 0f
        if (queueOpen) {
            // Queue drives the sleeve via queueSlide; park at 1f so Queue -> Lyrics stays seamless.
            collapse.snapTo(1f)
            return@LaunchedEffect
        }
        if (!lyricsOpen && !wasLyricsOpen) {
            // Closing Queue -> Main: queueSlide owns the return animation; park at 0f
            // so handing off at the end of queueSlide never jumps to a trailing animation.
            collapse.snapTo(0f)
            return@LaunchedEffect
        }
        if (lyricsOpen) {
            // If Lyrics opened while Queue was open, mid-open, or mid-close, seed from
            // queueSlide so the sleeve continues smoothly from its current height and
            // clear queueSlide so closing Lyrics later won't hit a stale non-zero slide.
            val seed = queueSlide.floatValue
            if (seed > 0f) {
                collapse.snapTo(seed)
                queueSlide.floatValue = 0f
            }
        }
        if (collapse.value == target) return@LaunchedEffect
        collapse.animateTo(
            targetValue = target,
            animationSpec = tween(
                durationMillis = (QUEUE_TRAVEL_MS * abs(target - collapse.value)).roundToInt(),
                easing = FastOutSlowInEasing,
            ),
        )
    }
    return collapse.asState()
}
