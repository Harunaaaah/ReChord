package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.isAmoledScheme
import java.util.Locale

/**
 * Semantic tone families for compact status badges and metadata mini-pills across ReChord.
 */
enum class GlassBadgeTone {
    ACCENT,
    NEUTRAL,
    HI_RES,
    WARNING,
    LIVE,
}

/**
 * Pure, immutable color tokens computed by [resolveGlassBadgeColors].
 */
@Immutable
data class GlassBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
    val borderWidthDp: Float,
)

/**
 * Shared frosted dark-overlay pill tokens for pills rendered over darkened Now Playing artwork
 * (such as queue autoplay mode pills and artwork-candidate labels).
 */
@Immutable
data class GlassDarkOverlayPillTokens(
    val trackColor: Color,
    val activeColor: Color,
    val borderColor: Color,
    val borderWidthDp: Float,
)

/**
 * Resolves dark-overlay pill tokens honoring [reduceDynamicBlur] solid fallback.
 */
fun resolveGlassDarkOverlayPillTokens(reduceDynamicBlur: Boolean): GlassDarkOverlayPillTokens =
    if (reduceDynamicBlur) {
        GlassDarkOverlayPillTokens(
            trackColor = Color(0xFF242426),
            activeColor = Color(0xFF3A3A3E),
            borderColor = Color.Transparent,
            borderWidthDp = 0f,
        )
    } else {
        GlassDarkOverlayPillTokens(
            trackColor = Color.White.copy(alpha = 0.10f),
            activeColor = Color.White.copy(alpha = 0.22f),
            borderColor = Color.White.copy(alpha = 0.16f),
            borderWidthDp = 0.5f,
        )
    }

private fun badgeContrastRatio(fg: Color, bg: Color): Float {
    val l1 = fg.luminance()
    val l2 = bg.luminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

private fun ensureBadgeContrast(
    preferred: Color,
    container: Color,
    backdrops: List<Color>,
    fallback: Color,
    minRatio: Float = 4.5f,
): Color {
    fun worstContrast(fg: Color): Float =
        backdrops.minOf { bg -> badgeContrastRatio(fg, container.compositeOver(bg)) }
    if (worstContrast(preferred) >= minRatio) return preferred
    val primaryBg = container.compositeOver(backdrops.first())
    val target = if (primaryBg.luminance() < 0.5f) Color.White else Color.Black
    for (step in 1..10) {
        val candidate = lerp(preferred, target, step / 10f)
        if (worstContrast(candidate) >= minRatio) return candidate
    }
    return if (worstContrast(fallback) >= minRatio) fallback else target
}

/**
 * Pure WCAG-AA (`>= 4.5:1`) badge color resolver across all [GlassBadgeTone]s, [AccentStyle]s,
 * Dark/Light/AMOLED themes, and Solid fallback modes.
 */
fun resolveGlassBadgeColors(
    tone: GlassBadgeTone,
    primary: Color,
    surface: Color,
    surfaceVariant: Color,
    onSurface: Color,
    onSurfaceVariant: Color,
    outline: Color,
    error: Color,
    accentStyle: AccentStyle,
    isDark: Boolean,
    isAmoled: Boolean,
    glassActive: Boolean,
): GlassBadgeColors {
    val isMonochrome = accentStyle == AccentStyle.MONOCHROME
    val backdrops = if (isAmoled) listOf(Color.Black, Color(0xFF141416)) else listOf(surface, surfaceVariant)

    return when (tone) {
        GlassBadgeTone.ACCENT -> {
            if (isMonochrome) {
                val container = when {
                    isAmoled -> Color(0xFF1A1A1C)
                    glassActive && isDark -> Color.White.copy(alpha = 0.14f)
                    glassActive -> Color.Black.copy(alpha = 0.08f)
                    isDark -> Color(0xFF262629)
                    else -> Color(0xFFE6E6EB)
                }
                val border = when {
                    isAmoled -> Color.White.copy(alpha = 0.30f)
                    isDark -> Color.White.copy(alpha = 0.22f)
                    else -> Color.Black.copy(alpha = 0.14f)
                }
                GlassBadgeColors(
                    containerColor = container,
                    contentColor = ensureBadgeContrast(onSurface, container, backdrops, onSurface),
                    borderColor = border,
                    borderWidthDp = 0.75f,
                )
            } else {
                val container = if (isAmoled) {
                    primary.copy(alpha = 0.18f).compositeOver(Color.Black)
                } else {
                    primary.copy(alpha = if (isDark) 0.18f else 0.14f)
                }
                val border = primary.copy(alpha = if (isDark) 0.38f else 0.30f)
                GlassBadgeColors(
                    containerColor = container,
                    contentColor = ensureBadgeContrast(primary, container, backdrops, onSurface),
                    borderColor = border,
                    borderWidthDp = 0.75f,
                )
            }
        }

        GlassBadgeTone.NEUTRAL -> {
            val container = when {
                isAmoled -> Color(0xFF141416)
                glassActive -> surfaceVariant.copy(alpha = if (isDark) 0.62f else 0.76f)
                else -> surfaceVariant
            }
            val border = when {
                isMonochrome && isDark -> Color.White.copy(alpha = 0.18f)
                isMonochrome -> Color.Black.copy(alpha = 0.12f)
                else -> outline.copy(alpha = if (isDark) 0.45f else 0.36f)
            }
            GlassBadgeColors(
                containerColor = container,
                contentColor = ensureBadgeContrast(onSurfaceVariant, container, backdrops, onSurface),
                borderColor = border,
                borderWidthDp = 0.75f,
            )
        }

        GlassBadgeTone.HI_RES -> {
            val container = when {
                isAmoled -> Color.Transparent
                glassActive && isDark -> Color.White.copy(alpha = 0.06f)
                glassActive -> Color.Black.copy(alpha = 0.04f)
                else -> Color.Transparent
            }
            val content = ensureBadgeContrast(onSurface, container, backdrops, onSurface)
            GlassBadgeColors(
                containerColor = container,
                contentColor = content,
                borderColor = content.copy(alpha = 0.68f),
                borderWidthDp = 1.0f,
            )
        }

        GlassBadgeTone.WARNING -> {
            val amber = if (isDark) Color(0xFFFFB340) else Color(0xFFB25E00)
            val container = if (isAmoled) {
                amber.copy(alpha = 0.18f).compositeOver(Color.Black)
            } else {
                amber.copy(alpha = if (isDark) 0.18f else 0.14f)
            }
            GlassBadgeColors(
                containerColor = container,
                contentColor = ensureBadgeContrast(amber, container, backdrops, onSurface),
                borderColor = amber.copy(alpha = if (isDark) 0.40f else 0.34f),
                borderWidthDp = 0.75f,
            )
        }

        GlassBadgeTone.LIVE -> {
            val liveTint = if (error != Color.Unspecified) error else Color(0xFFFF453A)
            val container = if (isAmoled) {
                liveTint.copy(alpha = 0.20f).compositeOver(Color.Black)
            } else {
                liveTint.copy(alpha = if (isDark) 0.20f else 0.14f)
            }
            GlassBadgeColors(
                containerColor = container,
                contentColor = ensureBadgeContrast(liveTint, container, backdrops, onSurface),
                borderColor = liveTint.copy(alpha = if (isDark) 0.44f else 0.36f),
                borderWidthDp = 0.75f,
            )
        }
    }
}

/**
 * Resolves [GlassBadgeColors] from the active MaterialTheme and glass composition locals.
 */
@Composable
fun rememberGlassBadgeColors(tone: GlassBadgeTone): GlassBadgeColors {
    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val isDark = scheme.background.luminance() < 0.5f
    val effects = LocalGraphicsEffects.current
    val accentStyle = LocalAccentStyle.current
    val liveAccent = LocalReChordAccent.current
    val primary = if (liveAccent != Color.Unspecified) liveAccent else scheme.primary
    val glassActive = !isAmoled && effects.ambientChrome && LocalGlassBlurAllowed.current
    return resolveGlassBadgeColors(
        tone = tone,
        primary = primary,
        surface = scheme.surface,
        surfaceVariant = scheme.surfaceVariant,
        onSurface = scheme.onSurface,
        onSurfaceVariant = scheme.onSurfaceVariant,
        outline = scheme.outline,
        error = scheme.error,
        accentStyle = accentStyle,
        isDark = isDark,
        isAmoled = isAmoled,
        glassActive = glassActive,
    )
}

/**
 * Single source of truth for compact status badges and metadata mini-pills across ReChord.
 */
@Composable
fun ReChordBadge(
    text: String,
    tone: GlassBadgeTone = GlassBadgeTone.ACCENT,
    modifier: Modifier = Modifier,
    uppercase: Boolean = false,
    shape: Shape = RoundedCornerShape(6.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
    textStyle: TextStyle? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = rememberGlassBadgeColors(tone)
    val displayText = if (uppercase) text.uppercase(Locale.ROOT) else text
    val borderMod = if (colors.borderWidthDp > 0f && colors.borderColor.alpha > 0.001f) {
        Modifier.border(colors.borderWidthDp.dp, colors.borderColor, shape)
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.containerColor, shape)
            .then(borderMod)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.contentColor) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text = displayText,
                style = textStyle ?: MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
