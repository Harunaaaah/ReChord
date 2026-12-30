package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.isAmoledScheme

/**
 * Surface hierarchy roles for ReChord's unified glass design system.
 *
 * Every card, toast banner, bottom sheet, dialog, dropdown menu, text input, and filter chip
 * resolves its fill, top specular sheen, and rim border through [resolveGlassSurfaceSpec] so
 * future visual tuning happens in this single file.
 */
enum class GlassSurfaceRole {
    CARD,
    BANNER,
    SHEET,
    DIALOG,
    MENU,
    INPUT,
    CHIP,
}

/**
 * Pure, immutable glass styling recipe computed by [resolveGlassSurfaceSpec].
 */
@Immutable
data class GlassSurfaceSpec(
    val isGlassActive: Boolean,
    val fillColor: Color,
    val topSheenColor: Color,
    val borderColor: Color,
    val borderWidthDp: Float,
    val sheenHeightFraction: Float,
    val maxSheenHeightDp: Float,
)

/**
 * Optional platform decorator that layers `:app`'s directional Liquid Glass rim highlight
 * onto rounded glass surfaces without coupling `:sharedUi` to `:app`.
 */
@Immutable
interface GlassRimDecorator {
    @Composable
    fun apply(modifier: Modifier, shape: CornerBasedShape): Modifier
}

/**
 * Provided once by `:app`'s `ReChordThemeHost` to attach `Modifier.liquidGlassRim(shape)`.
 * Defaults to `null` on `:tv`, `:wearos`, and JVM unit tests.
 */
val LocalGlassRimDecorator = staticCompositionLocalOf<GlassRimDecorator?> { null }

/**
 * Live gate indicating whether translucent glass and cross-window blur are permitted
 * (`!AppSettings.reduceDynamicBlur` in `:app`). Defaults to `false` where not provided
 * (such as `:tv` and `:wearos`), keeping 10-foot and watch surfaces crisp and blur-free.
 */
val LocalGlassBlurAllowed = compositionLocalOf { false }

private fun Float.safeAlpha(fallback: Float = 0f): Float =
    if (isFinite()) coerceIn(0f, 1f) else fallback

private fun Float.safeNonNegative(fallback: Float = 0f): Float =
    if (isFinite()) coerceAtLeast(0f) else fallback

/**
 * Resolves the unified glass surface recipe for any [role], theme, accent style, and
 * performance/accessibility gate.
 *
 * - **AMOLED:** stays pure `#000000` (or near-black for floating modals over dimmed scrims)
 *   with zero top light-leak sheen and crisp hairline framing.
 * - **Solid fallback (`!ambientChrome || !glassBlurAllowed`):** crisp opaque theme surface
 *   with subtle border and zero translucency.
 * - **Glass active (Dark/Light, Colored OR Monochrome):** translucent surface fill + delicate
 *   top white specular sheen + edge rim (pure neutral white/black in Monochrome; gently
 *   accent-kissed in Colored/Dynamic themes).
 */
fun resolveGlassSurfaceSpec(
    role: GlassSurfaceRole,
    surface: Color,
    surfaceVariant: Color,
    outline: Color,
    primary: Color,
    accentStyle: AccentStyle,
    isDark: Boolean,
    isAmoled: Boolean,
    ambientChrome: Boolean,
    glassBlurAllowed: Boolean,
    windowBlurActive: Boolean = false,
    selected: Boolean = false,
    focused: Boolean = false,
    containerOverride: Color = Color.Unspecified,
): GlassSurfaceSpec {
    val isMonochrome = accentStyle == AccentStyle.MONOCHROME
    val hasExplicitContainer = containerOverride != Color.Unspecified
    val baseCardFill = if (hasExplicitContainer) containerOverride else surfaceVariant
    val baseModalFill = if (hasExplicitContainer) containerOverride else surface
    val glassEnabled = !isAmoled && ambientChrome && glassBlurAllowed

    if (isAmoled) {
        return resolveAmoledSpec(
            role = role,
            outline = outline,
            primary = primary,
            isMonochrome = isMonochrome,
            windowBlurActive = windowBlurActive && glassBlurAllowed,
            selected = selected,
            focused = focused,
            containerOverride = containerOverride,
        )
    }

    if (!glassEnabled) {
        return resolveSolidFallbackSpec(
            role = role,
            baseCardFill = baseCardFill,
            baseModalFill = baseModalFill,
            outline = outline,
            primary = primary,
            selected = selected,
            focused = focused,
        )
    }

    fun rim(darkMono: Float, lightMono: Float, darkColor: Float, lightColor: Float, blend: Float = 0.35f): Color {
        if (focused) {
            return if (isMonochrome) {
                if (isDark) Color.White.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.34f)
            } else {
                primary.copy(alpha = if (isDark) 0.72f else 0.62f)
            }
        }
        return if (isMonochrome) {
            if (isDark) Color.White.copy(alpha = darkMono.safeAlpha())
            else Color.Black.copy(alpha = lightMono.safeAlpha())
        } else {
            lerp(outline, primary, blend.safeAlpha(0.35f))
                .copy(alpha = (if (isDark) darkColor else lightColor).safeAlpha())
        }
    }

    fun glassFill(base: Color, alpha: Float): Color {
        val scaled = if (hasExplicitContainer) base.alpha * alpha else alpha
        return base.copy(alpha = scaled.safeAlpha())
    }

    return when (role) {
        GlassSurfaceRole.CARD -> GlassSurfaceSpec(
            isGlassActive = true,
            fillColor = glassFill(baseCardFill, if (isDark) 0.56f else 0.68f),
            topSheenColor = Color.White.copy(alpha = (if (isDark) 0.045f else 0.22f).safeAlpha()),
            borderColor = rim(darkMono = 0.14f, lightMono = 0.10f, darkColor = 0.34f, lightColor = 0.26f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0.28f,
            maxSheenHeightDp = 72f,
        )

        GlassSurfaceRole.BANNER -> GlassSurfaceSpec(
            isGlassActive = true,
            fillColor = glassFill(baseModalFill, if (isDark) 0.90f else 0.94f),
            topSheenColor = Color.White.copy(alpha = (if (isDark) 0.06f else 0.24f).safeAlpha()),
            borderColor = rim(darkMono = 0.16f, lightMono = 0.12f, darkColor = 0.38f, lightColor = 0.28f, blend = 0.38f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0.40f,
            maxSheenHeightDp = 44f,
        )

        GlassSurfaceRole.SHEET -> {
            val fillAlpha = if (windowBlurActive) {
                if (isDark) 0.78f else 0.86f
            } else {
                if (isDark) 0.90f else 0.94f
            }
            GlassSurfaceSpec(
                isGlassActive = true,
                fillColor = glassFill(baseModalFill, fillAlpha),
                topSheenColor = Color.White.copy(alpha = (if (isDark) 0.06f else 0.26f).safeAlpha()),
                borderColor = rim(darkMono = 0.16f, lightMono = 0.12f, darkColor = 0.36f, lightColor = 0.26f),
                borderWidthDp = 0.75f,
                sheenHeightFraction = 0.18f,
                maxSheenHeightDp = 88f,
            )
        }

        GlassSurfaceRole.DIALOG -> {
            val fillAlpha = if (windowBlurActive) {
                if (isDark) 0.80f else 0.88f
            } else {
                if (isDark) 0.92f else 0.95f
            }
            GlassSurfaceSpec(
                isGlassActive = true,
                fillColor = glassFill(baseModalFill, fillAlpha),
                topSheenColor = Color.White.copy(alpha = (if (isDark) 0.07f else 0.28f).safeAlpha()),
                borderColor = rim(darkMono = 0.18f, lightMono = 0.12f, darkColor = 0.40f, lightColor = 0.28f, blend = 0.38f),
                borderWidthDp = 1.0f,
                sheenHeightFraction = 0.24f,
                maxSheenHeightDp = 84f,
            )
        }

        GlassSurfaceRole.MENU -> {
            val fillAlpha = if (windowBlurActive) {
                if (isDark) 0.82f else 0.88f
            } else {
                if (isDark) 0.88f else 0.92f
            }
            GlassSurfaceSpec(
                isGlassActive = true,
                fillColor = glassFill(baseModalFill, fillAlpha),
                topSheenColor = Color.White.copy(alpha = (if (isDark) 0.06f else 0.24f).safeAlpha()),
                borderColor = rim(darkMono = 0.16f, lightMono = 0.12f, darkColor = 0.36f, lightColor = 0.26f),
                borderWidthDp = 0.75f,
                sheenHeightFraction = 0.32f,
                maxSheenHeightDp = 56f,
            )
        }

        GlassSurfaceRole.INPUT -> GlassSurfaceSpec(
            isGlassActive = true,
            fillColor = glassFill(baseCardFill, if (isDark) 0.56f else 0.68f),
            topSheenColor = Color.White.copy(alpha = (if (isDark) 0.045f else 0.22f).safeAlpha()),
            borderColor = rim(darkMono = 0.15f, lightMono = 0.10f, darkColor = 0.34f, lightColor = 0.26f),
            borderWidthDp = if (focused) 1.25f else 0.75f,
            sheenHeightFraction = 0.45f,
            maxSheenHeightDp = 40f,
        )

        GlassSurfaceRole.CHIP -> if (selected) {
            val fill = if (isMonochrome) {
                if (isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.10f)
            } else {
                primary.copy(alpha = if (isDark) 0.24f else 0.18f)
            }
            val border = if (isMonochrome) {
                if (isDark) Color.White.copy(alpha = 0.34f) else Color.Black.copy(alpha = 0.22f)
            } else {
                primary.copy(alpha = if (isDark) 0.54f else 0.44f)
            }
            GlassSurfaceSpec(
                isGlassActive = true,
                fillColor = fill,
                topSheenColor = Color.White.copy(alpha = (if (isDark) 0.08f else 0.22f).safeAlpha()),
                borderColor = border,
                borderWidthDp = 1.0f,
                sheenHeightFraction = 0.45f,
                maxSheenHeightDp = 28f,
            )
        } else {
            GlassSurfaceSpec(
                isGlassActive = true,
                fillColor = baseCardFill.copy(alpha = (if (isDark) 0.48f else 0.60f).safeAlpha()),
                topSheenColor = Color.White.copy(alpha = (if (isDark) 0.04f else 0.18f).safeAlpha()),
                borderColor = rim(darkMono = 0.14f, lightMono = 0.10f, darkColor = 0.30f, lightColor = 0.22f, blend = 0.28f),
                borderWidthDp = 0.75f,
                sheenHeightFraction = 0.45f,
                maxSheenHeightDp = 28f,
            )
        }
    }
}

private fun resolveAmoledSpec(
    role: GlassSurfaceRole,
    outline: Color,
    primary: Color,
    isMonochrome: Boolean,
    windowBlurActive: Boolean,
    selected: Boolean,
    focused: Boolean,
    containerOverride: Color,
): GlassSurfaceSpec {
    val baseFill = if (containerOverride != Color.Unspecified) containerOverride else Color.Black
    val focusBorder = if (isMonochrome) Color.White.copy(alpha = 0.48f) else primary.copy(alpha = 0.75f)
    return when (role) {
        GlassSurfaceRole.CARD, GlassSurfaceRole.BANNER -> GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = baseFill,
            topSheenColor = Color.Transparent,
            borderColor = outline.copy(alpha = 0.55f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )

        GlassSurfaceRole.INPUT -> GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = baseFill,
            topSheenColor = Color.Transparent,
            borderColor = if (focused) focusBorder else outline.copy(alpha = 0.55f),
            borderWidthDp = if (focused) 1.25f else 0.75f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )

        GlassSurfaceRole.SHEET -> GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = Color.Black.copy(alpha = if (windowBlurActive) 0.92f else 1f),
            topSheenColor = Color.Transparent,
            borderColor = outline.copy(alpha = 0.65f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )

        GlassSurfaceRole.DIALOG -> GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = Color.Black.copy(alpha = if (windowBlurActive) 0.94f else 1f),
            topSheenColor = Color.Transparent,
            borderColor = outline.copy(alpha = 0.65f),
            borderWidthDp = 1.0f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )

        GlassSurfaceRole.MENU -> GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = Color.Black.copy(alpha = if (windowBlurActive) 0.94f else 1f),
            topSheenColor = Color.Transparent,
            borderColor = outline.copy(alpha = 0.65f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )

        GlassSurfaceRole.CHIP -> if (selected) {
            val fill = if (isMonochrome) Color.White.copy(alpha = 0.16f) else primary.copy(alpha = 0.24f)
            val border = if (isMonochrome) Color.White.copy(alpha = 0.42f) else primary.copy(alpha = 0.65f)
            GlassSurfaceSpec(
                isGlassActive = false,
                fillColor = fill,
                topSheenColor = Color.Transparent,
                borderColor = border,
                borderWidthDp = 1.0f,
                sheenHeightFraction = 0f,
                maxSheenHeightDp = 0f,
            )
        } else {
            GlassSurfaceSpec(
                isGlassActive = false,
                fillColor = Color.Black,
                topSheenColor = Color.Transparent,
                borderColor = outline.copy(alpha = 0.55f),
                borderWidthDp = 0.75f,
                sheenHeightFraction = 0f,
                maxSheenHeightDp = 0f,
            )
        }
    }
}

private fun resolveSolidFallbackSpec(
    role: GlassSurfaceRole,
    baseCardFill: Color,
    baseModalFill: Color,
    outline: Color,
    primary: Color,
    selected: Boolean,
    focused: Boolean,
): GlassSurfaceSpec = when (role) {
    GlassSurfaceRole.CARD, GlassSurfaceRole.BANNER -> GlassSurfaceSpec(
        isGlassActive = false,
        fillColor = baseCardFill,
        topSheenColor = Color.Transparent,
        borderColor = outline.copy(alpha = 0.45f),
        borderWidthDp = 0.75f,
        sheenHeightFraction = 0f,
        maxSheenHeightDp = 0f,
    )

    GlassSurfaceRole.INPUT -> GlassSurfaceSpec(
        isGlassActive = false,
        fillColor = baseCardFill,
        topSheenColor = Color.Transparent,
        borderColor = if (focused) primary.copy(alpha = 0.75f) else outline.copy(alpha = 0.50f),
        borderWidthDp = if (focused) 1.25f else 0.75f,
        sheenHeightFraction = 0f,
        maxSheenHeightDp = 0f,
    )

    GlassSurfaceRole.SHEET, GlassSurfaceRole.MENU -> GlassSurfaceSpec(
        isGlassActive = false,
        fillColor = baseModalFill,
        topSheenColor = Color.Transparent,
        borderColor = outline.copy(alpha = 0.50f),
        borderWidthDp = 0.75f,
        sheenHeightFraction = 0f,
        maxSheenHeightDp = 0f,
    )

    GlassSurfaceRole.DIALOG -> GlassSurfaceSpec(
        isGlassActive = false,
        fillColor = baseModalFill,
        topSheenColor = Color.Transparent,
        borderColor = outline.copy(alpha = 0.65f),
        borderWidthDp = 1.0f,
        sheenHeightFraction = 0f,
        maxSheenHeightDp = 0f,
    )

    GlassSurfaceRole.CHIP -> if (selected) {
        GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = primary,
            topSheenColor = Color.Transparent,
            borderColor = primary,
            borderWidthDp = 1.0f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )
    } else {
        GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = baseCardFill,
            topSheenColor = Color.Transparent,
            borderColor = outline.copy(alpha = 0.50f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )
    }
}

/**
 * Resolves accessible foreground text/icon color for [GlassSurfaceRole.CHIP].
 * Translucent glass pills and AMOLED outlined pills keep high-contrast `onSurface`, while
 * opaque solid-fallback selected pills filled with `primary` use `onPrimary`.
 */
fun resolveGlassChipContentColor(
    spec: GlassSurfaceSpec,
    selected: Boolean,
    isAmoled: Boolean,
    onSurface: Color,
    onPrimary: Color,
): Color = if (selected && !spec.isGlassActive && !isAmoled) onPrimary else onSurface

/**
 * Resolves the backdrop dim scrim opacity behind modal dialogs across Dark, Light, and AMOLED.
 */
fun resolveGlassDialogDimAmount(
    isDark: Boolean,
    isAmoled: Boolean,
): Float = when {
    isAmoled -> 0.45f
    isDark -> 0.36f
    else -> 0.24f
}

/**
 * Unified segmented-control glass well fill. Supports both colored themes and neutral
 * frosted glass in [AccentStyle.MONOCHROME].
 */
fun resolveGlassSegmentedTrack(
    accentStyle: AccentStyle,
    light: Boolean,
    glassActive: Boolean = true,
): Color = when {
    !glassActive -> Color(0xFF767680).copy(alpha = if (light) 0.12f else 0.24f)
    light -> Color.Black.copy(alpha = 0.05f)
    else -> Color.White.copy(alpha = 0.07f)
}

/**
 * Unified segmented-control selected pill fill.
 * - When [glassActive] is true: tinted frosted glass for colored accents and neutral frosted
 *   glass for [AccentStyle.MONOCHROME].
 * - When [glassActive] is false (AMOLED / Reduce Dynamic Blur / Low Graphics / TV): preserves
 *   a crisp solid accent-tinted pill for colored themes so accent identity is never lost, and
 *   returns `null` for Monochrome (letting the caller use its classic neutral pill).
 */
fun resolveGlassSegmentedPill(
    accent: Color,
    accentStyle: AccentStyle,
    light: Boolean,
    glassActive: Boolean = true,
    isAmoled: Boolean = false,
): Color? {
    val isColored = accentStyle != AccentStyle.MONOCHROME && accent != Color.Unspecified
    if (!glassActive) {
        if (!isColored) return if (isAmoled) Color(0xFF242426) else null
        val base = when {
            isAmoled -> Color(0xFF141416)
            light -> Color.White
            else -> Color(0xFF2C2C2E)
        }
        return lerp(base, accent, if (light) 0.22f else 0.28f)
    }
    if (!isColored) {
        return if (light) Color.White.copy(alpha = 0.82f) else Color.White.copy(alpha = 0.16f)
    }
    return accent.copy(alpha = if (light) 0.22f else 0.25f)
}

/**
 * Unified segmented-control selected pill border rim.
 */
fun resolveGlassSegmentedBorder(
    accent: Color,
    accentStyle: AccentStyle,
    light: Boolean,
    glassActive: Boolean = true,
    isAmoled: Boolean = false,
): Color? {
    val isColored = accentStyle != AccentStyle.MONOCHROME && accent != Color.Unspecified
    if (!glassActive) {
        if (isColored) return accent.copy(alpha = if (light) 0.42f else 0.50f)
        return if (isAmoled) Color.White.copy(alpha = 0.22f) else null
    }
    if (!isColored) {
        return if (light) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.24f)
    }
    return accent.copy(alpha = if (light) 0.42f else 0.50f)
}

/**
 * Computes the current [GlassSurfaceSpec] from composition locals for any [role].
 */
@Composable
fun rememberGlassSurfaceSpec(
    role: GlassSurfaceRole,
    windowBlurActive: Boolean = false,
    selected: Boolean = false,
    focused: Boolean = false,
    containerOverride: Color = Color.Unspecified,
): GlassSurfaceSpec {
    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val isDark = scheme.background.luminance() < 0.5f
    val effects = LocalGraphicsEffects.current
    val accentStyle = LocalAccentStyle.current
    val liveAccent = LocalReChordAccent.current
    val primary = if (liveAccent != Color.Unspecified) liveAccent else scheme.primary
    val glassBlurAllowed = LocalGlassBlurAllowed.current
    return resolveGlassSurfaceSpec(
        role = role,
        surface = scheme.surface,
        surfaceVariant = scheme.surfaceVariant,
        outline = scheme.outline,
        primary = primary,
        accentStyle = accentStyle,
        isDark = isDark,
        isAmoled = isAmoled,
        ambientChrome = effects.ambientChrome,
        glassBlurAllowed = glassBlurAllowed,
        windowBlurActive = windowBlurActive,
        selected = selected,
        focused = focused,
        containerOverride = containerOverride,
    )
}

/** Shared top specular sheen draw modifier reused by [applyGlassSurfaceSpec] and [ReChordGlassDropdownMenu]. */
internal fun Modifier.glassTopSheen(spec: GlassSurfaceSpec): Modifier {
    val sheenFraction = spec.sheenHeightFraction.safeAlpha()
    val maxSheenDp = spec.maxSheenHeightDp.safeNonNegative()
    if (spec.topSheenColor.alpha <= 0.001f || sheenFraction <= 0f) return this
    return drawBehind {
        val h = size.height
        if (h.isFinite() && h > 0f) {
            val cap = if (maxSheenDp > 0f) maxSheenDp.dp.toPx() else h
            val endY = (h * sheenFraction).coerceAtMost(cap)
            if (endY.isFinite() && endY > 0f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(spec.topSheenColor, Color.Transparent),
                        startY = 0f,
                        endY = endY,
                    ),
                )
            }
        }
    }
}

/**
 * Draws a hairline border along only the top rounded contour of a bottom-anchored sheet
 * (skipping the bottom edge so no 1px line shows beneath the navigation bar).
 */
private fun Modifier.glassTopEdgeBorder(
    shape: CornerBasedShape,
    widthDp: Float,
    color: Color,
): Modifier = drawBehind {
    val strokePx = widthDp.dp.toPx()
    if (!strokePx.isFinite() || strokePx <= 0f || size.width <= 0f || size.height <= 0f) return@drawBehind
    val half = strokePx / 2f
    val maxR = minOf(size.width / 2f, size.height)
    val tl = shape.topStart.toPx(size, this).coerceIn(0f, maxR)
    val tr = shape.topEnd.toPx(size, this).coerceIn(0f, maxR)
    val path = Path().apply {
        moveTo(half, tl.coerceAtLeast(half))
        if (tl > half) {
            arcTo(
                rect = Rect(half, half, tl * 2f - half, tl * 2f - half),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
        } else {
            lineTo(half, half)
        }
        lineTo((size.width - tr).coerceAtLeast(tl), half)
        if (tr > half) {
            arcTo(
                rect = Rect(size.width - tr * 2f + half, half, size.width - half, tr * 2f - half),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
        } else {
            lineTo(size.width - half, half)
        }
    }
    drawPath(path = path, color = color, style = Stroke(width = strokePx))
}

/**
 * Applies a resolved [GlassSurfaceSpec] (clip, fill, top specular sheen, hairline border, and
 * optional directional Liquid Glass rim for modal/elevated surfaces).
 */
@Composable
fun Modifier.applyGlassSurfaceSpec(
    shape: Shape,
    spec: GlassSurfaceSpec,
    includeLiquidRim: Boolean = false,
    topEdgeBorderOnly: Boolean = false,
): Modifier {
    val rimDecorator = if (includeLiquidRim && spec.isGlassActive) LocalGlassRimDecorator.current else null
    val borderWidth = spec.borderWidthDp.safeNonNegative()
    val borderModifier = when {
        borderWidth <= 0f || spec.borderColor.alpha <= 0.001f -> Modifier
        topEdgeBorderOnly && shape == RectangleShape -> Modifier
        topEdgeBorderOnly && shape is CornerBasedShape ->
            Modifier.glassTopEdgeBorder(shape = shape, widthDp = borderWidth, color = spec.borderColor)
        else -> Modifier.border(borderWidth.dp, spec.borderColor, shape)
    }
    val base = this
        .clip(shape)
        .background(spec.fillColor, shape)
        .glassTopSheen(spec)
        .then(borderModifier)
    return if (rimDecorator != null && shape is CornerBasedShape) {
        rimDecorator.apply(base, shape)
    } else {
        base
    }
}

/** Unified glass card modifier for Settings groups, Home/Library cards, and inline panels. */
@Composable
fun Modifier.rechordGlassCard(
    shape: Shape = RoundedCornerShape(16.dp),
    containerOverride: Color = Color.Unspecified,
): Modifier = applyGlassSurfaceSpec(
    shape = shape,
    spec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.CARD,
        containerOverride = containerOverride,
    ),
    includeLiquidRim = false,
)

/** Unified glass banner modifier for floating toast notices and fast-scroll indicators. */
@Composable
fun Modifier.rechordGlassBanner(
    shape: Shape = RoundedCornerShape(16.dp),
): Modifier = applyGlassSurfaceSpec(
    shape = shape,
    spec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.BANNER),
    includeLiquidRim = true,
)

/** Unified glass input modifier for search bars, PillTextField, and sheet/dialog text fields. */
@Composable
fun Modifier.rechordGlassInput(
    shape: Shape = RoundedCornerShape(14.dp),
    focused: Boolean = false,
    containerOverride: Color = Color.Unspecified,
): Modifier = applyGlassSurfaceSpec(
    shape = shape,
    spec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.INPUT,
        focused = focused,
        containerOverride = containerOverride,
    ),
    includeLiquidRim = false,
)

/** Unified glass modal sheet modifier used by [ReChordGlassModalBottomSheet]. */
@Composable
fun Modifier.rechordGlassSheet(
    shape: Shape = GlassSheetShape,
    windowBlurActive: Boolean = false,
): Modifier = applyGlassSurfaceSpec(
    shape = shape,
    spec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.SHEET,
        windowBlurActive = windowBlurActive,
    ),
    includeLiquidRim = true,
    topEdgeBorderOnly = true,
)

/** Unified glass dialog modifier for modal dialogs and alerts. */
@Composable
fun Modifier.rechordGlassDialog(
    shape: Shape = RoundedCornerShape(24.dp),
    windowBlurActive: Boolean = false,
): Modifier = applyGlassSurfaceSpec(
    shape = shape,
    spec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.DIALOG,
        windowBlurActive = windowBlurActive,
    ),
    includeLiquidRim = true,
)

/**
 * Resolves the top specular sheen and hairline border layered over full-bleed artwork cards
 * (Hero Spotlight, Speed Dial tiles, Top Picks, Mix Station tiles).
 *
 * Uses a dark-scrim-safe neutral highlight when glass is active so Light mode never paints a
 * milky veil over darkened album art, and drops cleanly to zero sheen + hairline border in
 * AMOLED and Solid Fallback modes.
 */
fun resolveGlassArtworkOverlaySpec(cardSpec: GlassSurfaceSpec): GlassSurfaceSpec =
    if (cardSpec.isGlassActive) {
        GlassSurfaceSpec(
            isGlassActive = true,
            fillColor = Color.Transparent,
            topSheenColor = Color.White.copy(alpha = 0.08f),
            borderColor = Color.White.copy(alpha = 0.18f),
            borderWidthDp = 0.75f,
            sheenHeightFraction = 0.28f,
            maxSheenHeightDp = 64f,
        )
    } else {
        GlassSurfaceSpec(
            isGlassActive = false,
            fillColor = Color.Transparent,
            topSheenColor = Color.Transparent,
            borderColor = cardSpec.borderColor,
            borderWidthDp = cardSpec.borderWidthDp,
            sheenHeightFraction = 0f,
            maxSheenHeightDp = 0f,
        )
    }

/**
 * Layers a lightweight glass specular top sheen and hairline rim over full-bleed artwork cards
 * without adding any live blur pass inside scrolling lists.
 */
@Composable
fun Modifier.rechordGlassArtworkOverlay(
    shape: Shape,
): Modifier {
    val spec = resolveGlassArtworkOverlaySpec(rememberGlassSurfaceSpec(role = GlassSurfaceRole.CARD))
    val borderWidth = spec.borderWidthDp.safeNonNegative()
    val borderModifier = if (borderWidth > 0f && spec.borderColor.alpha > 0.001f) {
        Modifier.border(borderWidth.dp, spec.borderColor, shape)
    } else {
        Modifier
    }
    return this
        .clip(shape)
        .glassTopSheen(spec)
        .then(borderModifier)
}

/**
 * Translucent glass sticky bar backdrop (e.g. Library inline search header) with top sheen
 * and a single bottom hairline divider so scrolling grids glide cleanly beneath it.
 */
@Composable
fun Modifier.rechordGlassStickyBar(): Modifier {
    val spec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.BANNER)
    val borderWidth = spec.borderWidthDp.safeNonNegative()
    return this
        .background(spec.fillColor)
        .glassTopSheen(spec)
        .drawBehind {
            if (borderWidth > 0f && spec.borderColor.alpha > 0.001f && size.width > 0f && size.height > 0f) {
                val strokePx = borderWidth.dp.toPx()
                if (strokePx.isFinite() && strokePx > 0f) {
                    val y = size.height - strokePx / 2f
                    drawLine(
                        color = spec.borderColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokePx,
                    )
                }
            }
        }
}

/** Default rounded top shape shared by ReChord glass bottom sheets. */
val GlassSheetShape: CornerBasedShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
