package com.music.bitchord.ui.components.chrome

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.ReChordBrandColors
import com.music.bitchord.data.settings.computeAccessibleAccentArgb
import com.music.bitchord.data.settings.computeHarmonizedSurfacePalette
import com.music.bitchord.ui.components.resolveSegmentedGlassPillBorder
import com.music.bitchord.ui.components.resolveSegmentedGlassPillColor
import com.music.bitchord.ui.components.resolveSegmentedGlassTrackColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassAccentTintTest {

    @Test
    fun monochromeKeepsNeutralGlassTintEdgeAndIndicator() {
        val baseDark = Color(0xFF121212)
        val baseIndicator = Color.White.copy(alpha = 0.14f)
        val amber = Color(0xFFFBBF24)

        assertEquals(
            baseDark.copy(alpha = 0.4f),
            resolveGlassSurfaceTint(baseDark, amber, AccentStyle.MONOCHROME, isDark = true),
        )
        assertEquals(
            GLASS_EDGE_COLOR,
            resolveGlassEdgeColor(amber, AccentStyle.MONOCHROME, isDark = true),
        )
        assertEquals(
            baseIndicator,
            resolveGlassIndicatorColor(baseIndicator, amber, AccentStyle.MONOCHROME, isDark = true),
        )
    }

    @Test
    fun namedAccentsTintGlassSurfaceEdgeAndIndicatorInDarkAndLight() {
        val baseDark = Color(0xFF121212)
        val baseLight = Color(0xFFFAFAFA)
        val baseIndicator = Color.White.copy(alpha = 0.14f)
        val amberDark = Color(0xFFFBBF24)
        val emeraldLight = Color(0xFF047857)

        val tintedDark = resolveGlassSurfaceTint(baseDark, amberDark, AccentStyle.WARM_AMBER, isDark = true)
        assertNotEquals(baseDark.copy(alpha = 0.4f), tintedDark)
        assertEquals(0.4f, tintedDark.alpha, 0.001f)
        assertTrue(tintedDark.red > tintedDark.blue)

        val tintedLight = resolveGlassSurfaceTint(baseLight, emeraldLight, AccentStyle.EMERALD, isDark = false)
        assertNotEquals(baseLight.copy(alpha = 0.4f), tintedLight)
        assertEquals(0.4f, tintedLight.alpha, 0.001f)
        assertTrue(tintedLight.green > tintedLight.red)

        val darkEdge = resolveGlassEdgeColor(amberDark, AccentStyle.WARM_AMBER, isDark = true)
        assertEquals(0.34f, darkEdge.alpha, 0.004f)
        assertEquals(amberDark.red, darkEdge.red, 0.004f)

        val darkInd = resolveGlassIndicatorColor(baseIndicator, amberDark, AccentStyle.WARM_AMBER, isDark = true)
        assertEquals(0.34f, darkInd.alpha, 0.004f)
        assertEquals(amberDark.red, darkInd.red, 0.004f)

        val lightEdge = resolveGlassEdgeColor(emeraldLight, AccentStyle.EMERALD, isDark = false)
        assertEquals(0.26f, lightEdge.alpha, 0.004f)

        val lightInd = resolveGlassIndicatorColor(baseIndicator, emeraldLight, AccentStyle.EMERALD, isDark = false)
        assertEquals(0.24f, lightInd.alpha, 0.004f)
    }

    @Test
    fun miniPlayerTintReflectsNamedAccentEvenWhenCoverIsNullOrNeutral() {
        val cobalt = Color(0xFF60A5FA)
        val namedTint = resolveMiniPlayerCoverTint(
            seedArgb = null,
            isDark = true,
            isAmoled = false,
            enabled = true,
            isGlass = true,
            accentStyle = AccentStyle.STUDIO_COBALT,
            accentColor = cobalt,
        )
        assertNotEquals(Color.Transparent, namedTint)
        assertEquals(cobalt.blue, namedTint.blue, 0.001f)

        val amoledTint = resolveMiniPlayerCoverTint(
            seedArgb = 0xFF1DB954.toInt(),
            isDark = true,
            isAmoled = true,
            enabled = true,
            isGlass = true,
            accentStyle = AccentStyle.STUDIO_COBALT,
            accentColor = cobalt,
        )
        assertEquals(Color.Transparent, amoledTint)
    }

    @Test
    fun solidNavBarSelectedAccentPreservesWcagAaContrastOverIndicatorPillAcrossAllPresets() {
        val darkSurface = Color(ReChordBrandColors.OBSIDIAN_SURFACE)
        val lightSurface = Color(ReChordBrandColors.LIGHT_SURFACE)
        for (style in AccentStyle.entries) {
            if (style == AccentStyle.MONOCHROME) continue
            val darkAccent = Color(computeAccessibleAccentArgb(style, darkTheme = true, artworkSeedArgb = 0xFF1DB954.toInt()))
            val darkPillBg = resolveSolidNavIndicatorColor(darkAccent, isDark = true).compositeOver(darkSurface)
            assertTrue(
                "Dark contrast failed for $style: ${contrastRatio(darkAccent, darkPillBg)}",
                contrastRatio(darkAccent, darkPillBg) >= 4.5,
            )
            val lightAccent = Color(computeAccessibleAccentArgb(style, darkTheme = false, artworkSeedArgb = 0xFF1DB954.toInt()))
            val lightPillBg = resolveSolidNavIndicatorColor(lightAccent, isDark = false).compositeOver(lightSurface)
            assertTrue(
                "Light contrast failed for $style: ${contrastRatio(lightAccent, lightPillBg)}",
                contrastRatio(lightAccent, lightPillBg) >= 4.5,
            )
        }
    }

    @Test
    fun segmentedControlTintedGlassPillPreservesWcagAaTextContrastAndMonochromeNeutralGlass() {
        val monoDarkPill = resolveSegmentedGlassPillColor(Color(0xFFFBBF24), AccentStyle.MONOCHROME, light = false)
        val monoDarkBorder = resolveSegmentedGlassPillBorder(Color(0xFFFBBF24), AccentStyle.MONOCHROME, light = false)
        assertNotNull(monoDarkPill)
        assertNotNull(monoDarkBorder)
        assertEquals(monoDarkPill!!.red, monoDarkPill.green, 0.001f)
        assertEquals(monoDarkPill.green, monoDarkPill.blue, 0.001f)
        assertEquals(monoDarkBorder!!.red, monoDarkBorder.green, 0.001f)
        assertEquals(monoDarkBorder.green, monoDarkBorder.blue, 0.001f)
        val monoDarkTrack = resolveSegmentedGlassTrackColor(AccentStyle.MONOCHROME, light = false)
            .compositeOver(Color(0xFF1C1C1E))
        assertTrue(
            "Dark Monochrome segmented glass pill white text contrast failed",
            contrastRatio(Color.White, monoDarkPill.compositeOver(monoDarkTrack)) >= 4.5,
        )

        val monoLightPill = resolveSegmentedGlassPillColor(Color(0xFFFBBF24), AccentStyle.MONOCHROME, light = true)
        val monoLightBorder = resolveSegmentedGlassPillBorder(Color(0xFFFBBF24), AccentStyle.MONOCHROME, light = true)
        assertNotNull(monoLightPill)
        assertNotNull(monoLightBorder)
        val monoLightTrack = resolveSegmentedGlassTrackColor(AccentStyle.MONOCHROME, light = true)
            .compositeOver(Color(0xFFEFEFF4))
        assertTrue(
            "Light Monochrome segmented glass pill black text contrast failed",
            contrastRatio(Color.Black, monoLightPill!!.compositeOver(monoLightTrack)) >= 4.5,
        )

        val dynamicSeeds = listOf<Int?>(
            null,
            0xFFFFFFFF.toInt(),
            0xFFFFFF00.toInt(),
            0xFF000000.toInt(),
            0xFFFFFDF8.toInt(),
            0xFF1DB954.toInt(),
            0xFF0000AA.toInt(),
        )
        for (style in AccentStyle.entries) {
            if (style == AccentStyle.MONOCHROME) continue
            val seeds = if (style == AccentStyle.DYNAMIC) dynamicSeeds else listOf<Int?>(null)
            for (seed in seeds) {
                val darkAccentArgb = computeAccessibleAccentArgb(style, darkTheme = true, artworkSeedArgb = seed)
                val darkAccent = Color(darkAccentArgb)
                val darkSurfaces = computeHarmonizedSurfacePalette(darkAccentArgb, darkTheme = true)
                val darkTrack = resolveSegmentedGlassTrackColor(style, light = false)
                    .compositeOver(Color(darkSurfaces.containerHigh))
                val darkPill = resolveSegmentedGlassPillColor(darkAccent, style, light = false)
                assertNotNull(darkPill)
                assertNotNull(resolveSegmentedGlassPillBorder(darkAccent, style, light = false))
                val darkPillBg = darkPill!!.compositeOver(darkTrack)
                assertTrue(
                    "Dark segmented glass pill white text contrast failed for $style seed=${seed?.toUInt()?.toString(16)}: ${contrastRatio(Color.White, darkPillBg)}",
                    contrastRatio(Color.White, darkPillBg) >= 4.5,
                )

                val lightAccentArgb = computeAccessibleAccentArgb(style, darkTheme = false, artworkSeedArgb = seed)
                val lightAccent = Color(lightAccentArgb)
                val lightSurfaces = computeHarmonizedSurfacePalette(lightAccentArgb, darkTheme = false)
                val lightTrack = resolveSegmentedGlassTrackColor(style, light = true)
                    .compositeOver(Color(lightSurfaces.containerHigh))
                val lightPill = resolveSegmentedGlassPillColor(lightAccent, style, light = true)
                assertNotNull(lightPill)
                assertNotNull(resolveSegmentedGlassPillBorder(lightAccent, style, light = true))
                val lightPillBg = lightPill!!.compositeOver(lightTrack)
                assertTrue(
                    "Light segmented glass pill black text contrast failed for $style seed=${seed?.toUInt()?.toString(16)}: ${contrastRatio(Color.Black, lightPillBg)}",
                    contrastRatio(Color.Black, lightPillBg) >= 4.5,
                )
            }
        }
    }

    private fun contrastRatio(a: Color, b: Color): Double {
        val l1 = maxOf(a.luminance().toDouble(), b.luminance().toDouble())
        val l2 = minOf(a.luminance().toDouble(), b.luminance().toDouble())
        return (l1 + 0.05) / (l2 + 0.05)
    }
}
