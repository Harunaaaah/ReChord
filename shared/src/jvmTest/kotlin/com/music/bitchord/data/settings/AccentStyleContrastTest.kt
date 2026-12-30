package com.music.bitchord.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentStyleContrastTest {

    private val darkSurfaces = listOf(
        ReChordBrandColors.OBSIDIAN_BG,
        ReChordBrandColors.OBSIDIAN_SURFACE,
        ReChordBrandColors.OBSIDIAN_CONTAINER,
        ReChordBrandColors.OBSIDIAN_CONTAINER_HIGH,
        ReChordBrandColors.OBSIDIAN_CONTAINER_HIGHEST,
        0xFF000000.toInt(), // AMOLED pure black
    )

    private val lightSurfaces = listOf(
        ReChordBrandColors.LIGHT_BG,
        ReChordBrandColors.LIGHT_SURFACE,
        ReChordBrandColors.LIGHT_CONTAINER_LOW,
        ReChordBrandColors.LIGHT_CONTAINER,
        ReChordBrandColors.LIGHT_CONTAINER_HIGH,
        ReChordBrandColors.LIGHT_CONTAINER_HIGHEST,
        0xFFFFFFFF.toInt(),
    )

    private val extremeArtworkSeeds = listOf(
        0xFF000000.toInt(), // pure black cover
        0xFFFFFFFF.toInt(), // pure white cover
        0xFFFFFDF8.toInt(), // near-white cover (high HSL S, near-zero chroma)
        0xFF0A0505.toInt(), // near-black cover (high HSL S, near-zero chroma)
        0xFFFFFF00.toInt(), // neon yellow
        0xFF0000AA.toInt(), // deep navy
        0xFF880000.toInt(), // dark crimson
        0xFF22CC88.toInt(), // bright mint
        0xFF777777.toInt(), // neutral grey
    )

    @Test
    fun brandTextSurfacesExceedWcagAaaContrast() {
        assertTrue(
            "Obsidian dark ink contrast",
            contrastRatioArgb(ReChordBrandColors.OBSIDIAN_ON_SURFACE, ReChordBrandColors.OBSIDIAN_BG) >= 15.0,
        )
        assertTrue(
            "Obsidian dark secondary ink contrast",
            contrastRatioArgb(ReChordBrandColors.OBSIDIAN_ON_SURFACE_VARIANT, ReChordBrandColors.OBSIDIAN_SURFACE) >= 7.0,
        )
        assertTrue(
            "Alabaster light ink contrast",
            contrastRatioArgb(ReChordBrandColors.LIGHT_ON_SURFACE, ReChordBrandColors.LIGHT_BG) >= 15.0,
        )
        assertTrue(
            "Alabaster light secondary ink contrast",
            contrastRatioArgb(ReChordBrandColors.LIGHT_ON_SURFACE_VARIANT, ReChordBrandColors.LIGHT_BG) >= 5.5,
        )
    }

    @Test
    fun everyPresetMeetsWcagAaContrastOnDarkAmoledAndLight() {
        for (style in AccentStyle.entries) {
            val darkAccent = computeAccessibleAccentArgb(style, darkTheme = true)
            for (surface in darkSurfaces) {
                val ratio = contrastRatioArgb(darkAccent, surface)
                assertTrue("$style dark accent contrast $ratio < 4.5 on ${surface.toUInt().toString(16)}", ratio >= 4.5)
            }
            val lightAccent = computeAccessibleAccentArgb(style, darkTheme = false)
            for (surface in lightSurfaces) {
                val ratio = contrastRatioArgb(lightAccent, surface)
                assertTrue("$style light accent contrast $ratio < 4.5 on ${surface.toUInt().toString(16)}", ratio >= 4.5)
            }
        }
    }

    @Test
    fun dynamicAccentClampsExtremeArtworkSeedsToWcagAa() {
        for (seed in extremeArtworkSeeds) {
            val darkAccent = computeAccessibleAccentArgb(AccentStyle.DYNAMIC, darkTheme = true, artworkSeedArgb = seed)
            for (surface in darkSurfaces) {
                val ratio = contrastRatioArgb(darkAccent, surface)
                assertTrue("Dynamic dark seed ${seed.toUInt().toString(16)} ratio $ratio < 4.5", ratio >= 4.5)
            }
            val lightAccent = computeAccessibleAccentArgb(AccentStyle.DYNAMIC, darkTheme = false, artworkSeedArgb = seed)
            for (surface in lightSurfaces) {
                val ratio = contrastRatioArgb(lightAccent, surface)
                assertTrue("Dynamic light seed ${seed.toUInt().toString(16)} ratio $ratio < 4.5", ratio >= 4.5)
            }
        }
    }

    @Test
    fun onAccentForegroundAlwaysMeetsWcagAa() {
        for (style in AccentStyle.entries) {
            for (dark in listOf(true, false)) {
                val accent = computeAccessibleAccentArgb(style, darkTheme = dark)
                val fg = computeOnAccentArgb(accent)
                val ratio = contrastRatioArgb(fg, accent)
                assertTrue("$style dark=$dark onAccent ratio $ratio < 4.5", ratio >= 4.5)
            }
        }
    }

    @Test
    fun dynamicWithoutArtworkFallsBackToReChordDefault() {
        val fallbackDark = computeAccessibleAccentArgb(
            AccentStyle.DYNAMIC,
            darkTheme = true,
            artworkSeedArgb = null,
        )
        assertEquals(ReChordBrandColors.ACCENT_DARK, fallbackDark)
        assertEquals(
            computeAccentGradientArgbs(AccentStyle.RECHORD, darkTheme = true),
            computeAccentGradientArgbs(AccentStyle.DYNAMIC, darkTheme = true, artworkSeedArgb = null),
        )
        assertEquals(AccentStyle.RECHORD, AccentStyle.fromStored(null))
        assertEquals(AccentStyle.RECHORD, AccentStyle.fromStored("UNKNOWN_LEGACY"))
    }

    @Test
    fun offWhiteAndNearBlackSeedsStayNeutral() {
        for (nearNeutral in listOf(0xFFFFFDF8.toInt(), 0xFF0A0505.toInt(), 0xFF777777.toInt())) {
            for (dark in listOf(true, false)) {
                val accent = computeAccessibleAccentArgb(AccentStyle.DYNAMIC, darkTheme = dark, artworkSeedArgb = nearNeutral)
                val hsl = rgbToHsl(accent)
                assertTrue(
                    "Near-neutral ${nearNeutral.toUInt().toString(16)} dark=$dark should stay achromatic, got s=${hsl[1]}",
                    hsl[1] < 0.01f,
                )
                val gradient = computeAccentGradientArgbs(AccentStyle.DYNAMIC, darkTheme = dark, artworkSeedArgb = nearNeutral)
                assertEquals(2, gradient.size)
                assertEquals(gradient[0], gradient[1])
            }
        }
    }
}
