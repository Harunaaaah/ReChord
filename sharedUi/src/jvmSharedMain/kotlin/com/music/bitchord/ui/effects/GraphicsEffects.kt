package com.music.bitchord.ui.effects

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.settings.GraphicsEffects
import com.music.bitchord.ui.graphics.ColorUtils

/** The effects chosen under Graphics quality. Where nothing provides them (the TV app), the default look. */
val LocalGraphicsEffects = staticCompositionLocalOf { GraphicsEffects() }

/** Whether things cast shadows, for a shadow that is drawn by hand. */
val castsShadows: Boolean
    @Composable @ReadOnlyComposable
    get() = LocalGraphicsEffects.current.shadows

/** Whether elevated artwork casts a cover-tinted glow shadow. */
val castsColoredShadows: Boolean
    @Composable @ReadOnlyComposable
    get() = LocalGraphicsEffects.current.let { it.shadows && it.coloredShadows }

/**
 * Resolves a cover accent into a vivid, dark-safe shadow tint for Android's `RenderNode`
 * ambient/spot shadow channels, falling back to [DefaultShadowColor] when disabled, unspecified,
 * or near-neutral (monochrome covers keep a crisp dark shadow rather than a white halo).
 */
internal fun resolveColoredShadowColor(tint: Color, enabled: Boolean): Color {
    if (!enabled || tint == Color.Unspecified || tint.alpha <= 0.01f) return DefaultShadowColor
    val chroma = maxOf(tint.red, tint.green, tint.blue) - minOf(tint.red, tint.green, tint.blue)
    if (chroma < 0.12f) return DefaultShadowColor
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(tint.toArgb(), hsl)
    hsl[1] = (hsl[1] * 1.25f).coerceIn(0.35f, 0.95f)
    hsl[2] = hsl[2].coerceIn(0.32f, 0.56f)
    return Color(ColorUtils.HSLToColor(hsl))
}

/**
 * [Modifier.shadow], for as long as shadows are on. With them off it still clips to [shape] when [clip] asks for
 * it, which is what rounds the corners of whatever is inside.
 */
@Composable
fun Modifier.effectShadow(
    elevation: Dp,
    shape: Shape = RectangleShape,
    clip: Boolean = elevation > 0.dp,
    ambientColor: Color = DefaultShadowColor,
    spotColor: Color = DefaultShadowColor,
): Modifier = when {
    castsShadows -> shadow(elevation, shape, clip, ambientColor, spotColor)
    clip -> clip(shape)
    else -> this
}

/**
 * Casts an artwork-tinted glow shadow when both shadows and colored shadows are enabled,
 * falling back cleanly to [effectShadow] (neutral shadow) or plain [clip].
 */
@Composable
fun Modifier.coloredArtworkShadow(
    tint: Color,
    elevation: Dp,
    shape: Shape = RectangleShape,
    clip: Boolean = elevation > 0.dp,
): Modifier {
    val glow = resolveColoredShadowColor(tint, castsColoredShadows)
    return effectShadow(
        elevation = elevation,
        shape = shape,
        clip = clip,
        ambientColor = glow,
        spotColor = glow,
    )
}

/**
 * Subtle spring press depression (`1f -> 0.97f`) in the draw phase (`graphicsLayer`), causing zero
 * layout invalidation and acting as a no-op when [reduceAnimation] is enabled.
 */
@Composable
fun Modifier.tactileCardPress(
    interactionSource: InteractionSource,
    reduceAnimation: Boolean = false,
    pressedScale: Float = 0.97f,
): Modifier {
    if (reduceAnimation) return this
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "tactileCardPress",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
