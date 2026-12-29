package com.music.bitchord.ui.player.lyrics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.runtime.key
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.LineBreak
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.data.LocaleTags
import com.music.bitchord.data.lyrics.CharGrowth
import com.music.bitchord.data.lyrics.isGeniusSectionHeader
import com.music.bitchord.data.lyrics.GrowingWord
import com.music.bitchord.data.lyrics.LyricAlignment
import com.music.bitchord.data.settings.LyricsStyle
import com.music.bitchord.data.lyrics.LyricWord
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.lyrics.translationLanguageName
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.Haptics
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.rememberIsForeground
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.music.bitchord.ui.player.PlayerPlatform
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.controls.LocalPlayerAccent
import com.music.bitchord.ui.player.layouts.poster.PosterExpressiveLyrics
import com.music.bitchord.ui.player.layouts.poster.PosterExpressiveTitle
import com.music.bitchord.ui.player.layouts.poster.posterPrepareLines
import com.music.bitchord.ui.player.renderEffectBlurSupported

/**
 * The current lyric, one line, directly above the scrubber — or the line
 * saying why there isn't one.
 */
/**
 * Multi-line plain synced lyrics window for the Poster layout when interactive
 * lyrics are disabled, filling the Poster lyrics space cleanly while leaving
 * the expressive animated [PosterLyricSpotlight] for when interactive lyrics
 * are enabled.
 */
@Composable
internal fun PosterPlainLyricsPreview(
    lines: List<LyricLine>,
    trackKey: String,
    playhead: LyricPlayhead,
    isPlaying: Boolean,
    lyricsUnavailable: Boolean,
    loadingText: String,
    onClick: () -> Unit,
    landscape: Boolean = false,
) {
    val nonGap = remember(lines) { lines.filterNot { it.isGap || it.text.isBlank() } }
    val isSynced = remember(nonGap) { nonGap.any { it.timeMs > 0L } }
    if (nonGap.isEmpty() || !isSynced) {
        if (nonGap.isEmpty()) {
            CurrentLyricStrip(
                lines = lines,
                trackKey = trackKey,
                playhead = playhead,
                isPlaying = isPlaying,
                lyricsUnavailable = lyricsUnavailable,
                loadingText = loadingText,
                onClick = onClick,
                verticalNudge = 0.dp,
            )
            return
        }
        val previewLines = remember(nonGap, landscape) { nonGap.take(if (landscape) 5 else 4) }
        val accent = LocalPlayerAccent.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 10.dp else 8.dp),
        ) {
            previewLines.forEachIndexed { idx, line ->
                Text(
                    text = line.text,
                    color = accent.copy(alpha = if (idx == 0) 0.90f else (0.58f - idx * 0.08f).coerceAtLeast(0.28f)),
                    style = if (landscape) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }
    val activeIdx by remember(nonGap, playhead) {
        derivedStateOf { nonGap.indexOfLast { it.timeMs <= playhead.positionMs } }
    }
    val anchor = activeIdx.coerceAtLeast(0)
    val accent = LocalPlayerAccent.current
    val rtl = isRtl(nonGap[anchor].text)
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 2.dp),
        ) {
            val boundedHeight = maxHeight != androidx.compose.ui.unit.Dp.Infinity
            val compact = boundedHeight && maxHeight < 110.dp
            val maxCount = when {
                !boundedHeight -> if (landscape) 4 else 4
                maxHeight < 92.dp -> 2
                maxHeight < 148.dp -> 3
                maxHeight < 210.dp -> 4
                else -> 5
            }
            val startIdx = if (activeIdx > 0 && maxCount >= 3) anchor - 1 else anchor
            val endIdx = (startIdx + maxCount).coerceAtMost(nonGap.size)
            val lineStyle = if (landscape && !compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
            val spacing = if (compact) 4.dp else if (landscape) 10.dp else 8.dp
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                for (i in startIdx until endIdx) {
                    val isCurrent = i == activeIdx
                    val alpha = when {
                        isCurrent -> 0.96f
                        activeIdx < 0 -> when (i - startIdx) {
                            0 -> 0.56f
                            1 -> 0.40f
                            else -> 0.28f
                        }
                        i < activeIdx -> 0.34f
                        else -> when (i - activeIdx) {
                            1 -> 0.56f
                            2 -> 0.40f
                            else -> 0.28f
                        }
                    }
                    Text(
                        text = nonGap[i].text,
                        color = accent.copy(alpha = alpha),
                        style = lineStyle,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = if (isCurrent && !compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CurrentLyricStrip(
    lines: List<LyricLine>,
    trackKey: String,
    playhead: LyricPlayhead,
    isPlaying: Boolean,
    lyricsUnavailable: Boolean,
    loadingText: String,
    onClick: () -> Unit,
    verticalNudge: Dp = 6.dp,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // The slider's touch target reaches ~13dp above the drawn bar, so
            // the strip reads as further off it than it is. Nudged down into
            // that dead space, the same way the timestamps below are pulled
            // back up into it.
            .offset(y = verticalNudge),
    ) {
        if (lines.isNotEmpty()) {
            CurrentLyricLine(
                lines = lines,
                trackKey = trackKey,
                playhead = playhead,
                isPlaying = isPlaying,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (lyricsUnavailable) {
            LyricsUnavailableLine(
                trackKey = trackKey,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.CenterStart),
            )
        } else {
            LyricsLoadingLine(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.CenterStart),
            )
        }
    }
}

internal fun AnimatedContentTransitionScope<*>.lyricHandoff(reduced: Boolean, travel: Float): ContentTransform {
    if (reduced) return (fadeIn(snap()) togetherWith fadeOut(snap()))
        .using(SizeTransform(clip = false) { _, _ -> snap() })
    val motion = tween<IntOffset>(durationMillis = 310, easing = LYRIC_EASING)
    val enter = slideInVertically(motion) { (it * travel).roundToInt() } +
        fadeIn(tween(durationMillis = 205, delayMillis = 90, easing = LYRIC_EASING))
    val exit = slideOutVertically(motion) { -(it * travel).roundToInt() } +
        fadeOut(tween(140, easing = LYRIC_EASING))
    return (enter togetherWith exit).using(SizeTransform(clip = false) { _, _ -> snap() })
}

internal fun posterMaxBaseSp(widthDp: Float, heightDp: Float, @Suppress("UNUSED_PARAMETER") landscape: Boolean): Float {
    val minBaseSp = if (heightDp < 100f) 14f else 22f
    val widthCeiling = widthDp * 0.34f
    val heightCeiling = heightDp * 0.68f
    return minOf(widthCeiling, heightCeiling).coerceIn(minBaseSp, 116f)
}

@Composable
internal fun PosterLyricSpotlight(
    lines: List<LyricLine>,
    title: String,
    trackKey: String,
    playhead: LyricPlayhead,
    isPlaying: Boolean,
    onOpenLyrics: () -> Unit,
    subTracks: List<LyricsSubTrack> = emptyList(),
    titleTargetCoords: (() -> androidx.compose.ui.layout.LayoutCoordinates?)? = null,
    landscape: Boolean = false,
    clickable: Boolean = true,
) {
    val clock = rememberLyricClock(trackKey, playhead, isPlaying)
    val entries = remember(lines, subTracks) {
        posterPrepareLines(lines, subTracks)
    }
    val timed = remember(entries) {
        entries.any { it.line.timeMs > 0L || it.line.isWordSynced || it.line.sungUntilMs != null }
    }
    val hasLyrics = entries.isNotEmpty()
    val reduceMotion by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val reduceBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()

    val found = remember(trackKey) { Animatable(if (hasLyrics) 1f else 0f) }
    LaunchedEffect(hasLyrics, reduceMotion) {
        if (reduceMotion) {
            found.snapTo(if (hasLyrics) 1f else 0f)
        } else {
            found.animateTo(
                if (hasLyrics) 1f else 0f,
                tween(820, easing = CubicBezierEasing(0.3f, 0f, 0.1f, 1f)),
            )
        }
    }
    val titleShown by remember { derivedStateOf { found.value < 0.999f } }
    val fontFamily = MaterialTheme.typography.headlineLarge.fontFamily
    val ink = lerp(LocalPlayerAccent.current, Color.White, 0.66f)
    var boxCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onGloballyPositioned { boxCoords = it }
            .then(
                if (clickable) {
                    Modifier.clickable(onClickLabel = stringResource(Res.string.open_lyrics), onClick = onOpenLyrics)
                } else {
                    Modifier
                },
            )
            .padding(top = 4.dp, bottom = 8.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        val stageHeight = maxHeight
        if (constraints.maxWidth <= 0 || constraints.maxHeight <= 0) return@BoxWithConstraints
        val baseSize = posterMaxBaseSp(maxWidth.value, maxHeight.value, landscape).sp

        if (hasLyrics) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val f = found.value
                        if (f < 0.999f) alpha = ((f - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    },
            ) {
                if (timed) {
                    PosterExpressiveLyrics(
                        entries = entries,
                        clock = clock,
                        color = ink,
                        fontFamily = fontFamily,
                        baseSize = baseSize,
                        reduceMotion = reduceMotion,
                        reduceBlur = reduceBlur,
                        verticalCenter = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    PosterExpressiveTitle(
                        text = entries.first().line.text,
                        baseSize = baseSize,
                        color = ink,
                        fontFamily = fontFamily,
                        reduceMotion = reduceMotion,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (titleShown) {
            val targetTitleSizeSp = MaterialTheme.typography.headlineSmall.fontSize.value
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val f = found.value
                        val from = boxCoords?.takeIf { it.isAttached }
                        val to = titleTargetCoords?.invoke()?.takeIf { it.isAttached }
                        if (from != null && to != null) {
                            val delta = from.localPositionOf(to, Offset.Zero)
                            translationX = delta.x * f
                            translationY = delta.y * f
                        } else {
                            translationY = f * (stageHeight.toPx() - 24.dp.toPx()).coerceAtLeast(0f)
                        }
                        val targetScale = (targetTitleSizeSp / baseSize.value).coerceIn(0.22f, 1.35f)
                        val s = 1f + (targetScale - 1f) * f
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0f, 0f)
                        alpha = 1f - ((f - 0.6f) / 0.35f).coerceIn(0f, 1f)
                    },
            ) {
                PosterExpressiveTitle(
                    text = title,
                    baseSize = baseSize,
                    color = ink,
                    fontFamily = fontFamily,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

internal data class PosterWordWindow(val enter: Long, val exit: Long?)

@Composable
fun LyricsStyleSample(style: LyricsStyle, modifier: Modifier = Modifier) {
    val text = stringResource(Res.string.lyrics_style_sample)
    val line = remember(text) {
        val tokens = text.split(' ').filter { it.isNotEmpty() }
        LyricLine(
            timeMs = 0L,
            text = text,
            words = tokens.mapIndexed { i, token ->
                LyricWord(i * 530L, (i + 1) * 530L + if (i == tokens.lastIndex) 750L else 0L, token)
            },
        )
    }
    val clock = remember { mutableLongStateOf(0L) }
    val host = PlayerPlatform.host
    val reduceAnimation by host.settings.reduceAnimation.collectAsStateWithLifecycle()
    val reduceBlur by host.settings.reduceDynamicBlur.collectAsStateWithLifecycle()
    LaunchedEffect(line, style, reduceAnimation) {
        if (reduceAnimation) {
            clock.longValue = line.endMs
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            clock.longValue = ((now - start) / 1_000_000L) % (line.endMs + 900L)
        }
    }
    Box(
        modifier.height(88.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        PresetLyricLine(
            line, clock, style, MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            maxLines = 2, styled = null, color = MaterialTheme.colorScheme.onSurface,
            effects = !reduceAnimation, blur = !reduceBlur,
        )
    }
}

@Composable
private fun PresetLyricLine(
    line: LyricLine,
    clock: MutableLongState,
    style: LyricsStyle,
    type: TextStyle,
    maxLines: Int,
    styled: AnnotatedString?,
    color: Color,
    effects: Boolean,
    blur: Boolean,
    liftWords: Boolean = true,
) {
    val spec = lyricsStyleVisualSpec(
        style = style,
        subtle = false,
        effects = effects,
        blur = blur && renderEffectBlurSupported,
        legacyBlurGlow = true,
    )
    SweptLyricLine(
        line = line,
        clock = clock,
        style = voiceStyle(type, line.text, false, false),
        dimAlpha = if (style == LyricsStyle.DEFAULT) 0.46f else 0.34f,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        styledText = styled,
        color = color,
        rise = liftWords && spec.rise,
        feather = spec.feather,
        shimmer = spec.shimmer,
        glowAlpha = spec.heldGlowAlpha,
        continuousGlowAlpha = spec.continuousGlowAlpha,
        glowRadius = spec.glowRadiusDp.dp,
        glowRoom = if (spec.continuousGlowAlpha > 0.01f || spec.heldGlowAlpha > 0.01f) GLOW_ROOM else 0.dp,
        glowLayerOutset = GLOW_ROOM,
        riseAmount = spec.riseAmountDp.dp,
        wordPopScale = spec.wordPopScale,
    )
}

/**
 * What [LyricsPanel] draws under each line, and how far it has opened.
 *
 * One clock for the whole panel rather than an animation per row: a long song
 * is a hundred rows, and each would otherwise start, run and stop its own
 * Animatable on every toggle. [progress] is only ever read in layout and draw
 * (see [revealBelow]), so opening it costs a relayout of the rows on screen
 * and not one recomposition.
 */
internal class SubLyricsReveal(
    val progress: State<Float>,
    track: State<LyricsSubTrack?>,
) {
    /** Held through the collapse, so the words fold away rather than vanish. */
    val track: LyricsSubTrack? by track
}

@Composable
internal fun rememberSubLyricsReveal(target: LyricsSubTrack?, trackKey: String): SubLyricsReveal {
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    // Keyed to the track: a new song arrives with nothing under it, and must
    // not fold the last song's translation away over its own opening lines.
    val shown = remember(trackKey) { mutableStateOf(target) }
    val progress = remember(trackKey) { Animatable(if (target != null) 1f else 0f) }
    LaunchedEffect(target?.lines, trackKey, reduceAnimation) {
        if (reduceAnimation) {
            shown.value = target
            progress.snapTo(if (target != null) 1f else 0f)
            return@LaunchedEffect
        }
        // Switching one script out for another in the same slot closes the old
        // copy before opening the replacement.
        if (shown.value != null && shown.value?.lines !== target?.lines && progress.value > 0f) {
            progress.animateTo(0f, tween(SUB_LYRIC_CLOSE_MS, easing = FastOutSlowInEasing))
        }
        if (target != null) {
            shown.value = target
            progress.animateTo(1f, tween(SUB_LYRIC_OPEN_MS, easing = LYRIC_EASING))
        } else {
            shown.value = null
        }
    }
    return remember(trackKey) { SubLyricsReveal(progress.asState(), shown) }
}

/**
 * Opens downward out of the line above: the height grows from nothing while
 * the words slide down from behind the original and fade up. Both read
 * [progress] outside composition, so only layout and draw run per frame.
 */
internal fun Modifier.revealBelow(progress: State<Float>): Modifier = this
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val open = progress.value
        val height = (placeable.height * open).roundToInt()
        layout(placeable.width, height) {
            placeable.placeWithLayer(0, 0) {
                translationY = -placeable.height * (1f - open) * 0.6f
                alpha = open * open
            }
        }
    }

/**
 * Opens the answering voice under its lead as [progress] runs from 0 to 1.
 *
 * The room it takes opens with it, so the rows below make way rather than
 * jump; the words fade in a little ahead of the room being made, and rise the
 * last few pixels into place from a hair smaller — the same small arrival
 * am-lyrics gives its backing line. Scaled from the edge the line is written
 * from, so a right-hand duet line grows out of its own margin.
 *
 * Nothing is drawn at all once it is closed: the layer is at zero alpha, and
 * the sweep inside it is never asked for a frame.
 */
internal fun Modifier.revealBacking(progress: State<Float>, alignEnd: Boolean): Modifier = this
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val open = progress.value
        val rise = BACKING_RISE.toPx()
        layout(placeable.width, (placeable.height * open).roundToInt()) {
            placeable.placeWithLayer(0, 0) {
                alpha = (open * BACKING_FADE_LEAD).coerceAtMost(1f)
                translationY = rise * (1f - open)
                val grow = BACKING_REST_SCALE + (1f - BACKING_REST_SCALE) * open
                scaleX = grow
                scaleY = grow
                transformOrigin = TransformOrigin(if (alignEnd) 1f else 0f, 0f)
            }
        }
    }

/** The single lyric line above the player controls. */
@Composable
internal fun CurrentLyricLine(
    lines: List<LyricLine>,
    trackKey: Any,
    playhead: LyricPlayhead,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSynced = remember(lines) { lines.any { it.timeMs > 0L } }
    // One line box whatever the script: left to the font, a Devanagari or
    // Gurmukhi line is taller than a Latin one and the credits and artwork
    // above this strip shift up and down as lines change language.
    val lyricsStyle by PlayerSettings.lyricsStyle.collectAsStateWithLifecycle()
    val lessBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val stripStyle = MaterialTheme.typography.titleMedium.copy(
        shadow = Shadow(Color.Black.copy(alpha = 0.40f), Offset(0f, 1f), 5f),
        lineHeight = STRIP_LINE_HEIGHT,
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    )
    if (!isSynced) {
        Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClick)
                    .padding(vertical = 4.dp),
            ) {
                Icon(
                    imageVector = BitChordIcons.Instrumental,
                    contentDescription = null,
                    tint = LocalPlayerAccent.current,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(Res.string.open_lyrics),
                    style = stripStyle,
                    color = LocalPlayerAccent.current,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = BitChordIcons.ChevronRight,
                    contentDescription = null,
                    tint = LocalPlayerAccent.current.copy(alpha = 0.5f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        return
    }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val chevronReservePx = with(density) { (6.dp + 14.dp).roundToPx() }
        val availableTextWidthPx = (constraints.maxWidth - chevronReservePx).coerceAtLeast(1)
        val stripLines = remember(lines, availableTextWidthPx, stripStyle, textMeasurer) {
            if (availableTextWidthPx <= 1) {
                lines
            } else {
                buildList(lines.size) {
                    for (i in lines.indices) {
                        val line = lines[i]
                        if (line.isGap) {
                            add(line)
                            continue
                        }
                        val styleForLine = voiceStyle(stripStyle, line.text, alignEnd = false, laneLocked = false)
                        val measured = textMeasurer.measure(
                            text = line.text,
                            style = styleForLine,
                            constraints = Constraints(maxWidth = availableTextWidthPx),
                        )
                        if (measured.lineCount <= 1) {
                            add(line)
                        } else {
                            val ranges = (0 until measured.lineCount).map { lineIdx ->
                                measured.getLineStart(lineIdx) until measured.getLineEnd(lineIdx, visibleEnd = true)
                            }
                            addAll(splitLyricLineByCharRanges(line, lines.getOrNull(i + 1)?.timeMs, ranges))
                        }
                    }
                }
            }
        }
        val hasSplitLines = stripLines.size > lines.size
        val hasWordTiming = remember(stripLines) { stripLines.any { it.isWordSynced || it.sungUntilMs != null } }
        val isGapNow by remember(stripLines, playhead) {
            derivedStateOf {
                val idx = stripLines.indexOfLast { it.timeMs <= playhead.positionMs }
                val line = stripLines.getOrNull(idx)
                line == null || line.isGap
            }
        }
        val clockActive = hasWordTiming || isGapNow || hasSplitLines
        val clock = rememberLyricClock(trackKey, playhead, isPlaying, active = clockActive)

        val index by remember(stripLines, clock, playhead, clockActive) {
            derivedStateOf {
                val nowMs = if (clockActive) clock.longValue else playhead.positionMs
                stripLines.indexOfLast { it.timeMs <= nowMs }
            }
        }
        val current = stripLines.getOrNull(index)
        // Before the first line, and through instrumental breaks, show the progressive 3-dot cue.
        val instrumental = current == null || current.isGap
        val gapStartMs = current?.timeMs ?: 0L
        val gapUntilMs = remember(stripLines, index, instrumental, gapStartMs) {
            if (!instrumental) {
                gapStartMs + 1L
            } else {
                val searchFrom = (index + 1).coerceAtLeast(0)
                var nextSung: Long? = null
                for (i in searchFrom until stripLines.size) {
                    if (!stripLines[i].isGap) {
                        nextSung = stripLines[i].timeMs
                        break
                    }
                }
                nextSung ?: stripLines.getOrNull(searchFrom)?.timeMs ?: (gapStartMs + 4_000L)
            }
        }
        val currentGapStart by rememberUpdatedState(gapStartMs)
        val currentGapUntil by rememberUpdatedState(gapUntilMs)
        val currentInstrumental by rememberUpdatedState(instrumental)
        val instrumentalLabel = stringResource(Res.string.instrumental)
        val text = if (instrumental) "" else current.text

        val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
        val lyricsBlur by PlayerSettings.lyricsBlur.collectAsStateWithLifecycle()
        val stripSpec = lyricsStyleVisualSpec(
            style = lyricsStyle,
            subtle = true,
            effects = !reduceAnimation,
            blur = !lessBlur && renderEffectBlurSupported,
            legacyBlurGlow = lyricsBlur,
        )
        val glow by animateFloatAsState(
            targetValue = stripSpec.heldGlowAlpha,
            animationSpec = tween(durationMillis = 420),
            label = "stripLyricGlow",
        )
        val continuousGlow by animateFloatAsState(
            targetValue = stripSpec.continuousGlowAlpha,
            animationSpec = tween(durationMillis = 360),
            label = "stripLyricContinuousGlow",
        )

        val ambientRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val stripRtl = if (instrumental) ambientRtl else isRtl(text)
        val stripHeight = with(density) { STRIP_LINE_HEIGHT.toDp() }
        val accent = LocalPlayerAccent.current

        CompositionLocalProvider(LocalLayoutDirection provides if (stripRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterStart,
        ) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        modifier = Modifier
            .then(if (glow > 0.01f || continuousGlow > 0.01f || stripSpec.rise) Modifier else Modifier.clip(RoundedCornerShape(8.dp)))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        key(clock) {
            AnimatedContent(
                targetState = if (instrumental) Triple(-1, null, "") else Triple(index, current, text),
                transitionSpec = { lyricHandoff(reduceAnimation, travel = 0.55f) },
                label = "currentLyricTransition",
                modifier = Modifier.weight(1f, fill = false),
            ) { (itemIndex, lineItem, lineText) ->
                val itemInstrumental = lineItem == null || lineItem.isGap
                val swept = lineItem?.takeIf { !itemInstrumental && it.isWordSynced }
                if (itemInstrumental) {
                    Box(
                        modifier = Modifier
                            .height(stripHeight)
                            .width(STRIP_GAP_DOT_SIZE * GAP_DOTS + STRIP_GAP_DOT_GAP * (GAP_DOTS - 1))
                            .drawBehind {
                                val start = currentGapStart
                                val span = (currentGapUntil - start).coerceAtLeast(1L)
                                val through = if (!currentInstrumental) {
                                    1f
                                } else {
                                    ((clock.longValue - start).toFloat() / span).coerceIn(0f, 1f)
                                }
                                val radius = STRIP_GAP_DOT_SIZE.toPx() / 2f
                                val stride = (STRIP_GAP_DOT_SIZE + STRIP_GAP_DOT_GAP).toPx()
                                val rtlDraw = layoutDirection == LayoutDirection.Rtl
                                repeat(GAP_DOTS) { dot ->
                                    val lit = (through * GAP_DOTS - dot).coerceIn(0f, 1f)
                                    val cx = if (rtlDraw) size.width - (radius + dot * stride) else radius + dot * stride
                                    drawCircle(
                                        color = accent.copy(
                                            alpha = GAP_DOT_REST + (1f - GAP_DOT_REST) * lit,
                                        ),
                                        radius = radius,
                                        center = Offset(cx, size.height / 2f),
                                    )
                                }
                            }
                            .semantics { contentDescription = instrumentalLabel },
                    )
                } else if (swept != null) {
                    SweptLyricLine(
                        line = swept,
                        clock = clock,
                        style = voiceStyle(stripStyle, lineText, alignEnd = false, laneLocked = false),
                        dimAlpha = UNSUNG_ALPHA_STRIP,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        rise = stripSpec.rise,
                        riseAmount = stripSpec.riseAmountDp.dp,
                        wordPopScale = stripSpec.wordPopScale,
                        feather = stripSpec.feather && (itemIndex == index || lyricsStyle == LyricsStyle.WAVE),
                        shimmer = stripSpec.shimmer,
                        glowAlpha = if (itemIndex == index) glow else 0f,
                        continuousGlowAlpha = if (itemIndex == index) continuousGlow else 0f,
                        glowRadius = stripSpec.glowRadiusDp.dp,
                        glowLayerOutset = GLOW_ROOM,
                    )
                } else {
                    val lineVoiceStyle = voiceStyle(
                        stripStyle.copy(color = accent),
                        lineText,
                        alignEnd = false,
                        laneLocked = false,
                    )
                    Box {
                        if (itemIndex == index && continuousGlow > 0.01f) {
                            Text(
                                text = lineText,
                                style = lineVoiceStyle.copy(color = lerp(accent, Color.White, 0.35f)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .alphaLayerWithOutset(alpha = { (continuousGlow * 0.72f).coerceIn(0f, 1f) }, outset = GLOW_ROOM)
                                    .blur(stripSpec.glowRadiusDp.dp, BlurredEdgeTreatment.Unbounded),
                            )
                        }
                        Text(
                            text = lineText,
                            style = lineVoiceStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (!stripRtl) {
            Spacer(Modifier.width(6.dp))
            // Disclosure hint: this strip opens the full lyrics screen.
            Icon(
                imageVector = BitChordIcons.ChevronRight,
                contentDescription = null,
                tint = LocalPlayerAccent.current.copy(alpha = 0.5f),
                modifier = Modifier.size(14.dp),
            )
        } else {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = BitChordIcons.ChevronRight,
                contentDescription = null,
                tint = LocalPlayerAccent.current.copy(alpha = 0.5f),
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { scaleX = -1f },
            )
        }
    }
    }
    }
    }
}

/**
 * Stands in for [CurrentLyricLine] once a lookup has come back empty — shown
 * for a few seconds so it registers, then left to fade rather than snapping
 * out or lingering for the rest of the track.
 */
@Composable
internal fun LyricsUnavailableLine(trackKey: Any, modifier: Modifier = Modifier) {
    var visible by remember(trackKey) { mutableStateOf(true) }
    LaunchedEffect(trackKey) {
        delay(LYRICS_UNAVAILABLE_HOLD_MS)
        visible = false
    }
    val alpha by animateFloatAsState(
        targetValue = if (visible) 0.55f else 0f,
        animationSpec = tween(durationMillis = LYRICS_UNAVAILABLE_FADE_MS),
        label = "lyricsUnavailableAlpha",
    )
    Text(
        text = stringResource(Res.string.lyrics_not_available),
        style = MaterialTheme.typography.titleMedium.copy(
            shadow = Shadow(Color.Black.copy(alpha = 0.40f), Offset(0f, 1f), 5f),
            lineHeight = STRIP_LINE_HEIGHT,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        ),
        color = LocalPlayerAccent.current,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .padding(vertical = 4.dp)
            .graphicsLayer { this.alpha = alpha },
    )
}

/**
 * Unified 3-dot animated indicator for lyrics loading states across all player
 * layouts, matching the geometry of [CurrentLyricLine]'s instrumental break cue.
 * Reads animation progress inside [drawBehind] to avoid recomposition per frame.
 */
@Composable
internal fun AnimatedLyricsDots(
    modifier: Modifier = Modifier,
    color: Color = LocalPlayerAccent.current,
    dotSize: Dp = STRIP_GAP_DOT_SIZE,
    dotGap: Dp = STRIP_GAP_DOT_GAP,
) {
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val loadingLabel = stringResource(Res.string.lyrics_provider_fetching)
    val phaseState: State<Float>? = if (reduceAnimation) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "lyricsLoadingDots")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "lyricsLoadingDotsPhase",
        )
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = dotSize)
            .width(dotSize * GAP_DOTS + dotGap * (GAP_DOTS - 1))
            .drawBehind {
                val radius = dotSize.toPx() / 2f
                val stride = (dotSize + dotGap).toPx()
                val rtlDraw = layoutDirection == LayoutDirection.Rtl
                val phase = phaseState?.value
                repeat(GAP_DOTS) { dot ->
                    val dotAlpha = if (phase == null) {
                        0.55f
                    } else {
                        val angle = ((phase - dot * 0.22f) * 2.0 * PI) - (PI / 2.0)
                        val wave = (0.5 + 0.5 * sin(angle)).toFloat().coerceIn(0f, 1f)
                        val pulse = wave * wave
                        GAP_DOT_REST + (1f - GAP_DOT_REST) * pulse
                    }
                    val cx = if (rtlDraw) size.width - (radius + dot * stride) else radius + dot * stride
                    drawCircle(
                        color = color.copy(alpha = color.alpha * dotAlpha),
                        radius = radius,
                        center = Offset(cx, size.height / 2f),
                    )
                }
            }
            .semantics { contentDescription = loadingLabel },
    )
}

/** Stands in for [CurrentLyricLine] while a lookup is still in flight. */
@Composable
internal fun LyricsLoadingLine(modifier: Modifier = Modifier) {
    val stripHeight = with(LocalDensity.current) { STRIP_LINE_HEIGHT.toDp() }
    Box(
        modifier = modifier.padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        AnimatedLyricsDots(
            modifier = Modifier.height(stripHeight),
        )
    }
}
