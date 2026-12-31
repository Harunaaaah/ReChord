package com.music.bitchord.ui.components.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.computeAccessibleAccentArgb
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlassBadgesMathTest {

    private val darkSurface = Color(0xFF0D0D0F)
    private val darkVariant = Color(0xFF1C1C1E)
    private val darkOnSurface = Color(0xFFF5F5F7)
    private val darkOnVariant = Color(0xFFA1A1AA)
    private val darkOutline = Color(0xFF2C2C2E)

    private val lightSurface = Color(0xFFF7F7FA)
    private val lightVariant = Color(0xFFEFEFF4)
    private val lightOnSurface = Color(0xFF1C1C1E)
    private val lightOnVariant = Color(0xFF636366)
    private val lightOutline = Color(0xFFD1D1D6)

    private val errorColor = Color(0xFFFF453A)

    @Test
    fun allTonesGuaranteeWcagAaContrastAcrossThemesAccentsAndFallbacks() {
        for (tone in GlassBadgeTone.entries) {
            for (style in AccentStyle.entries) {
                for (isDark in listOf(true, false)) {
                    for (isAmoled in listOf(false, true)) {
                        if (!isDark && isAmoled) continue
                        for (glassActive in listOf(true, false)) {
                            if (isAmoled && glassActive) continue
                            val surface = when {
                                isAmoled -> Color.Black
                                isDark -> darkSurface
                                else -> lightSurface
                            }
                            val variant = if (isDark) darkVariant else lightVariant
                            val onSurface = if (isDark) darkOnSurface else lightOnSurface
                            val onVariant = if (isDark) darkOnVariant else lightOnVariant
                            val outline = if (isDark) darkOutline else lightOutline
                            val primary = if (style == AccentStyle.MONOCHROME) {
                                if (isDark) Color.White else Color.Black
                            } else {
                                Color(computeAccessibleAccentArgb(style, darkTheme = isDark, artworkSeedArgb = 0xFF1DB954.toInt()))
                            }

                            val resolved = resolveGlassBadgeColors(
                                tone = tone,
                                primary = primary,
                                surface = surface,
                                surfaceVariant = variant,
                                onSurface = onSurface,
                                onSurfaceVariant = onVariant,
                                outline = outline,
                                error = errorColor,
                                accentStyle = style,
                                isDark = isDark,
                                isAmoled = isAmoled,
                                glassActive = glassActive,
                            )
                            val backdrops = if (isAmoled) listOf(Color.Black, Color(0xFF141416)) else listOf(surface, variant)
                            for (backdrop in backdrops) {
                                val effectiveBg = resolved.containerColor.compositeOver(backdrop)
                                val ratio = contrastRatio(resolved.contentColor, effectiveBg)
                                assertTrue(
                                    ratio >= 4.5f,
                                    "Expected >= 4.5:1 WCAG-AA for tone=$tone style=$style isDark=$isDark isAmoled=$isAmoled glass=$glassActive backdrop=$backdrop, got $ratio",
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun monochromeAccentAndNeutralBadgesKeepZeroChroma() {
        for (tone in listOf(GlassBadgeTone.ACCENT, GlassBadgeTone.NEUTRAL, GlassBadgeTone.HI_RES)) {
            for (isDark in listOf(true, false)) {
                val resolved = resolveGlassBadgeColors(
                    tone = tone,
                    primary = if (isDark) Color.White else Color.Black,
                    surface = if (isDark) darkSurface else lightSurface,
                    surfaceVariant = if (isDark) darkVariant else lightVariant,
                    onSurface = if (isDark) Color(0xFFF5F5F5) else Color(0xFF1C1C1C),
                    onSurfaceVariant = if (isDark) Color(0xFFA1A1A1) else Color(0xFF636363),
                    outline = if (isDark) darkOutline else lightOutline,
                    error = errorColor,
                    accentStyle = AccentStyle.MONOCHROME,
                    isDark = isDark,
                    isAmoled = false,
                    glassActive = true,
                )
                assertNeutral(resolved.borderColor, "Monochrome $tone isDark=$isDark border")
                assertNeutral(resolved.contentColor, "Monochrome $tone isDark=$isDark content")
            }
        }
    }

    @Test
    fun darkOverlayPillTokensHonorReduceDynamicBlurFallback() {
        val glass = resolveGlassDarkOverlayPillTokens(reduceDynamicBlur = false)
        assertTrue(glass.trackColor.alpha < 0.25f)
        assertTrue(glass.borderWidthDp > 0f)

        val solid = resolveGlassDarkOverlayPillTokens(reduceDynamicBlur = true)
        assertEquals(1f, solid.trackColor.alpha)
        assertEquals(1f, solid.activeColor.alpha)
        assertEquals(0f, solid.borderWidthDp)
    }

    private fun contrastRatio(fg: Color, bg: Color): Float {
        val l1 = fg.luminance()
        val l2 = bg.luminance()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun assertNeutral(color: Color, label: String) {
        val spread = maxOf(
            abs(color.red - color.green),
            abs(color.green - color.blue),
            abs(color.red - color.blue),
        )
        assertTrue(spread < 0.03f, "$label expected neutral chroma, got spread=$spread ($color)")
    }
}
