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
import com.music.bitchord.data.lyrics.format.isGeniusSectionHeader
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
import com.music.bitchord.ui.player.LyricsRomanizationResult
import com.music.bitchord.ui.player.LyricsTranslationResult
import com.music.bitchord.ui.player.PlayerPlatform
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.appLanguageTag
import com.music.bitchord.ui.player.controls.CHROME_FULL_ALPHA
import com.music.bitchord.ui.player.controls.LocalPlayerAccent
import com.music.bitchord.ui.player.controls.LocalPlayerChrome
import com.music.bitchord.ui.player.controls.additiveChrome
import com.music.bitchord.ui.player.panels.rows

internal sealed interface LyricsTranslationUiState {
    data object Idle : LyricsTranslationUiState
    data object Loading : LyricsTranslationUiState
    data class Ready(val lines: List<LyricLine>) : LyricsTranslationUiState
    data object SameLanguage : LyricsTranslationUiState
}

@Immutable
data class LyricsSubTrack(
    val lines: List<LyricLine>,
    val alpha: Float,
    val isRomanization: Boolean,
)

private const val TRANSLATION_MOTION_MS = 540
private const val PARTICLES_PER_VOICE = 18

private data class TranslationParticle(
    val anchor: Offset,
    val drift: Offset,
    val radius: Float,
    val delay: Float,
)

internal const val LYRICS_LOADING_SENTINEL = "..."

internal fun Density.lineHeightOrFallback(lineHeight: TextUnit, fallback: Dp): Dp =
    if (lineHeight.isSp) lineHeight.toDp() else fallback

/**
 * Source/status caption, with the provider chooser hung off the caption itself.
 *
 * The provider's name is the one line here that names something the reader can
 * act on — it is a choice, not a fact — so it is the line that opens the
 * chooser, underlined the way the other actions are.
 *
 * The link is absent where it has nothing to open: a line that only says the
 * lookup is still running is a fact, and one that says there are no lyrics is a
 * finding rather than a choice.
 */
@Composable
internal fun LyricsStatusWithChange(
    status: String,
    /** Present when [status] names something the reader can switch away from. */
    onStatusClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status == LYRICS_LOADING_SENTINEL) {
            val statusDotHeight = with(LocalDensity.current) {
                lineHeightOrFallback(MaterialTheme.typography.titleMedium.lineHeight, 24.dp)
            }
            AnimatedLyricsDots(
                color = LocalPlayerAccent.current.copy(alpha = 0.85f),
                modifier = Modifier
                    .height(statusDotHeight)
                    .then(
                        if (onStatusClick != null) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                haptics.play(Haptic.Select)
                                onStatusClick()
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
        } else {
            Text(
                text = status,
                style = MaterialTheme.typography.titleMedium,
                color = LocalPlayerAccent.current.copy(alpha = 0.55f),
                textDecoration = if (onStatusClick != null) TextDecoration.Underline else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(
                        if (onStatusClick != null) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                haptics.play(Haptic.Select)
                                onStatusClick()
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}

/**
 * The translate control, sized and lit like every other disc in the player —
 * see [CircleGlyph]. Its own composable rather than a [CircleGlyph] call
 * because it has a fourth state the others do not: a request in flight, which
 * takes the icon's place rather than sitting beside it.
 */
@Composable
internal fun TranslationToggleButton(
    state: LyricsTranslationUiState,
    showingTranslation: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val active = showingTranslation || state is LyricsTranslationUiState.Loading
    val chrome = LocalPlayerChrome.current
    val accent = LocalPlayerAccent.current
    val tint = when {
        !enabled || state is LyricsTranslationUiState.SameLanguage -> accent.copy(alpha = 0.42f)
        active -> accent.copy(alpha = if (chrome) CHROME_FULL_ALPHA else 1f)
        else -> accent.copy(alpha = 0.78f)
    }
    val discAlpha by animateFloatAsState(
        targetValue = if (active) 0.34f else 0.18f,
        label = "translateDisc",
    )
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .additiveChrome(chrome)
            .background(Color.White.copy(alpha = discAlpha))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (state is LyricsTranslationUiState.Loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = tint,
                strokeWidth = 1.7.dp,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Translate,
                contentDescription = stringResource(
                    if (showingTranslation) Res.string.show_original_lyrics
                    else Res.string.translate_lyrics,
                ),
                tint = tint,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/** The left-hand companion to [TranslationToggleButton], producing Latin script. */
@Composable
internal fun RomanizationToggleButton(
    state: LyricsTranslationUiState,
    showingRomanization: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val active = showingRomanization || state is LyricsTranslationUiState.Loading
    val chrome = LocalPlayerChrome.current
    val accent = LocalPlayerAccent.current
    val tint = when {
        !enabled || state is LyricsTranslationUiState.SameLanguage -> accent.copy(alpha = 0.42f)
        active -> accent.copy(alpha = if (chrome) CHROME_FULL_ALPHA else 1f)
        else -> accent.copy(alpha = 0.78f)
    }
    val discAlpha by animateFloatAsState(
        targetValue = if (active) 0.34f else 0.18f,
        label = "romanizeDisc",
    )
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .additiveChrome(chrome)
            .background(Color.White.copy(alpha = discAlpha))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (state is LyricsTranslationUiState.Loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = tint,
                strokeWidth = 1.7.dp,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Language,
                contentDescription = stringResource(
                    if (showingRomanization) Res.string.show_original_lyrics
                    else Res.string.romanize_lyrics,
                ),
                tint = tint,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/**
 * A short text-material transition: the list and its playback clock stay in
 * place while a field of tiny glyph-like particles resolves into the new text.
 * Only the dedicated Canvas drawing moves, so changing language never causes a
 * second scroll, a blank frame, or a new lyrics timeline. The app's Reduce
 * animation preference collapses the whole response to an immediate swap.
 */
@Composable
internal fun LyricsTranslationMotion(
    trigger: Int,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (State<Float>?) -> Unit,
) {
    val progress = remember { Animatable(1f) }
    val foreground = rememberIsForeground()
    // Reopening the panel or returning from the background must not replay a
    // previous toggle. A new toggle cancels the previous effect automatically.
    var consumedTrigger by remember { mutableIntStateOf(trigger) }
    LaunchedEffect(trigger, reduceMotion, foreground) {
        val changed = trigger != consumedTrigger
        consumedTrigger = trigger
        if (!changed || trigger <= 0 || reduceMotion || !foreground) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = TRANSLATION_MOTION_MS, easing = LinearEasing),
            )
        }
    }

    Box(modifier = modifier) {
        // Keep the lyrics subtree completely outside the animation clock. In
        // particular, do not read progress in composition or apply a clipping
        // layer here: the panel's active line deliberately scales beyond its
        // measured bounds and its glow uses unbounded blur.
        content(progress.asState().takeIf { !reduceMotion && foreground && trigger > 0 })
    }
}

/** Glyph positions are cached at layout time; the shared clock is draw-only. */
internal fun Modifier.lyricParticles(
    layout: TextLayoutResult?,
    progress: State<Float>?,
    room: Dp,
): Modifier {
    if (layout == null || progress == null) return this
    return drawWithCache {
        val text = layout.layoutInput.text.text
        val candidates = text.indices.filter { text[it].isLetterOrDigit() }
        val random = Random(text.hashCode())
        val inset = room.toPx()
        val particles = candidates.shuffled(random).take(PARTICLES_PER_VOICE).map { index ->
            val glyph = layout.getBoundingBox(index)
            TranslationParticle(
                anchor = glyph.center + Offset(inset, inset),
                drift = Offset((random.nextFloat() - 0.5f) * 12.dp.toPx(),
                    -(5f + random.nextFloat() * 11f).dp.toPx()),
                radius = (0.65f + random.nextFloat() * 0.65f).dp.toPx(),
                delay = 0.16f * index / text.length.coerceAtLeast(1),
            )
        }
        onDrawWithContent {
            drawContent()
            val value = progress.value
            if (value > 0f && value < 1f) {
                particles.forEach { particle ->
                    val t = ((value - particle.delay) / 0.84f).coerceIn(0f, 1f)
                    val envelope = sin(PI * t).toFloat()
                    val ease = 1f - (1f - t) * (1f - t)
                    val center = particle.anchor + Offset(
                        particle.drift.x * ease,
                        particle.drift.y * ease + 3.dp.toPx() * t * t,
                    )
                    // Two inexpensive circles give a soft halo without another
                    // blur layer; opacity rises and falls without a flash.
                    drawCircle(Color.White, particle.radius * 2.7f, center, alpha = envelope * 0.07f)
                    drawCircle(Color.White, particle.radius, center, alpha = envelope * 0.58f)
                }
            }
        }
    }
}

/**
 * Stands in for the lyrics while the lookup is still out.
 *
 * Without it the panel had one empty state doing two jobs: a lookup that had
 * come back with nothing and a lookup that had not come back yet both said "No
 * lyrics for this track", so every track was declared to have none for as long
 * as it took to find out that it did.
 */
@Composable
internal fun LyricsSkeleton(modifier: Modifier = Modifier) {
    val reduceMotion by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val sweep: State<Float>? = if (reduceMotion) null else rememberInfiniteTransition(label = "lyricsSkeleton").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(SKELETON_PERIOD_MS, easing = LinearEasing),
        ),
        label = "sweep",
    )
    val baseColor = Color.White.copy(alpha = 0.10f)
    val highlightColor = Color.White.copy(alpha = 0.26f)
    BoxWithConstraints(
        // No gutter of its own: the list this stands in for bleeds out to the
        // panel's full width and puts the gutter back as content padding, so
        // the words land level with the panel's own edge and so does this.
        modifier.padding(top = 40.dp),
    ) {
        // Every bar sweeps against the width of the column rather than its own,
        // so one band crosses the whole page. Measured per bar, a short row
        // lights end to end in the time a long one takes to get halfway, and
        // the block reads as a row of separate things loading separately.
        val column = maxWidth
        Column(verticalArrangement = Arrangement.spacedBy(SKELETON_BLOCK_GAP)) {
            SKELETON_BLOCKS.forEach { rows ->
                Column(verticalArrangement = Arrangement.spacedBy(SKELETON_LEADING)) {
                    rows.forEach { fraction ->
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(SKELETON_BAR)
                                .clip(RoundedCornerShape(4.dp))
                                .drawWithCache {
                                    if (sweep == null) {
                                        onDrawBehind { drawRect(baseColor) }
                                    } else {
                                        val full = column.toPx()
                                        val band = (full * 0.45f).coerceAtLeast(1f)
                                        val brush = Brush.horizontalGradient(
                                            colors = listOf(baseColor, highlightColor, baseColor),
                                            startX = 0f,
                                            endX = band,
                                        )
                                        val bandSize = androidx.compose.ui.geometry.Size(band, size.height)
                                        onDrawBehind {
                                            drawRect(baseColor)
                                            val startX = -band + sweep.value * (full + band * 2f)
                                            translate(left = startX) {
                                                drawRect(brush = brush, size = bandSize)
                                            }
                                        }
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared phone-panel gesture: moving forward through content hides the half
 * player, while reversing brings it back. Only direct finger input counts, so
 * the lyrics auto-follow and the queue's current-track jump cannot move chrome.
 */
@Composable
internal fun rememberPlayerControlsOnScroll(
    enabled: Boolean = true,
    onReveal: () -> Unit,
    onHide: () -> Unit,
): NestedScrollConnection {
    val controlsSlopPx = with(LocalDensity.current) { CONTROLS_SCROLL_SLOP.toPx() }
    val revealControls by rememberUpdatedState(onReveal)
    val hideControls by rememberUpdatedState(onHide)
    return remember(enabled, controlsSlopPx) {
        object : NestedScrollConnection {
            private var travel = 0f

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (enabled && source == NestedScrollSource.UserInput && available.y != 0f) {
                    if (travel != 0f && (travel > 0f) != (available.y > 0f)) travel = 0f
                    travel += available.y
                    // Finger travelling up is the list going forward.
                    if (travel <= -controlsSlopPx) {
                        travel = 0f
                        hideControls()
                    } else if (travel >= controlsSlopPx) {
                        travel = 0f
                        revealControls()
                    }
                }
                return Offset.Zero
            }
        }
    }
}

/**
 * One voice of a row in [LyricsPanel] — the lead, or the answering line drawn
 * under it.
 *
 * Both go through the same sweep. A backing vocal carries its own word
 * timings, so it lights up on its own clock rather than borrowing the lead's:
 * that is the whole point of splitting it out, and it is why the bracket no
 * longer gets cut off when the next line's stamp arrives mid-phrase.
 */
@Composable
internal fun PanelVoice(
    line: LyricLine,
    clock: MutableLongState,
    style: TextStyle,
    isActive: Boolean,
    /** Whether the panel has already left this line behind. */
    sung: Boolean,
    /** Whether the source stamps its lines at all. */
    synced: Boolean,
    browsing: Boolean,
    picking: Boolean = false,
    glowAlpha: Float,
    continuousGlowAlpha: Float = 0f,
    glowRadius: Dp = GLOW_RADIUS,
    room: Dp,
    /** Whether this line is one of the right-hand voice's; see [LyricAlignment]. */
    alignEnd: Boolean,
    /** When true, alignment is driven by lane (duet) not text direction. */
    laneLocked: Boolean = false,
    translationProgress: State<Float>? = null,
    /**
     * Whether words lift off the line as they are sung. Only the lead does:
     * on the small lines under it — the answering voice, a translation — the
     * movement competes with the line being read and makes the row look busy.
     */
    rise: Boolean = true,
    riseAmount: Dp = WORD_RISE,
    wordPopScale: Float = 1f,
    shimmer: Boolean = false,
    feather: Boolean = true,
    modifier: Modifier = Modifier,
) {
    // Vazirmatn for Persian/Arabic-script lines; Latin lines keep the player's font.
    val arabicScript = remember(line.text) { usesArabicScript(line.text) }
    val lyricStyle = if (arabicScript) {
        val vazirmatn = Font(Res.font.vazirmatn_regular)
        remember(style, vazirmatn) { style.copy(fontFamily = FontFamily(vazirmatn)) }
    } else style
    if (line.isWordSynced && !browsing) {
        // Every word-synced line goes through the sweep, not just the playing
        // one — a line that has already been sung is fully revealed and one
        // still to come is not, which falls out of the same arithmetic.
        val tail by animateFloatAsState(
            targetValue = if (sung) 1f else UNSUNG_ALPHA,
            label = "lyricTail",
        )
        SweptLyricLine(
            line = line,
            clock = clock,
            style = lyricStyle,
            dimAlpha = tail,
            modifier = modifier,
            glowAlpha = glowAlpha,
            continuousGlowAlpha = continuousGlowAlpha,
            glowRadius = glowRadius,
            glowRoom = room,
            feather = feather && isActive,
            shimmer = shimmer && isActive,
            rise = rise,
            riseAmount = riseAmount,
            wordPopScale = wordPopScale,
            alignEnd = alignEnd,
            laneLocked = laneLocked,
            translationProgress = translationProgress,
            color = LocalPlayerAccent.current,
        )
    } else if (line.isWordSynced) {
        // Browsing or picking: keep the sweep and active glow/feather; only unfocused-row blur is removed.
        val tail by animateFloatAsState(
            targetValue = if (sung) 1f else UNSUNG_ALPHA,
            label = "lyricTail",
        )
        SweptLyricLine(
            line = line,
            clock = clock,
            style = lyricStyle,
            dimAlpha = tail,
            modifier = modifier,
            glowAlpha = glowAlpha,
            continuousGlowAlpha = continuousGlowAlpha,
            glowRadius = glowRadius,
            glowRoom = room,
            feather = feather && isActive,
            rise = rise,
            riseAmount = riseAmount,
            wordPopScale = wordPopScale,
            alignEnd = alignEnd,
            laneLocked = laneLocked,
            translationProgress = translationProgress,
            color = LocalPlayerAccent.current,
        )
    } else {
        // No word timings, so there is no sweep to light the words as they are
        // sung: the line lights whole, the moment it starts.
        val lit by animateFloatAsState(
            targetValue = if (!synced || sung || isActive) 1f else UNSUNG_ALPHA,
            label = "lyricLit",
        )
        var layout by remember(line.text) { mutableStateOf<TextLayoutResult?>(null) }
        val accent = LocalPlayerAccent.current
        Box(modifier = modifier) {
            if (continuousGlowAlpha > 0.01f && isActive && !browsing) {
                Text(
                    text = line.text,
                    style = lyricStyle,
                    color = lerp(accent, Color.White, 0.35f),
                    modifier = Modifier
                        .graphicsLayer { alpha = (continuousGlowAlpha * 0.72f).coerceIn(0f, 1f) }
                        .blur(glowRadius, BlurredEdgeTreatment.Unbounded)
                        .padding(room),
                )
            }
            Text(
                text = line.text,
                style = lyricStyle,
                color = accent.copy(alpha = lit),
                onTextLayout = { layout = it },
                modifier = Modifier.lyricParticles(layout, translationProgress, room).padding(room),
            )
        }
    }
}

internal data class ResolvedLyricsLines(
    val primary: List<LyricLine>,
    val subTracks: List<LyricsSubTrack>,
)

/**
 * Everything the player shows about a lyric translation or romanization, and
 * the two toggles that ask for one — see [rememberLyricsTranslation].
 */
internal fun resolveLyricsLines(
    original: List<LyricLine>,
    romanized: List<LyricLine>?,
    translated: List<LyricLine>?,
    swap: Boolean,
): ResolvedLyricsLines = when {
    romanized != null && translated != null -> if (swap) {
        ResolvedLyricsLines(
            primary = translated,
            subTracks = listOf(
                LyricsSubTrack(original, alpha = 0.74f, isRomanization = false),
                LyricsSubTrack(romanized, alpha = 0.62f, isRomanization = true),
            ),
        )
    } else {
        ResolvedLyricsLines(
            primary = original,
            subTracks = listOf(
                LyricsSubTrack(romanized, alpha = 0.74f, isRomanization = true),
                LyricsSubTrack(translated, alpha = 0.56f, isRomanization = false),
            ),
        )
    }
    translated != null -> if (swap) {
        ResolvedLyricsLines(
            primary = translated,
            subTracks = listOf(LyricsSubTrack(original, alpha = 0.56f, isRomanization = false)),
        )
    } else {
        ResolvedLyricsLines(
            primary = original,
            subTracks = listOf(LyricsSubTrack(translated, alpha = 0.56f, isRomanization = false)),
        )
    }
    romanized != null -> if (swap) {
        ResolvedLyricsLines(
            primary = romanized,
            subTracks = listOf(LyricsSubTrack(original, alpha = 0.74f, isRomanization = false)),
        )
    } else {
        ResolvedLyricsLines(
            primary = original,
            subTracks = listOf(LyricsSubTrack(romanized, alpha = 0.74f, isRomanization = true)),
        )
    }
    else -> ResolvedLyricsLines(primary = original, subTracks = emptyList())
}

internal class LyricsTranslationUi(
    /** The primary lines for Full Lyrics, Poster, and Lyrics Share (swapped when enabled). */
    val primaryLines: List<LyricLine>,
    /** The lines the one-line strip reads: the originals, or their translation/romanization. */
    val displayedLyrics: List<LyricLine>,
    /** Drawn small under each primary line in the panel (0, 1, or 2 tracks). */
    val subTracks: List<LyricsSubTrack>,
    val translationState: LyricsTranslationUiState,
    val romanizationState: LyricsTranslationUiState,
    val showingTranslation: Boolean,
    val showingRomanization: Boolean,
    /** Bumped on every switch between versions — the particle motion's trigger. */
    val transition: Int,
    val reduceMotion: Boolean,
    /** The line naming the lyrics' source, or what the translation is doing. */
    val status: String,
    val toggleTranslation: () -> Unit,
    val toggleRomanization: () -> Unit,
)

/**
 * The translation and romanization state machine behind the lyric panel:
 * which language, what has been asked for, what came back, and which version
 * is on screen. Reset per track, per target language and per lyric sheet.
 */
@Composable
internal fun rememberLyricsTranslation(
    trackId: String,
    lyrics: List<LyricLine>?,
    lyricsSource: LyricsSource?,
    lyricsUnavailable: Boolean,
    /** What the status line says while the lyrics are still being looked up. */
    loadingText: String,
    haptics: Haptics,
): LyricsTranslationUi {
    val reduceTranslationMotion by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val autoTranslate by PlayerSettings.autoTranslateLyrics.collectAsStateWithLifecycle()
    val autoRomanize by PlayerSettings.autoRomanizeLyrics.collectAsStateWithLifecycle()
    val swapTranslated by PlayerSettings.swapTranslatedLyrics.collectAsStateWithLifecycle()
    val configuredLocale = appLanguageTag()
    val preferredTranslation by PlayerSettings.translationLanguage.collectAsStateWithLifecycle()
    // Settings wins where it has been set; blank means follow the app. Only the
    // app-language path is reduced to a base language — a code chosen in
    // Settings is already exactly what the endpoint wants and narrowing it
    // would throw away the script half of zh-TW. Chinese is the exception on the
    // app path too: bare "zh" comes back Simplified, so the script maps to zh-TW / zh-CN.
    val translationLanguage = remember(configuredLocale, preferredTranslation) {
        preferredTranslation.ifBlank {
            if (LocaleTags.isChineseTag(configuredLocale)) {
                LocaleTags.translationWireTarget(configuredLocale)
            } else {
                Locale.forLanguageTag(configuredLocale).language.ifBlank { "en" }
            }
        }
    }
    val translationLanguageName = remember(configuredLocale, translationLanguage) {
        translationLanguageName(translationLanguage, Locale.forLanguageTag(configuredLocale))
    }
    // Resolved here, in composition, for the callbacks below to show.
    val alreadyInLanguageMessage = stringResource(Res.string.lyrics_already_in_language, translationLanguageName)
    val translationUnavailableMessage = stringResource(Res.string.lyrics_translation_unavailable)
    val alreadyRomanizedMessage = stringResource(Res.string.lyrics_already_romanized)
    val romanizationUnavailableMessage = stringResource(Res.string.lyrics_romanization_unavailable)
    var translationState by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf<LyricsTranslationUiState>(LyricsTranslationUiState.Idle)
    }
    var romanizationState by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf<LyricsTranslationUiState>(LyricsTranslationUiState.Idle)
    }
    var showingTranslation by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf(false)
    }
    var showingRomanization by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf(false)
    }
    var autoTranslateAttempted by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf(false)
    }
    var autoRomanizeAttempted by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf(false)
    }
    var translationTransition by remember(trackId) { mutableIntStateOf(0) }
    var translationJob by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf<Job?>(null)
    }
    var romanizationJob by remember(trackId, translationLanguage, lyrics) {
        mutableStateOf<Job?>(null)
    }
    DisposableEffect(trackId, translationLanguage, lyrics) {
        onDispose {
            translationJob?.cancel()
            romanizationJob?.cancel()
        }
    }
    val originalLines = lyrics.orEmpty()
    val activeTranslated = if (showingTranslation) {
        (translationState as? LyricsTranslationUiState.Ready)?.lines
    } else {
        null
    }
    val activeRomanized = if (showingRomanization) {
        (romanizationState as? LyricsTranslationUiState.Ready)?.lines
    } else {
        null
    }
    val displayedLyrics = activeTranslated ?: activeRomanized ?: originalLines
    val resolvedLines = resolveLyricsLines(originalLines, activeRomanized, activeTranslated, swapTranslated)
    val translationScope = rememberCoroutineScope()
    LaunchedEffect(trackId, translationLanguage, lyrics, autoTranslate, autoRomanize) {
        val source = lyrics.orEmpty()
        if (source.isEmpty()) return@LaunchedEffect

        if (autoTranslate && !autoTranslateAttempted && translationState is LyricsTranslationUiState.Idle) {
            autoTranslateAttempted = true
            translationJob?.cancel()
            translationState = LyricsTranslationUiState.Loading
            translationJob = translationScope.launch {
                try {
                    when (
                        val result = PlayerPlatform.host.translateLyrics(
                            trackId = trackId,
                            lines = source,
                            targetLanguageTag = translationLanguage,
                        )
                    ) {
                        is LyricsTranslationResult.Translated -> {
                            translationState = LyricsTranslationUiState.Ready(result.lines)
                            showingTranslation = true
                            translationTransition++
                        }
                        is LyricsTranslationResult.SameLanguage -> {
                            translationState = LyricsTranslationUiState.SameLanguage
                        }
                        LyricsTranslationResult.Unavailable -> {
                            translationState = LyricsTranslationUiState.Idle
                        }
                    }
                } finally {
                    if (translationState is LyricsTranslationUiState.Loading) {
                        translationState = LyricsTranslationUiState.Idle
                    }
                }
            }
        }

        if (autoRomanize && !autoRomanizeAttempted && romanizationState is LyricsTranslationUiState.Idle) {
            autoRomanizeAttempted = true
            romanizationJob?.cancel()
            romanizationState = LyricsTranslationUiState.Loading
            romanizationJob = translationScope.launch {
                try {
                    when (
                        val result = PlayerPlatform.host.romanizeLyrics(
                            trackId = trackId,
                            lines = source,
                            targetLanguageTag = translationLanguage,
                        )
                    ) {
                        is LyricsRomanizationResult.Romanized -> {
                            romanizationState = LyricsTranslationUiState.Ready(result.lines)
                            showingRomanization = true
                            translationTransition++
                        }
                        LyricsRomanizationResult.AlreadyRomanized -> {
                            romanizationState = LyricsTranslationUiState.SameLanguage
                        }
                        LyricsRomanizationResult.Unavailable -> {
                            romanizationState = LyricsTranslationUiState.Idle
                        }
                    }
                } finally {
                    if (romanizationState is LyricsTranslationUiState.Loading) {
                        romanizationState = LyricsTranslationUiState.Idle
                    }
                }
            }
        }
    }
    val toggleTranslation: () -> Unit = toggleTranslation@{
        when (translationState) {
            is LyricsTranslationUiState.Ready -> {
                showingTranslation = !showingTranslation
                translationTransition++
                haptics.play(Haptic.Select)
            }
            LyricsTranslationUiState.Loading -> Unit
            LyricsTranslationUiState.SameLanguage -> {
                haptics.play(Haptic.Tap)
                PlayerPlatform.host.showMessage(alreadyInLanguageMessage)
            }
            LyricsTranslationUiState.Idle -> {
                val source = lyrics.orEmpty()
                if (source.isEmpty()) return@toggleTranslation
                haptics.play(Haptic.Tap)
                autoTranslateAttempted = true
                translationState = LyricsTranslationUiState.Loading
                translationJob?.cancel()
                translationJob = translationScope.launch {
                    try {
                        when (
                            val result = PlayerPlatform.host.translateLyrics(
                                trackId = trackId,
                                lines = source,
                                targetLanguageTag = translationLanguage,
                            )
                        ) {
                            is LyricsTranslationResult.Translated -> {
                                translationState = LyricsTranslationUiState.Ready(result.lines)
                                showingTranslation = true
                                translationTransition++
                                haptics.play(Haptic.ToggleOn)
                            }
                            is LyricsTranslationResult.SameLanguage -> {
                                translationState = LyricsTranslationUiState.SameLanguage
                                PlayerPlatform.host.showMessage(alreadyInLanguageMessage)
                            }
                            LyricsTranslationResult.Unavailable -> {
                                translationState = LyricsTranslationUiState.Idle
                                PlayerPlatform.host.showMessage(translationUnavailableMessage)
                            }
                        }
                    } finally {
                        if (translationState is LyricsTranslationUiState.Loading) {
                            translationState = LyricsTranslationUiState.Idle
                        }
                    }
                }
            }
        }
    }
    val toggleRomanization: () -> Unit = toggleRomanization@{
        when (romanizationState) {
            is LyricsTranslationUiState.Ready -> {
                showingRomanization = !showingRomanization
                translationTransition++
                haptics.play(Haptic.Select)
            }
            LyricsTranslationUiState.Loading -> Unit
            LyricsTranslationUiState.SameLanguage -> {
                haptics.play(Haptic.Tap)
                PlayerPlatform.host.showMessage(alreadyRomanizedMessage)
            }
            LyricsTranslationUiState.Idle -> {
                val source = lyrics.orEmpty()
                if (source.isEmpty()) return@toggleRomanization
                haptics.play(Haptic.Tap)
                autoRomanizeAttempted = true
                romanizationState = LyricsTranslationUiState.Loading
                romanizationJob?.cancel()
                romanizationJob = translationScope.launch {
                    try {
                        when (
                            val result = PlayerPlatform.host.romanizeLyrics(
                                trackId = trackId,
                                lines = source,
                                targetLanguageTag = translationLanguage,
                            )
                        ) {
                            is LyricsRomanizationResult.Romanized -> {
                                romanizationState = LyricsTranslationUiState.Ready(result.lines)
                                showingRomanization = true
                                translationTransition++
                                haptics.play(Haptic.ToggleOn)
                            }
                            LyricsRomanizationResult.AlreadyRomanized -> {
                                romanizationState = LyricsTranslationUiState.SameLanguage
                                PlayerPlatform.host.showMessage(alreadyRomanizedMessage)
                            }
                            LyricsRomanizationResult.Unavailable -> {
                                romanizationState = LyricsTranslationUiState.Idle
                                PlayerPlatform.host.showMessage(romanizationUnavailableMessage)
                            }
                        }
                    } finally {
                        if (romanizationState is LyricsTranslationUiState.Loading) {
                            romanizationState = LyricsTranslationUiState.Idle
                        }
                    }
                }
            }
        }
    }
    // The one line that sits above the scrubber while the lyrics are open: which
    // of the providers the timings came from, or what the translation is doing.
    // Worked out once for both layouts — the portrait player puts it over its
    // half-player, the landscape one under its lyric column — so the two can
    // never disagree about what it says.
    val status = when {
        translationState is LyricsTranslationUiState.Loading ->
            stringResource(Res.string.translating_lyrics_to, translationLanguageName)
        romanizationState is LyricsTranslationUiState.Loading ->
            stringResource(Res.string.romanizing_lyrics)
        showingRomanization && showingTranslation ->
            "${stringResource(Res.string.lyrics_romanized)} · ${stringResource(Res.string.lyrics_translated_to, translationLanguageName)}"
        showingTranslation ->
            stringResource(Res.string.lyrics_translated_to, translationLanguageName)
        showingRomanization ->
            stringResource(Res.string.lyrics_romanized)
        translationState is LyricsTranslationUiState.SameLanguage ->
            stringResource(Res.string.lyrics_already_in_language, translationLanguageName)
        romanizationState is LyricsTranslationUiState.SameLanguage ->
            stringResource(Res.string.lyrics_already_romanized)
        lyricsSource != null -> stringResource(Res.string.lyrics_by, lyricsSource.label)
        lyricsUnavailable -> stringResource(Res.string.no_lyrics_found)
        lyrics.isNullOrEmpty() -> loadingText
        else -> stringResource(Res.string.lyrics_saved_with_download)
    }

    return LyricsTranslationUi(
        primaryLines = resolvedLines.primary,
        displayedLyrics = displayedLyrics,
        subTracks = resolvedLines.subTracks,
        translationState = translationState,
        romanizationState = romanizationState,
        showingTranslation = showingTranslation,
        showingRomanization = showingRomanization,
        transition = translationTransition,
        reduceMotion = reduceTranslationMotion,
        status = status,
        toggleTranslation = toggleTranslation,
        toggleRomanization = toggleRomanization,
    )
}
