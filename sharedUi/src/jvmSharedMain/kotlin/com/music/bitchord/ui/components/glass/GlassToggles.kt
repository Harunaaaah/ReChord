package com.music.bitchord.ui.components.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.computeOnAccentArgb
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.LocalReChordOnAccent
import com.music.bitchord.ui.theme.reChordAccentOr
import kotlin.math.roundToInt

/** The iOS switch pill thumb always stays crisp white in both ON and OFF states. */
val IosSwitchThumbColor: Color = Color.White

/** Pure track-color resolver for [IosSwitch], shared with unit tests. */
fun resolveIosSwitchTrackColor(
    checked: Boolean,
    dark: Boolean,
    accentStyle: AccentStyle,
    accent: Color,
): Color {
    val useAccentTrack = accentStyle != AccentStyle.MONOCHROME && accent != Color.Unspecified
    return when {
        checked && useAccentTrack -> accent
        checked && dark -> Color(0xFF30D158)
        checked -> Color(0xFF34C759)
        else -> Color(0xFF8E8E93).copy(alpha = if (dark) 0.36f else 0.22f)
    }
}

/**
 * Pure normalized slider fraction helper (`0f..1f`), guarding against zero-span ranges
 * and non-finite inputs.
 */
fun resolveSliderFraction(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
): Float {
    val start = valueRange.start
    val end = valueRange.endInclusive
    if (!value.isFinite() || !start.isFinite() || !end.isFinite()) return 0f
    val span = end - start
    if (!span.isFinite() || span <= 0f) return 0f
    return ((value - start) / span).coerceIn(0f, 1f)
}

/**
 * Pure slider value snapper mapping a normalized [fraction] (`0f..1f`) into [valueRange],
 * respecting discrete [steps] (`steps > 0` creates `steps + 1` equal intervals, matching M3 `Slider`).
 */
fun snapSliderValue(
    fraction: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
): Float {
    val start = valueRange.start
    val end = valueRange.endInclusive
    if (!start.isFinite() || !end.isFinite()) return 0f
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val span = end - start
    if (!span.isFinite() || span <= 0f) return start
    val quantizedFraction = if (steps > 0) {
        val intervals = steps + 1
        (clamped * intervals).roundToInt().coerceIn(0, intervals).toFloat() / intervals.toFloat()
    } else {
        clamped
    }
    return (start + span * quantizedFraction).coerceIn(start, end)
}

/**
 * Cross-platform iOS 26 style switch: wide capsule track and crisp white pill thumb
 * that stretches gently while pressed.
 *
 * Lives in `:sharedUi` as ReChord's single source of truth for toggles across Android and Desktop.
 */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") colors: SwitchColors? = null,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val position by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 700f),
        label = "iosSwitchThumb",
    )
    val stretch by animateFloatAsState(
        targetValue = if (pressed) 1.18f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 900f),
        label = "iosSwitchStretch",
    )
    val accentStyle = LocalAccentStyle.current
    val accent = LocalReChordAccent.current
    val track by animateColorAsState(
        targetValue = resolveIosSwitchTrackColor(
            checked = checked,
            dark = dark,
            accentStyle = accentStyle,
            accent = accent,
        ),
        label = "iosSwitchTrack",
    )
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr

    val haptics = rememberHaptics()
    // Skips the first run, so a switch scrolling into view stays quiet.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(checked) {
        if (settled) haptics.play(if (checked) Haptic.ToggleOn else Haptic.ToggleOff)
        settled = true
    }

    Box(
        modifier = modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .then(
                if (onCheckedChange != null) {
                    Modifier.minimumInteractiveComponentSize().toggleable(
                        value = checked,
                        enabled = enabled,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Switch,
                        onValueChange = onCheckedChange,
                    )
                } else {
                    Modifier
                },
            )
            .size(TrackWidth, TrackHeight)
            .clip(CircleShape)
            .background(track),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    val travel = (TrackWidth - ThumbWidth - ThumbPadding * 2).toPx()
                    val x = ThumbPadding.toPx() + travel * position
                    translationX = if (ltr) x else -x
                    // Grows from the edge it is leaving, so the stretch reads
                    // as reaching toward the other side.
                    transformOrigin = TransformOrigin(if (checked == ltr) 1f else 0f, 0.5f)
                    scaleX = stretch
                }
                .size(ThumbWidth, ThumbHeight)
                .shadow(2.dp, CircleShape)
                .background(IosSwitchThumbColor, CircleShape)
                .border(0.5.dp, Color.Black.copy(alpha = 0.08f), CircleShape),
        )
    }
}

/**
 * Single source of truth for checkboxes across ReChord (`22.dp` frosted squircle inside a
 * `>= 48.dp` accessible touch target).
 */
@Composable
fun ReChordGlassCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    checkedColor: Color = Color.Unspecified,
    checkmarkColor: Color = Color.Unspecified,
    onDarkOverlay: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val accent = reChordAccentOr(scheme.primary)
    val liveOnAccent = LocalReChordOnAccent.current
    val activeFill = when {
        checkedColor != Color.Unspecified -> checkedColor
        destructive -> scheme.error
        else -> accent
    }
    val activeCheck = when {
        checkmarkColor != Color.Unspecified -> checkmarkColor
        checkedColor != Color.Unspecified -> Color(computeOnAccentArgb(activeFill.toArgb()))
        destructive -> scheme.onError
        liveOnAccent != Color.Unspecified -> liveOnAccent
        else -> Color(computeOnAccentArgb(activeFill.toArgb()))
    }
    val boxShape = RoundedCornerShape(6.dp)
    val uncheckedSpec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.INPUT)

    val boxModifier = if (checked) {
        Modifier
            .size(22.dp)
            .clip(boxShape)
            .background(activeFill, boxShape)
    } else if (onDarkOverlay) {
        Modifier
            .size(22.dp)
            .clip(boxShape)
            .background(Color.White.copy(alpha = 0.10f), boxShape)
            .border(1.25.dp, Color.White.copy(alpha = 0.55f), boxShape)
    } else {
        Modifier
            .size(22.dp)
            .applyGlassSurfaceSpec(shape = boxShape, spec = uncheckedSpec, includeLiquidRim = false)
            .border(1.25.dp, scheme.outline.copy(alpha = 0.72f), boxShape)
    }

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .then(
                if (onCheckedChange != null) {
                    Modifier.minimumInteractiveComponentSize().toggleable(
                        value = checked,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onValueChange = onCheckedChange,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = boxModifier,
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = activeCheck,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/**
 * Single source of truth for horizontal settings and dialog sliders across ReChord.
 *
 * Wraps Material 3's [Slider] gesture/focus/accessibility engine (preserving vertical scroll
 * disambiguation, keyboard/D-pad stepping, TalkBack disabled/progress announcements, and exact
 * thumb hit-testing) while rendering ReChord's frosted glass `6.dp` track and crisp white `22.dp`
 * thumb matching [IosSwitch].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReChordGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val accent = reChordAccentOr(scheme.primary)
    val trackSpec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.INPUT)
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr

    val safeStart = if (valueRange.start.isFinite()) valueRange.start else 0f
    val safeEnd = if (valueRange.endInclusive.isFinite() && valueRange.endInclusive > safeStart) {
        valueRange.endInclusive
    } else {
        safeStart + 1f
    }
    val safeRange = safeStart..safeEnd
    val safeValue = if (value.isFinite()) value.coerceIn(safeStart, safeEnd) else safeStart

    Slider(
        value = safeValue,
        onValueChange = onValueChange,
        modifier = modifier.alpha(if (enabled) 1f else 0.45f),
        enabled = enabled,
        valueRange = safeRange,
        steps = steps.coerceAtLeast(0),
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .shadow(2.dp, CircleShape)
                    .background(IosSwitchThumbColor, CircleShape)
                    .border(0.75.dp, Color.Black.copy(alpha = 0.12f), CircleShape),
            )
        },
        track = { sliderState ->
            val fraction = resolveSliderFraction(sliderState.value, sliderState.valueRange)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            ) {
                val trackHeight = size.height
                val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

                drawRoundRect(
                    color = trackSpec.fillColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, trackHeight),
                    cornerRadius = corner,
                )
                if (trackSpec.borderColor.alpha > 0.001f) {
                    drawRoundRect(
                        color = trackSpec.borderColor,
                        topLeft = Offset.Zero,
                        size = Size(size.width, trackHeight),
                        cornerRadius = corner,
                        style = Stroke(width = 0.75.dp.toPx()),
                    )
                }

                val activeWidth = (size.width * fraction).coerceIn(0f, size.width)
                if (activeWidth > 0.5f) {
                    val activeLeft = if (ltr) 0f else size.width - activeWidth
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(activeLeft, 0f),
                        size = Size(activeWidth, trackHeight),
                        cornerRadius = corner,
                    )
                }
            }
        },
    )
}

private val TrackWidth = 64.dp
private val TrackHeight = 28.dp
private val ThumbWidth = 40.dp
private val ThumbHeight = 24.dp
private val ThumbPadding = 2.dp
