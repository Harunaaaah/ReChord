package com.music.bitchord.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.ui.components.glass.LocalGlassBlurAllowed
import com.music.bitchord.ui.components.glass.resolveGlassSegmentedBorder
import com.music.bitchord.ui.components.glass.resolveGlassSegmentedPill
import com.music.bitchord.ui.components.glass.resolveGlassSegmentedTrack
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.graphics.fadingEdges
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.isAmoledScheme
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/**
 * Resolves the frosted glass fill for the active segment pill so segmented controls match
 * Liquid Glass navigation/player chrome across both colored themes and Monochrome (neutral
 * frosted glass). Delegates to `GlassSurface.kt`.
 */
fun resolveSegmentedGlassPillColor(
    accent: Color,
    accentStyle: AccentStyle,
    light: Boolean,
): Color? = resolveGlassSegmentedPill(accent, accentStyle, light, glassActive = true)

/** Resolves the glass rim border for the active segment pill. Delegates to `GlassSurface.kt`. */
fun resolveSegmentedGlassPillBorder(
    accent: Color,
    accentStyle: AccentStyle,
    light: Boolean,
): Color? = resolveGlassSegmentedBorder(accent, accentStyle, light, glassActive = true)

/** Resolves the translucent glass well color behind segments. Delegates to `GlassSurface.kt`. */
fun resolveSegmentedGlassTrackColor(
    accentStyle: AccentStyle,
    light: Boolean,
): Color = resolveGlassSegmentedTrack(accentStyle, light, glassActive = true)

/**
 * Apple's segmented control: a squircle track in the tertiary fill, and the
 * selected segment a squircle pill that slides between the others.
 *
 * The proportions are the Liquid Glass mode picker's, but both shapes are flat
 * fills — no backdrop is sampled — so it looks and costs the same whether
 * Liquid Glass is on or off.
 *
 * Every "pick one of these" in the app — Settings' choices, a folder's
 * Songs / Albums / Artists tabs, Search's sources and its YouTube filters.
 *
 * Segments share the track evenly while every label fits its share, take what
 * their labels need and split what is left while the labels fit together, and
 * past that keep their own widths and scroll, faded out at whichever edge has
 * more beyond it. The selection is kept in view.
 */
@Composable
fun PillSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Segments shown but not offered: their labels dimmed, taps ignored. */
    disabled: Set<Int> = emptySet(),
    onReselect: ((Int) -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    trackColor: Color? = null,
    pillColor: Color? = null,
    trackModifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val light = scheme.surface.luminance() > 0.5f
    val accentStyle = LocalAccentStyle.current
    val accent = LocalReChordAccent.current
    val glassActive = !isAmoled && LocalGraphicsEffects.current.ambientChrome && LocalGlassBlurAllowed.current
    val useStyledPill = pillColor == null && (glassActive || isAmoled || (accentStyle != AccentStyle.MONOCHROME && accent != Color.Unspecified))
    val resolvedTrackColor = trackColor ?: if (isAmoled && trackModifier === Modifier) {
        Color.Black
    } else {
        resolveGlassSegmentedTrack(accentStyle, light, glassActive = glassActive)
    }
    val trackBorderColor = if (trackColor == null && trackModifier === Modifier) {
        when {
            isAmoled -> scheme.outline.copy(alpha = 0.55f)
            glassActive -> if (light) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)
            else -> null
        }
    } else {
        null
    }
    val resolvedPillColor = pillColor
        ?: resolveGlassSegmentedPill(accent, accentStyle, light, glassActive = glassActive, isAmoled = isAmoled)
        ?: if (light) Color.White else DARK_PILL
    val pillBorderColor = if (useStyledPill) {
        resolveGlassSegmentedBorder(accent, accentStyle, light, glassActive = glassActive, isAmoled = isAmoled)
    } else {
        null
    }
    val labelColor = if (light) Color.Black else Color.White
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val selected = selectedIndex.takeIf { it in options.indices }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (trackModifier !== Modifier) {
                    trackModifier
                } else {
                    Modifier
                        .clip(TrackShape)
                        .background(resolvedTrackColor)
                        .then(
                            if (trackBorderColor != null) {
                                Modifier.border(0.5.dp, trackBorderColor, TrackShape)
                            } else {
                                Modifier
                            },
                        )
                },
            ),
    ) {
        val inset = with(density) { TRACK_PADDING.toPx() }
        val labelPadding = with(density) { LABEL_PADDING.toPx() }
        val compactLabelPadding = with(density) { COMPACT_LABEL_PADDING.toPx() }
        val tightLabelPadding = with(density) { TIGHT_LABEL_PADDING.toPx() }
        val viewport = constraints.maxWidth.toFloat()
        val room = viewport - inset * 2f
        val textWidths = remember(options, style, measurer, density) {
            options.map { label ->
                measurer.measure(label, style, maxLines = 1, softWrap = false).size.width.toFloat()
            }
        }
        val standardNatural = textWidths.map { it + labelPadding * 2f }
        // In narrow 2-pane columns, tighten horizontal label air (and slightly scale font for
        // 2-3 option pills if still just shy) before falling back to horizontal scrolling so
        // short labels like "Online & Local" / "Local only" stay completely visible side-by-side.
        val compactNatural = textWidths.map { it + compactLabelPadding * 2f }
        val tightStyle = remember(style) {
            style.copy(fontSize = (style.fontSize.value - 1.5f).coerceAtLeast(10.5f).sp)
        }
        val useTightStyle = standardNatural.sum() > room && options.size <= 3 && compactNatural.sum() > room
        val tightWidths = remember(options, tightStyle, measurer, density, useTightStyle) {
            if (useTightStyle) {
                options.map { label ->
                    measurer.measure(label, tightStyle, maxLines = 1, softWrap = false).size.width.toFloat()
                }
            } else {
                emptyList()
            }
        }
        val tightNatural = if (useTightStyle) tightWidths.map { it + tightLabelPadding * 2f } else emptyList()
        val effectiveStyle: androidx.compose.ui.text.TextStyle
        val natural: List<Float>
        when {
            standardNatural.sum() <= room -> {
                effectiveStyle = style
                natural = standardNatural
            }
            options.size <= 3 && compactNatural.sum() <= room -> {
                effectiveStyle = style
                natural = compactNatural
            }
            useTightStyle && tightNatural.sum() <= room -> {
                effectiveStyle = tightStyle
                natural = tightNatural
            }
            else -> {
                effectiveStyle = style
                natural = standardNatural
            }
        }
        val needed = natural.sum()
        val scrolls = needed > room
        val widths = when {
            scrolls -> natural
            natural.max() * options.size <= room -> List(options.size) { room / options.size }
            else -> natural.map { it + (room - needed) / options.size }
        }
        val starts = widths.runningFold(inset) { start, width -> start + width }
        val contentWidth = if (scrolls) needed + inset * 2f else viewport

        val motion: AnimationSpec<Float> = if (reduceAnimation) snap() else spring(PILL_DAMPING, Spring.StiffnessMediumLow)
        val pillStart by animateFloatAsState(selected?.let(starts::get) ?: 0f, motion, label = "segmentStart")
        val pillWidth by animateFloatAsState(selected?.let(widths::get) ?: 0f, motion, label = "segmentWidth")

        val scroll = scrollState
        // The selection centred, as far as the ends allow: there at once the
        // first time (unless the shared scroll state is already scrolled), slid
        // there on subsequent selection changes.
        val lastCentered = remember { arrayOf<Int?>(null) }
        LaunchedEffect(selected, natural, viewport) {
            if (!scrolls || selected == null) return@LaunchedEffect
            val firstPass = lastCentered[0] == null
            if (firstPass && scroll.value > 0) {
                lastCentered[0] = selected
                return@LaunchedEffect
            }
            val max = snapshotFlow { scroll.maxValue }.first { it > 0 }
            val centred = (starts[selected] + widths[selected] / 2f - viewport / 2f).roundToInt().coerceIn(0, max)
            if (!firstPass && !reduceAnimation) scroll.animateScrollTo(centred) else scroll.scrollTo(centred)
            lastCentered[0] = selected
        }

        Box(
            Modifier
                .fillMaxWidth()
                .then(
                    if (scrolls) {
                        // Out at whichever edge has more beyond it, deepening as
                        // that edge's overflow grows to a fade's width.
                        val fadePx = with(density) { EDGE_FADE.toPx() }
                        Modifier
                            .fadingEdges(
                                EDGE_FADE,
                                start = { scroll.value / fadePx },
                                end = { (scroll.maxValue - scroll.value) / fadePx },
                            )
                            .horizontalScroll(scroll)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Box(
                Modifier
                    .width(with(density) { contentWidth.toDp() })
                    .padding(vertical = TRACK_PADDING),
            ) {
                if (selected != null) {
                    Box(
                        Modifier
                            .matchParentSize()
                            // Read here rather than in composition, so the slide
                            // relays this box out and recomposes nothing.
                            .layout { measurable, constraints ->
                                val width = pillWidth.roundToInt().coerceAtLeast(0)
                                val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.placeRelative(pillStart.roundToInt(), 0)
                                }
                            }
                            .clip(PillShape)
                            .background(resolvedPillColor)
                            .then(
                                if (pillBorderColor != null) {
                                    Modifier.border(0.75.dp, pillBorderColor, PillShape)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
                options.forEachIndexed { index, label ->
                    Box(
                        modifier = Modifier
                            .atX(starts[index])
                            .width(with(density) { widths[index].toDp() })
                            .clickable(
                                enabled = enabled && index !in disabled,
                                interactionSource = null,
                                indication = null,
                            ) {
                                if (index != selected) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(index)
                                } else if (onReselect != null) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onReselect(index)
                                }
                            }
                            .padding(vertical = LABEL_VERTICAL_PADDING),
                        contentAlignment = Alignment.Center,
                    ) {
                        val segmentLabelColor = when {
                            index in disabled -> labelColor.copy(alpha = DISABLED_LABEL_ALPHA)
                            useStyledPill && index != selected -> labelColor.copy(alpha = 0.72f)
                            else -> labelColor
                        }
                        Text(
                            text = label,
                            style = effectiveStyle,
                            color = segmentLabelColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/** Placed [x] pixels along from the start edge, which is the right one in a right-to-left language. */
private fun Modifier.atX(x: Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { placeable.placeRelative(x.roundToInt(), 0) }
}

private val TrackShape = SquirclePillShape()
private val PillShape = SquirclePillShape()

/** Apple's tertiary fill: a grey at a quarter on dark and an eighth on light. */
private val TRACK_FILL = Color(0xFF767680)
private const val DARK_TRACK_ALPHA = 0.24f
private const val LIGHT_TRACK_ALPHA = 0.12f

/** The selected segment on dark, Apple's lifted grey; on light it is white. */
private val DARK_PILL = Color(0xFF636366)

private val TRACK_PADDING = 4.dp
/** Air either side of a label: past this a segment reads as a word, not a cramped tab. */
private val LABEL_PADDING = 18.dp
private val COMPACT_LABEL_PADDING = 8.dp
private val TIGHT_LABEL_PADDING = 6.dp
private val LABEL_VERTICAL_PADDING = 9.dp
private val EDGE_FADE = 28.dp
private const val PILL_DAMPING = 0.8f
private const val DISABLED_LABEL_ALPHA = 0.3f
