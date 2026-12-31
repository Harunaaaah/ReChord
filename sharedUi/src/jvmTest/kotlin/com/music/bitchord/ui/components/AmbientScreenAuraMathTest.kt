package com.music.bitchord.ui.components

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.AppBackdropStyle
import com.music.bitchord.ui.theme.isAmoledScheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AmbientScreenAuraMathTest {

    @Test
    fun scrollAlphaFadesContinuouslyAcrossShortLeadingItemsWithoutPop() {
        val prefix = intArrayOf(72, 120)
        assertEquals(1f, ambientAuraScrollAlpha(0, 0, 260f, prefix), 0.0001f)
        // Crossing the boundary from item 0 (height 72) into item 1 (offset 0) must be continuous.
        val endOfItem0 = ambientAuraScrollAlpha(0, 72, 260f, prefix)
        val startOfItem1 = ambientAuraScrollAlpha(1, 0, 260f, prefix)
        assertEquals(endOfItem0, startOfItem1, 0.0001f)
        assertTrue(startOfItem1 > 0.75f, "Aura must still be visible right after a short 72px header")
        // Halfway through fade distance (72 + 58 = 130 / 260 = 0.5)
        assertEquals(0.5f, ambientAuraScrollAlpha(1, 58, 260f, prefix), 0.001f)
        // Fully faded by 260px (72 + 120 + 68 = 260)
        assertEquals(0f, ambientAuraScrollAlpha(2, 68, 260f, prefix), 0.0001f)
        assertEquals(0f, ambientAuraScrollAlpha(5, 0, 260f, prefix), 0.0001f)
    }

    @Test
    fun neutralCoverFallsBackToAccentAndMonochromeIdleIsTransparent() {
        val brandAccent = Color(0xFFA78BFA)
        val paleOffWhite = 0xFFFFFDFB.toInt()
        val pureGray = 0xFF808080.toInt()

        assertEquals(
            brandAccent,
            resolveAmbientAuraPrimary(paleOffWhite, brandAccent, isMonochrome = false, isDark = true),
        )
        assertEquals(
            brandAccent,
            resolveAmbientAuraPrimary(pureGray, brandAccent, isMonochrome = false, isDark = true),
        )
        assertEquals(
            Color.Transparent,
            resolveAmbientAuraPrimary(null, Color.White, isMonochrome = true, isDark = true),
        )
        val vivid = resolveAmbientAuraPrimary(0xFF1DB954.toInt(), brandAccent, isMonochrome = false, isDark = true)
        assertTrue(vivid != Color.Transparent && vivid != brandAccent)
    }

    @Test
    fun isAmoledSchemeDistinguishesTrueAmoledFromNonReChordDarkScheme() {
        val nonReChordDark = darkColorScheme(background = Color.Black, surface = Color(0xFF0D0D0F))
        val trueAmoled = darkColorScheme(background = Color.Black, surface = Color.Black)
        assertFalse(nonReChordDark.isAmoledScheme())
        assertTrue(trueAmoled.isAmoledScheme())
    }

    @Test
    fun appBackdropPaletteHonorsNamedAccentsDynamicAndMonochrome() {
        val amberGradient = listOf(Color(0xFFF59E0B), Color(0xFFEA580C), Color(0xFFDC2626))
        val amberAccent = Color(0xFFFBBF24)

        // Monochrome stays completely transparent even with vivid artwork.
        val mono = resolveAppBackdropPalette(
            accentStyle = AccentStyle.MONOCHROME,
            accentColor = Color.White,
            gradient = listOf(Color.White),
            seedArgb = 0xFF1DB954.toInt(),
            isDark = true,
        )
        assertEquals(Color.Transparent, mono.primary)
        assertEquals(Color.Transparent, mono.secondary)
        assertEquals(Color.Transparent, mono.tertiary)

        // Named accent uses its gradient palette even when idle.
        val amberIdle = resolveAppBackdropPalette(
            accentStyle = AccentStyle.WARM_AMBER,
            accentColor = amberAccent,
            gradient = amberGradient,
            seedArgb = null,
            isDark = true,
        )
        assertEquals(amberGradient[0], amberIdle.primary)
        assertEquals(amberGradient[1], amberIdle.secondary)
        assertEquals(amberGradient[2], amberIdle.tertiary)

        // Named accent keeps secondary/tertiary true to chosen palette while gently blending cover on primary.
        val amberPlaying = resolveAppBackdropPalette(
            accentStyle = AccentStyle.WARM_AMBER,
            accentColor = amberAccent,
            gradient = amberGradient,
            seedArgb = 0xFF1DB954.toInt(),
            isDark = true,
        )
        assertNotEquals(amberGradient[0], amberPlaying.primary)
        assertEquals(amberGradient[1], amberPlaying.secondary)
        assertEquals(amberGradient[2], amberPlaying.tertiary)

        // Dynamic follows vivid cover art on primary and falls back to accent when idle.
        val dynamicPlaying = resolveAppBackdropPalette(
            accentStyle = AccentStyle.DYNAMIC,
            accentColor = Color(0xFFA78BFA),
            gradient = listOf(Color(0xFF1DB954), Color(0xFF10B981), Color(0xFF06B6D4)),
            seedArgb = 0xFF1DB954.toInt(),
            isDark = true,
        )
        assertTrue(dynamicPlaying.primary != Color.Transparent)
        assertEquals(Color(0xFF10B981), dynamicPlaying.secondary)
    }

    @Test
    fun appBackdropStyleFromStoredFallsBackToAmbientMesh() {
        assertEquals(AppBackdropStyle.AMBIENT_MESH, AppBackdropStyle.fromStored(null))
        assertEquals(AppBackdropStyle.AMBIENT_MESH, AppBackdropStyle.fromStored("UNKNOWN"))
        assertEquals(AppBackdropStyle.AMBIENT_MESH, AppBackdropStyle.fromStored("AMBIENT_MESH"))
        assertEquals(AppBackdropStyle.GRADIENT, AppBackdropStyle.fromStored("GRADIENT"))
        assertEquals(AppBackdropStyle.NONE, AppBackdropStyle.fromStored("NONE"))
    }

    @Test
    fun gradientStopsFadeSmoothlyToTransparentAndStayNeutralInMonochrome() {
        val crimsonPalette = resolveAppBackdropPalette(
            accentStyle = AccentStyle.CRIMSON,
            accentColor = Color(0xFFF43F5E),
            gradient = listOf(Color(0xFFF43F5E), Color(0xFFE11D48), Color(0xFF9F1239)),
            seedArgb = null,
            isDark = true,
        )
        val darkStops = resolveBackdropGradientStops(crimsonPalette, isDark = true)
        val lightStops = resolveBackdropGradientStops(crimsonPalette, isDark = false)
        assertEquals(4, darkStops.size)
        assertTrue(darkStops[0].second.alpha > darkStops[1].second.alpha)
        assertTrue(darkStops[1].second.alpha > darkStops[2].second.alpha)
        assertEquals(0f, darkStops[3].second.alpha, 0.0001f)
        assertTrue(darkStops[0].second.alpha > lightStops[0].second.alpha)

        val monoPalette = resolveAppBackdropPalette(
            accentStyle = AccentStyle.MONOCHROME,
            accentColor = Color.White,
            gradient = listOf(Color.White),
            seedArgb = 0xFF1DB954.toInt(),
            isDark = true,
        )
        val monoStops = resolveBackdropGradientStops(monoPalette, isDark = true)
        assertTrue(monoStops.all { it.second.alpha == 0f })
    }
}
