package com.music.bitchord.ui.components.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.computeAccessibleAccentArgb
import com.music.bitchord.data.settings.computeOnAccentArgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlassControlsMathTest {

    @Test
    fun primaryButtonGuaranteesWcagAaContrastAcrossAllAccentStyles() {
        val darkOnSurface = Color(0xFFF5F5F7)
        val lightOnSurface = Color(0xFF1C1C1E)
        val errorColor = Color(0xFFFF453A)
        val onErrorColor = Color.White

        for (style in AccentStyle.entries) {
            for (isDark in listOf(true, false)) {
                for (isAmoled in listOf(false, true)) {
                    if (!isDark && isAmoled) continue
                    val accentArgb = if (style == AccentStyle.MONOCHROME) {
                        if (isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                    } else {
                        computeAccessibleAccentArgb(style, darkTheme = isDark, artworkSeedArgb = 0xFF1DB954.toInt())
                    }
                    val accent = Color(accentArgb)
                    val onAccent = Color(computeOnAccentArgb(accentArgb))
                    val colors = resolvePrimaryButtonColors(
                        accent = accent,
                        onAccent = onAccent,
                        error = errorColor,
                        onError = onErrorColor,
                        onSurface = if (isDark) darkOnSurface else lightOnSurface,
                        isAmoled = isAmoled,
                        destructive = false,
                    )
                    val ratio = contrastRatio(colors.contentColor, colors.containerColor)
                    assertTrue(
                        ratio >= 4.5f,
                        "Expected WCAG-AA >= 4.5:1 for $style isDark=$isDark isAmoled=$isAmoled, got $ratio",
                    )
                }
            }
        }
    }

    @Test
    fun primaryButtonComputesAccessibleFallbackWhenOnAccentIsUnspecified() {
        val whiteFill = resolvePrimaryButtonColors(
            accent = Color.White,
            onAccent = Color.Unspecified,
            error = Color(0xFFFF453A),
            onError = Color.White,
            onSurface = Color.White,
            isAmoled = false,
        )
        assertTrue(contrastRatio(whiteFill.contentColor, whiteFill.containerColor) >= 4.5f)

        val customDarkFill = resolvePrimaryButtonColors(
            accent = Color.White,
            onAccent = Color.Black,
            error = Color(0xFFFF453A),
            onError = Color.White,
            onSurface = Color.White,
            isAmoled = false,
            containerOverride = Color(0xFF1A1A2E),
        )
        assertTrue(contrastRatio(customDarkFill.contentColor, customDarkFill.containerColor) >= 4.5f)
    }

    @Test
    fun destructiveButtonsRouteToErrorColorAndOverridesWin() {
        val error = Color(0xFFFF453A)
        val primary = resolvePrimaryButtonColors(
            accent = Color(0xFFBB86FC),
            onAccent = Color.Black,
            error = error,
            onError = Color.White,
            onSurface = Color.White,
            isAmoled = false,
            destructive = true,
        )
        assertEquals(error, primary.containerColor)
        assertEquals(Color.White, primary.contentColor)

        assertEquals(error, resolveGlassButtonContentColor(Color.White, error, destructive = true))
        assertEquals(Color.White, resolveGlassButtonContentColor(Color.White, error, destructive = false))
        assertEquals(Color.Cyan, resolveGlassButtonContentColor(Color.White, error, destructive = true, contentOverride = Color.Cyan))

        assertEquals(error, resolveTextButtonContentColor(Color(0xFFBB86FC), error, destructive = true))
        assertEquals(Color(0xFFBB86FC), resolveTextButtonContentColor(Color(0xFFBB86FC), error, destructive = false))
        assertEquals(Color.Yellow, resolveTextButtonContentColor(Color(0xFFBB86FC), error, destructive = true, contentOverride = Color.Yellow))
    }

    @Test
    fun amoledDisabledPrimaryButtonUsesOpaqueDarkPill() {
        val amoled = resolvePrimaryButtonColors(
            accent = Color.White,
            onAccent = Color.Black,
            error = Color(0xFFFF453A),
            onError = Color.White,
            onSurface = Color.White,
            isAmoled = true,
        )
        assertEquals(1f, amoled.disabledContainerColor.alpha)
        assertTrue(amoled.disabledContainerColor.luminance() < 0.05f)

        val customDisabled = resolvePrimaryButtonColors(
            accent = Color.White,
            onAccent = Color.Black,
            error = Color(0xFFFF453A),
            onError = Color.White,
            onSurface = Color.White,
            isAmoled = true,
            containerOverride = Color.White,
            contentOverride = Color.Black,
            disabledContainerOverride = Color.White.copy(alpha = 0.16f),
            disabledContentOverride = Color.LightGray,
        )
        assertEquals(Color.White.copy(alpha = 0.16f), customDisabled.disabledContainerColor)
        assertEquals(Color.LightGray, customDisabled.disabledContentColor)
    }

    @Test
    fun sliderFractionClampsAndGuardsNonFiniteRanges() {
        assertEquals(0f, resolveSliderFraction(0.5f, 0.5f..2.0f), 0.0001f)
        assertEquals(1f, resolveSliderFraction(2.0f, 0.5f..2.0f), 0.0001f)
        assertEquals(0.5f, resolveSliderFraction(1.25f, 0.5f..2.0f), 0.0001f)
        assertEquals(0f, resolveSliderFraction(-10f, 0f..10f), 0.0001f)
        assertEquals(1f, resolveSliderFraction(99f, 0f..10f), 0.0001f)
        assertEquals(0f, resolveSliderFraction(Float.NaN, 0f..1f), 0.0001f)
        assertEquals(0f, resolveSliderFraction(Float.POSITIVE_INFINITY, 0f..1f), 0.0001f)
        assertEquals(0f, resolveSliderFraction(5f, 5f..5f), 0.0001f)
    }

    @Test
    fun sliderSnappingHonorsDiscreteStepsAndBounds() {
        // 3 steps = 4 equal intervals: 0, 25, 50, 75, 100
        assertEquals(0f, snapSliderValue(0.08f, 0f..100f, steps = 3), 0.001f)
        assertEquals(25f, snapSliderValue(0.24f, 0f..100f, steps = 3), 0.001f)
        assertEquals(50f, snapSliderValue(0.51f, 0f..100f, steps = 3), 0.001f)
        assertEquals(100f, snapSliderValue(1.5f, 0f..100f, steps = 3), 0.001f)
        // Continuous mode (steps = 0)
        assertEquals(1.25f, snapSliderValue(0.5f, 0.5f..2.0f, steps = 0), 0.001f)
        // Non-finite guard
        assertEquals(0.5f, snapSliderValue(Float.NaN, 0.5f..2.0f, steps = 4), 0.001f)
    }

    @Test
    fun sharedIosSwitchThumbAlwaysWhiteAndTrackRespectsMonochromeAndAccent() {
        assertEquals(Color.White, IosSwitchThumbColor)
        val amber = Color(0xFFFF9F0A)
        assertEquals(amber, resolveIosSwitchTrackColor(checked = true, dark = true, accentStyle = AccentStyle.RECHORD, accent = amber))
        assertEquals(Color(0xFF30D158), resolveIosSwitchTrackColor(checked = true, dark = true, accentStyle = AccentStyle.MONOCHROME, accent = Color.White))
        assertEquals(Color(0xFF34C759), resolveIosSwitchTrackColor(checked = true, dark = false, accentStyle = AccentStyle.MONOCHROME, accent = Color.Black))
        assertEquals(0.36f, resolveIosSwitchTrackColor(checked = false, dark = true, accentStyle = AccentStyle.RECHORD, accent = amber).alpha, 0.005f)
        assertEquals(0.22f, resolveIosSwitchTrackColor(checked = false, dark = false, accentStyle = AccentStyle.RECHORD, accent = amber).alpha, 0.005f)
    }

    private fun contrastRatio(fg: Color, bg: Color): Float {
        val l1 = fg.luminance()
        val l2 = bg.luminance()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
