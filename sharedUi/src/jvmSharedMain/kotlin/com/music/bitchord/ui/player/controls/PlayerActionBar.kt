package com.music.bitchord.ui.player.controls

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.isSpecified
import com.music.bitchord.data.model.ArtistCredit
import com.music.bitchord.data.model.CreditSegment
import com.music.bitchord.data.model.creditSegments
import com.music.bitchord.sharedui.resources.*

import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import com.music.bitchord.ui.icons.automirrored.rounded.VolumeDown
import com.music.bitchord.ui.icons.automirrored.rounded.VolumeUp
import com.music.bitchord.ui.icons.rounded.Cast
import com.music.bitchord.ui.icons.rounded.CastConnected
import com.music.bitchord.ui.icons.rounded.DirectionsCar
import com.music.bitchord.ui.icons.rounded.Headphones
import com.music.bitchord.ui.icons.rounded.Tv
import com.music.bitchord.ui.icons.rounded.Watch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.vectorResource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.playback.AutoMixVisualPhase
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.ui.components.LINE_FADE
import com.music.bitchord.ui.components.MenuFrostDark
import com.music.bitchord.ui.components.liveMenuFrost
import com.music.bitchord.ui.graphics.fadingEdges
import com.music.bitchord.ui.extension.ExtensionSlot
import com.rechord.extension.UiSlot
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.BitChordIcons
import dev.chrisbanes.haze.HazeState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.listentogether.PartyMember
import com.music.bitchord.data.settings.TrackAnalysisState
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.SeekbarStyle
import com.music.bitchord.data.model.Song
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import com.music.bitchord.ui.player.RepeatModes
import com.music.bitchord.ui.player.uptimeMillis

/**
 * How long the shuffle glyph ignores further taps after one lands.
 *
 * Toggling shuffle replaces the upcoming stretch of the live queue. A second
 * tap while that command is crossing the session boundary could otherwise ask
 * to undo work that has not landed yet. One tap is all a toggle can usefully
 * mean in that window, so the rest are dropped rather than queued behind it.
 */
private const val SHUFFLE_TAP_WINDOW_MS = 400L
/**
 * The same gate for AutoPlay, held longer because its work is heavier: the
 * toggle crosses to the playback service, tears down the in-flight suggestion
 * load, and then either strips AutoPlay's tracks out of the queue or goes back
 * to the network for a fresh set of them.
 */
private const val AUTOPLAY_TAP_WINDOW_MS = 700L

/**
 * Lyrics, the capsule, and the queue — the row both layouts end on.
 *
 * The capsule swaps: output normally, the three playback modes while
 * the queue is up, since that is when they are what you are about to reach for.
 * It stays centred between the two glyphs either way.
 */
@Composable
internal fun PlayerActionRow(
    lyricsOpen: Boolean,
    queueOpen: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    autoplayEnabled: Boolean,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onOpenOutput: () -> Unit,
    showModesInActionRow: Boolean = true,
    compactToFit: Boolean = false,
) {
    // Just the output glyph in the middle.
    val showModes = queueOpen && showModesInActionRow
    val compact = !showModes
    ExtensionSlot(UiSlot.PLAYER_ACTIONS) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val segmentWidth = if (compactToFit) {
                ((maxWidth - BOTTOM_ACTION_SIZE * 2 - 2.dp) / 3)
                    .coerceIn(BOTTOM_ACTION_SIZE, PILL_SEGMENT_WIDTH)
            } else {
                PILL_SEGMENT_WIDTH
            }
            // Sized for the wider of the two capsules — the three-up one — whether
            // that or the output one is up, so the lyrics and queue glyphs
            // hold still as they swap. A lone output glyph is spaced as though the
            // two-up capsule held it — closer in, without crowding — and they part
            // again as the queue opens to make room.
            val edgeInset = ((maxWidth - BOTTOM_ACTION_SIZE * 2 - pillWidth(3, segmentWidth)) / 4).coerceAtLeast(0.dp)
            val compactInset = ((maxWidth - BOTTOM_ACTION_SIZE * 2 - pillWidth(2, segmentWidth)) / 4).coerceAtLeast(0.dp)
            val closeIn = compactInset - edgeInset
            // Held as State and read only in the glyphs' placement, so the slide
            // re-places two glyphs a frame rather than recomposing and remeasuring
            // the row — the capsule's own animation included — on every one.
            val compactness = animateFloatAsState(
                targetValue = if (compact) 1f else 0f,
                // In step with the capsule's own width change.
                animationSpec = tween(220),
                label = "actionRowCompact",
            )
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = edgeInset),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset((closeIn.toPx() * compactness.value).roundToInt(), 0) },
                ) {
                    BottomGlyph(
                        icon = BitChordIcons.LyricsQuote,
                        contentDescription = stringResource(if (lyricsOpen) Res.string.close_lyrics else Res.string.open_lyrics),
                        // Lyrics and the queue are two things to show in one place, so
                        // opening either closes the other; lit to say which is up.
                        onClick = onToggleLyrics,
                        highlighted = lyricsOpen,
                    )
                }
                AnimatedContent(
                    targetState = showModes,
                    transitionSpec = {
                        (fadeIn(tween(180, delayMillis = 140)) togetherWith fadeOut(tween(140)))
                            // Unclipped: the capsule's own rounded ends are what
                            // the eye follows through the width change, and the
                            // default clip cuts them square while it happens.
                            .using(SizeTransform(clip = false) { _, _ -> tween(220) })
                    },
                    label = "playerBottomPill",
                ) { showQueueModes ->
                    if (showQueueModes) {
                        // Spaced the same as the output capsule, so the two
                        // read as one control growing a segment.
                        PlayerQueueModes(
                            shuffleEnabled, repeatMode, autoplayEnabled,
                            onToggleShuffle, onCycleRepeat, onToggleAutoplay,
                            segmentWidth = segmentWidth,
                        )
                    } else {
                        val output = rememberOutputGlyph()
                        BottomGlyph(
                            icon = output.icon,
                            iconSize = output.size * (BOTTOM_ICON_SIZE / PILL_OUTPUT_SIZE),
                            contentDescription = stringResource(Res.string.audio_output),
                            onClick = onOpenOutput,
                        )
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .offset { IntOffset(-(closeIn.toPx() * compactness.value).roundToInt(), 0) },
                ) {
                    BottomGlyph(
                        icon = BitChordIcons.Queue,
                        contentDescription = stringResource(Res.string.up_next),
                        onClick = onToggleQueue,
                        highlighted = queueOpen,
                        haptic = if (queueOpen) Haptic.Tap else Haptic.Expand,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerQueueModes(
    shuffleEnabled: Boolean,
    repeatMode: Int,
    autoplayEnabled: Boolean,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    segmentWidth: Dp = PILL_SEGMENT_WIDTH,
) {
    Pill {
        PillSegment(
            width = segmentWidth,
            icon = BitChordIcons.Shuffle,
            contentDescription = stringResource(
                if (shuffleEnabled) Res.string.shuffle_on else Res.string.shuffle_off,
            ),
            onClick = onToggleShuffle,
            highlighted = shuffleEnabled,
            haptic = if (shuffleEnabled) Haptic.ToggleOff else Haptic.ToggleOn,
            tapWindowMs = SHUFFLE_TAP_WINDOW_MS,
        )
        PillDivider()
        PillSegment(
            width = segmentWidth,
            icon = if (repeatMode == RepeatModes.ONE) null else BitChordIcons.Repeat,
            label = if (repeatMode == RepeatModes.ONE) "1" else null,
            contentDescription = when (repeatMode) {
                RepeatModes.ONE -> stringResource(Res.string.repeat_one)
                RepeatModes.ALL -> stringResource(Res.string.repeat_all)
                else -> stringResource(Res.string.repeat_off)
            },
            onClick = onCycleRepeat,
            highlighted = repeatMode != RepeatModes.OFF,
            // Three states, so the buzz tracks the edges of the
            // cycle: leaving off rises, returning to off falls,
            // and the step between the two repeat modes is just
            // a selection.
            haptic = when (repeatMode) {
                RepeatModes.OFF -> Haptic.ToggleOn
                RepeatModes.ONE -> Haptic.ToggleOff
                else -> Haptic.Select
            },
        )
        PillDivider()
        PillSegment(
            width = segmentWidth,
            icon = BitChordIcons.Infinity,
            contentDescription = stringResource(
                if (autoplayEnabled) Res.string.autoplay_on else Res.string.autoplay_off,
            ),
            onClick = onToggleAutoplay,
            highlighted = autoplayEnabled,
            haptic = if (autoplayEnabled) Haptic.ToggleOff else Haptic.ToggleOn,
            tapWindowMs = AUTOPLAY_TAP_WINDOW_MS,
        )
    }
}

private val BOTTOM_ACTION_SIZE = 44.dp

/** What the lyrics and queue glyphs are drawn at inside [BOTTOM_ACTION_SIZE]. */
private val BOTTOM_ICON_SIZE = 26.dp

/**
 * The lit lyrics/queue tile, measured off Apple Music's: the glyph fills about
 * three quarters of it, its corners about a fifth, and it is the tint at a
 * little over half strength so the artwork still colours it.
 */
private val BOTTOM_ACTIVE_TILE_SIZE = 35.dp
private val BOTTOM_ACTIVE_TILE_CORNER = 7.dp
private const val BOTTOM_ACTIVE_TILE_ALPHA = 0.62f

/** Width of each playback-mode segment in the queue capsule. */
private val PILL_SEGMENT_WIDTH = 64.dp

/**
 * Optical sizes, not equal ones.
 *
 * Headphones is the reference for the output glyph's apparent size. Every other
 * output glyph is fitted to the box Headphones fills at that size — 75% of it
 * tall, at most 85% wide — either in its own drawable or by
 * [PILL_OUTPUT_WIDE_SIZE] / [PILL_OUTPUT_TALL_SIZE] for the Material ones.
 */
internal val PILL_OUTPUT_SIZE = 23.dp

/** Cast and Tv run 92% of their box wide; at 23dp they read bigger than the rest. */
internal val PILL_OUTPUT_WIDE_SIZE = 21.dp

/** Watch is drawn the full height of its box. */
internal val PILL_OUTPUT_TALL_SIZE = 17.dp

/**
 * The earphones are half again as wide as they are tall, so at 23dp the width
 * limit leaves them little over half their box tall, well short of the glyphs
 * either side. Past that limit on purpose: the pair is mostly air, and reads no
 * wider than its neighbours do.
 */
internal val PILL_OUTPUT_BUDS_SIZE = 29.dp

/** What a segment's glyph is drawn at when it has no optical quirk to correct. */
private val PILL_ICON_SIZE = 24.dp

/** How wide a capsule of [segments] comes out, dividers included. */
private fun pillWidth(segments: Int, segmentWidth: Dp = PILL_SEGMENT_WIDTH): Dp =
    segmentWidth * segments + 1.dp * (segments - 1)

/**
 * A row of controls joined into one capsule.
 *
 * The join is a hairline rather than a gap, which is what makes several
 * controls read as a single object — the shape the player uses for a set of
 * choices that all answer the same question. There are two: where the sound is
 * going, and how the queue is played.
 */
@Composable
private fun Pill(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .height(BOTTOM_ACTION_SIZE)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun PillDivider() {
    Box(
        Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(Color.White.copy(alpha = 0.20f)),
    )
}

/**
 * One control inside a [Pill] — [BottomGlyph]'s twin, squared off.
 *
 * Same behaviour down to the tap window, and deliberately not the same
 * composable: a glyph's highlight is a circle sized to itself, and a segment's
 * has to fill its share of the capsule edge to edge or the join stops reading
 * as one.
 */
@Composable
private fun PillSegment(
    contentDescription: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    iconSize: Dp = PILL_ICON_SIZE,
    label: String? = null,
    trailingLabel: String? = null,
    highlighted: Boolean = false,
    haptic: Haptic = Haptic.Tap,
    loading: Boolean = false,
    /** See [BottomGlyph], where the same window means the same thing. */
    tapWindowMs: Long = 0L,
    /** Per-segment icon-size override. */
    width: Dp = PILL_SEGMENT_WIDTH,
    /** See [BottomGlyph], where the same flag means the same thing. */
    vibrant: Boolean = false,
) {
    val haptics = rememberHaptics()
    val lastTap = remember { mutableLongStateOf(-tapWindowMs) }
    val chrome = LocalPlayerChrome.current
    Box(
        modifier = Modifier
            .width(width)
            .height(BOTTOM_ACTION_SIZE)
            // Round the highlight and both fades, not inside them — see [CircleGlyph].
            // Keep glyph color independent of the background blend.
            .background(if (highlighted) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !loading,
            ) {
                val now = uptimeMillis()
                if (now - lastTap.longValue >= tapWindowMs) {
                    lastTap.longValue = now
                    haptics.play(haptic)
                    onClick()
                }
            }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        val tint = if (vibrant && chrome) {
            VibrantChromeInk
        } else {
            when {
                !highlighted -> LocalPlayerAccent.current.copy(alpha = 0.75f)
                chrome -> LocalPlayerAccent.current.copy(alpha = CHROME_FULL_ALPHA)
                else -> LocalPlayerAccent.current
            }
        }
        Crossfade(
            targetState = loading,
            modifier = Modifier,
            animationSpec = tween(durationMillis = 200),
            label = "pillSegmentLoading",
        ) { isLoading ->
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(17.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
            } else if (icon != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The size travels with the icon, so the outgoing glyph
                    // fades at its own size rather than the incoming one's.
                    Crossfade(
                        targetState = icon to iconSize,
                        animationSpec = tween(durationMillis = 200),
                        label = "pillSegmentIcon",
                    ) { (currentIcon, currentSize) ->
                        Icon(
                            imageVector = currentIcon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(currentSize),
                        )
                    }
                    if (trailingLabel != null) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = trailingLabel,
                            color = tint,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            } else if (label != null) {
                Text(
                    text = label,
                    color = tint,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun BottomGlyph(
    icon: ImageVector?,
    contentDescription: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    haptic: Haptic = Haptic.Tap,
    label: String? = null,
    iconSize: Dp = BOTTOM_ICON_SIZE,
    /**
     * Shortest gap between taps that both reach [onClick]. A tap inside the
     * window of the last one is dropped whole — haptic included, so a swallowed
     * tap doesn't buzz as though something happened. The default lets every tap
     * through: only the glyphs whose work is too heavy to repeat at finger speed
     * ask for a window.
     */
    tapWindowMs: Long = 0L,
    /** Dodged rather than added, for the bottom row's glyphs — see [vibrantChrome]. */
    vibrant: Boolean = false,
) {
    val haptics = rememberHaptics()
    // Read only from the click handler, never during composition, so writing it
    // costs no recomposition. Starts a full window in the past so the first tap
    // is never the one that gets swallowed.
    val lastTap = remember { mutableLongStateOf(-tapWindowMs) }
    val tileColor = LocalPlayerAccent.current.copy(alpha = BOTTOM_ACTIVE_TILE_ALPHA)
    val tileChrome = LocalPlayerChrome.current
    Box(
        modifier = Modifier
            .size(BOTTOM_ACTION_SIZE)
            // Lit, Apple's way: a rounded tile with the glyph cut out of it, the
            // artwork showing through. The glyph is drawn first and the tile over
            // it with SrcOut, which keeps the tile only where the glyph is not.
            // Offscreen only while lit, so an unlit glyph costs no extra layer.
            // The blend's own layer serves as that offscreen when it is on.
            .then(
                if (highlighted) {
                    (
                        if (tileChrome) {
                            Modifier.additiveChrome(true)
                        } else {
                            Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        }
                    )
                        .drawWithContent {
                            drawContent()
                            val side = BOTTOM_ACTIVE_TILE_SIZE.toPx()
                            val corner = BOTTOM_ACTIVE_TILE_CORNER.toPx()
                            drawRoundRect(
                                color = tileColor,
                                topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f),
                                size = Size(side, side),
                                cornerRadius = CornerRadius(corner, corner),
                                blendMode = BlendMode.SrcOut,
                            )
                        }
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                val now = uptimeMillis()
                if (now - lastTap.longValue >= tapWindowMs) {
                    lastTap.longValue = now
                    haptics.play(haptic)
                    onClick()
                }
            }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        // Not while lit: the tile's cut-out needs the glyph drawn plainly in the
        // layer above, which is blended as a whole.
        val chrome = LocalPlayerChrome.current && !highlighted
        val tint = if (vibrant && chrome) {
            VibrantChromeInk
        } else {
            LocalPlayerAccent.current.copy(alpha = if (highlighted) 1f else 0.75f)
        }
        // The same animated artwork ink as transport; no blend that turns
        // bright background regions into white glyphs.
        val glyphChrome = Modifier
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconSize).then(glyphChrome),
            )
        } else if (label != null) {
            Text(
                text = label,
                color = tint,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                modifier = glyphChrome,
            )
        }
    }
}
