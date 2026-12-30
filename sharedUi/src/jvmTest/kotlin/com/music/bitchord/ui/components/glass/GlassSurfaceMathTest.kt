package com.music.bitchord.ui.components.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.ReChordBrandColors
import com.music.bitchord.data.settings.computeAccessibleAccentArgb
import com.music.bitchord.data.settings.computeHarmonizedSurfacePalette
import com.music.bitchord.data.settings.computeOnAccentArgb
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlassSurfaceMathTest {

    private val darkSurface = Color(0xFF0D0D0F)
    private val darkVariant = Color(0xFF1C1C1E)
    private val darkOutline = Color(0xFF2C2C2E)
    private val lightSurface = Color(0xFFF7F7FA)
    private val lightVariant = Color(0xFFEFEFF4)
    private val lightOutline = Color(0xFFD1D1D6)

    @Test
    fun monochromeGetsNeutralFrostedGlassWithZeroChromaAcrossAllRoles() {
        for (isDark in listOf(true, false)) {
            val surface = if (isDark) darkSurface else lightSurface
            val variant = if (isDark) darkVariant else lightVariant
            val outline = if (isDark) darkOutline else lightOutline
            val primary = if (isDark) Color.White else Color.Black

            for (role in GlassSurfaceRole.entries) {
                for (selected in listOf(false, true)) {
                    if (selected && role != GlassSurfaceRole.CHIP) continue
                    val spec = resolveGlassSurfaceSpec(
                        role = role,
                        surface = surface,
                        surfaceVariant = variant,
                        outline = outline,
                        primary = primary,
                        accentStyle = AccentStyle.MONOCHROME,
                        isDark = isDark,
                        isAmoled = false,
                        ambientChrome = true,
                        glassBlurAllowed = true,
                        windowBlurActive = true,
                        selected = selected,
                    )
                    assertTrue(spec.isGlassActive, "Expected glass active for Monochrome $role isDark=$isDark")
                    assertTrue(spec.fillColor.alpha in 0.05f..0.99f, "Expected translucent fill for $role: ${spec.fillColor.alpha}")
                    assertTrue(spec.topSheenColor.alpha > 0f, "Expected top sheen for $role")
                    assertTrue(spec.borderWidthDp > 0f && spec.borderWidthDp.isFinite(), "Expected finite border width for $role")
                    assertNeutralColor(spec.borderColor, "Monochrome $role isDark=$isDark selected=$selected border")
                    assertNeutralColor(spec.topSheenColor, "Monochrome $role isDark=$isDark sheen")
                }
            }
        }
    }

    @Test
    fun modalRolesStepUpFillAlphaWhenWindowBlurIsUnavailable() {
        val modalRoles = listOf(GlassSurfaceRole.SHEET, GlassSurfaceRole.DIALOG, GlassSurfaceRole.MENU)
        for (isDark in listOf(true, false)) {
            for (role in modalRoles) {
                val withBlur = resolveGlassSurfaceSpec(
                    role = role,
                    surface = if (isDark) darkSurface else lightSurface,
                    surfaceVariant = if (isDark) darkVariant else lightVariant,
                    outline = if (isDark) darkOutline else lightOutline,
                    primary = Color(ReChordBrandColors.ACCENT_DARK),
                    accentStyle = AccentStyle.RECHORD,
                    isDark = isDark,
                    isAmoled = false,
                    ambientChrome = true,
                    glassBlurAllowed = true,
                    windowBlurActive = true,
                )
                val withoutBlur = resolveGlassSurfaceSpec(
                    role = role,
                    surface = if (isDark) darkSurface else lightSurface,
                    surfaceVariant = if (isDark) darkVariant else lightVariant,
                    outline = if (isDark) darkOutline else lightOutline,
                    primary = Color(ReChordBrandColors.ACCENT_DARK),
                    accentStyle = AccentStyle.RECHORD,
                    isDark = isDark,
                    isAmoled = false,
                    ambientChrome = true,
                    glassBlurAllowed = true,
                    windowBlurActive = false,
                )
                assertTrue(
                    withoutBlur.fillColor.alpha > withBlur.fillColor.alpha,
                    "Expected higher opacity fallback without window blur for $role isDark=$isDark",
                )
            }
        }
    }

    @Test
    fun amoledStaysPureBlackWithZeroTopSheen() {
        for (role in GlassSurfaceRole.entries) {
            val spec = resolveGlassSurfaceSpec(
                role = role,
                surface = Color.Black,
                surfaceVariant = Color(0xFF141416),
                outline = darkOutline,
                primary = Color(ReChordBrandColors.ACCENT_DARK),
                accentStyle = AccentStyle.RECHORD,
                isDark = true,
                isAmoled = true,
                ambientChrome = true,
                glassBlurAllowed = true,
                windowBlurActive = false,
                selected = false,
            )
            assertFalse(spec.isGlassActive, "AMOLED should disable glass sheen for $role")
            assertEquals(Color.Transparent, spec.topSheenColor, "AMOLED must have zero top sheen for $role")
            assertEquals(0f, spec.fillColor.red, 0.001f)
            assertEquals(0f, spec.fillColor.green, 0.001f)
            assertEquals(0f, spec.fillColor.blue, 0.001f)
            assertEquals(1f, spec.fillColor.alpha, 0.001f)
        }
    }

    @Test
    fun reduceDynamicBlurAndLowGraphicsForceSolidFallback() {
        for ((ambientChrome, blurAllowed) in listOf(false to true, true to false, false to false)) {
            for (role in GlassSurfaceRole.entries) {
                val spec = resolveGlassSurfaceSpec(
                    role = role,
                    surface = darkSurface,
                    surfaceVariant = darkVariant,
                    outline = darkOutline,
                    primary = Color(ReChordBrandColors.ACCENT_DARK),
                    accentStyle = AccentStyle.RECHORD,
                    isDark = true,
                    isAmoled = false,
                    ambientChrome = ambientChrome,
                    glassBlurAllowed = blurAllowed,
                    windowBlurActive = true,
                )
                assertFalse(spec.isGlassActive, "Expected solid fallback for $role ambient=$ambientChrome blur=$blurAllowed")
                assertEquals(1f, spec.fillColor.alpha, 0.001f, "Solid fallback fill must be opaque for $role")
                assertEquals(Color.Transparent, spec.topSheenColor, "Solid fallback must have no sheen for $role")
            }
        }
    }

    @Test
    fun glassChipPreservesWcagAaContrastAcrossThemesAndFallbacks() {
        for (style in AccentStyle.entries) {
            for (isDark in listOf(true, false)) {
                val accentArgb = computeAccessibleAccentArgb(style, darkTheme = isDark, artworkSeedArgb = 0xFF1DB954.toInt())
                val primary = Color(accentArgb)
                val onPrimary = Color(computeOnAccentArgb(accentArgb))
                val onSurface = if (isDark) Color.White else Color(0xFF111113)
                val baseSurface = if (style == AccentStyle.MONOCHROME) {
                    if (isDark) darkSurface else lightSurface
                } else {
                    Color(computeHarmonizedSurfacePalette(accentArgb, darkTheme = isDark).surface)
                }
                val baseVariant = if (style == AccentStyle.MONOCHROME) {
                    if (isDark) darkVariant else lightVariant
                } else {
                    Color(computeHarmonizedSurfacePalette(accentArgb, darkTheme = isDark).containerHigh)
                }

                for (blurAllowed in listOf(true, false)) {
                    for (selected in listOf(false, true)) {
                        val spec = resolveGlassSurfaceSpec(
                            role = GlassSurfaceRole.CHIP,
                            surface = baseSurface,
                            surfaceVariant = baseVariant,
                            outline = if (isDark) darkOutline else lightOutline,
                            primary = primary,
                            accentStyle = style,
                            isDark = isDark,
                            isAmoled = false,
                            ambientChrome = blurAllowed,
                            glassBlurAllowed = blurAllowed,
                            selected = selected,
                        )
                        val fg = resolveGlassChipContentColor(spec, selected, isAmoled = false, onSurface = onSurface, onPrimary = onPrimary)
                        val bg = spec.fillColor.compositeOver(baseSurface)
                        val ratio = contrastRatio(fg, bg)
                        assertTrue(
                            ratio >= 4.5,
                            "Chip contrast $ratio < 4.5 for $style isDark=$isDark blur=$blurAllowed selected=$selected",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun segmentedControlResolvesNeutralGlassForMonochromeAndDisablesWhenSolid() {
        val darkPill = resolveGlassSegmentedPill(Color.White, AccentStyle.MONOCHROME, light = false, glassActive = true)
        val darkBorder = resolveGlassSegmentedBorder(Color.White, AccentStyle.MONOCHROME, light = false, glassActive = true)
        assertNotNull(darkPill)
        assertNotNull(darkBorder)
        assertNeutralColor(darkPill, "Monochrome dark segmented pill")
        assertNeutralColor(darkBorder, "Monochrome dark segmented border")

        val darkTrack = resolveGlassSegmentedTrack(AccentStyle.MONOCHROME, light = false, glassActive = true)
            .compositeOver(darkVariant)
        val darkBg = darkPill.compositeOver(darkTrack)
        assertTrue(contrastRatio(Color.White, darkBg) >= 4.5, "Dark Monochrome segmented contrast failed")

        val lightPill = resolveGlassSegmentedPill(Color.Black, AccentStyle.MONOCHROME, light = true, glassActive = true)
        val lightBorder = resolveGlassSegmentedBorder(Color.Black, AccentStyle.MONOCHROME, light = true, glassActive = true)
        assertNotNull(lightPill)
        assertNotNull(lightBorder)
        assertNeutralColor(lightPill, "Monochrome light segmented pill")
        assertNeutralColor(lightBorder, "Monochrome light segmented border")

        val lightTrack = resolveGlassSegmentedTrack(AccentStyle.MONOCHROME, light = true, glassActive = true)
            .compositeOver(lightVariant)
        val lightBg = lightPill.compositeOver(lightTrack)
        assertTrue(contrastRatio(Color.Black, lightBg) >= 4.5, "Light Monochrome segmented contrast failed")

        assertNull(resolveGlassSegmentedPill(Color.White, AccentStyle.MONOCHROME, light = false, glassActive = false))
        assertNull(resolveGlassSegmentedBorder(Color.White, AccentStyle.MONOCHROME, light = false, glassActive = false))

        // Colored themes preserve an opaque accent-tinted pill even when glass is off (AMOLED / Reduce Blur).
        val solidAmberPill = resolveGlassSegmentedPill(Color(0xFFFBBF24), AccentStyle.WARM_AMBER, light = false, glassActive = false)
        assertNotNull(solidAmberPill)
        assertEquals(1f, solidAmberPill.alpha, 0.001f)
        assertNotNull(resolveGlassSegmentedBorder(Color(0xFFFBBF24), AccentStyle.WARM_AMBER, light = false, glassActive = false))
        assertTrue(contrastRatio(Color.White, solidAmberPill) >= 4.5, "Solid fallback colored pill contrast failed")

        // Transparent containerOverride must stay transparent instead of becoming opaque black.
        val transparentOverride = resolveGlassSurfaceSpec(
            role = GlassSurfaceRole.INPUT,
            surface = darkSurface,
            surfaceVariant = darkVariant,
            outline = darkOutline,
            primary = Color(ReChordBrandColors.ACCENT_DARK),
            accentStyle = AccentStyle.RECHORD,
            isDark = true,
            isAmoled = false,
            ambientChrome = true,
            glassBlurAllowed = true,
            containerOverride = Color.Transparent,
        )
        assertEquals(0f, transparentOverride.fillColor.alpha, 0.001f)
    }

    @Test
    fun dialogDimAmountMatchesThemeLadder() {
        assertEquals(0.36f, resolveGlassDialogDimAmount(isDark = true, isAmoled = false), 0.001f)
        assertEquals(0.24f, resolveGlassDialogDimAmount(isDark = false, isAmoled = false), 0.001f)
        assertEquals(0.45f, resolveGlassDialogDimAmount(isDark = true, isAmoled = true), 0.001f)
        assertEquals(0.45f, resolveGlassDialogDimAmount(isDark = false, isAmoled = true), 0.001f)
    }

    @Test
    fun artworkOverlayPreservesSubtleGlassSheenAndFallsBackCleanly() {
        for (isDark in listOf(true, false)) {
            val activeCard = resolveGlassSurfaceSpec(
                role = GlassSurfaceRole.CARD,
                surface = if (isDark) darkSurface else lightSurface,
                surfaceVariant = if (isDark) darkVariant else lightVariant,
                outline = if (isDark) darkOutline else lightOutline,
                primary = Color(ReChordBrandColors.ACCENT_DARK),
                accentStyle = AccentStyle.RECHORD,
                isDark = isDark,
                isAmoled = false,
                ambientChrome = true,
                glassBlurAllowed = true,
            )
            val overlay = resolveGlassArtworkOverlaySpec(activeCard)
            assertTrue(overlay.isGlassActive)
            assertEquals(Color.Transparent, overlay.fillColor)
            assertEquals(0.08f, overlay.topSheenColor.alpha, 0.005f)
            assertEquals(0.18f, overlay.borderColor.alpha, 0.005f)
            assertNeutralColor(overlay.topSheenColor, "Artwork overlay sheen isDark=$isDark")
            assertNeutralColor(overlay.borderColor, "Artwork overlay rim isDark=$isDark")
        }

        val amoledCard = resolveGlassSurfaceSpec(
            role = GlassSurfaceRole.CARD,
            surface = Color.Black,
            surfaceVariant = Color.Black,
            outline = darkOutline,
            primary = Color(ReChordBrandColors.ACCENT_DARK),
            accentStyle = AccentStyle.RECHORD,
            isDark = true,
            isAmoled = true,
            ambientChrome = true,
            glassBlurAllowed = true,
        )
        val amoledOverlay = resolveGlassArtworkOverlaySpec(amoledCard)
        assertFalse(amoledOverlay.isGlassActive)
        assertEquals(Color.Transparent, amoledOverlay.topSheenColor)
        assertEquals(amoledCard.borderColor, amoledOverlay.borderColor)

        val solidCard = resolveGlassSurfaceSpec(
            role = GlassSurfaceRole.CARD,
            surface = darkSurface,
            surfaceVariant = darkVariant,
            outline = darkOutline,
            primary = Color(ReChordBrandColors.ACCENT_DARK),
            accentStyle = AccentStyle.RECHORD,
            isDark = true,
            isAmoled = false,
            ambientChrome = false,
            glassBlurAllowed = false,
        )
        val solidOverlay = resolveGlassArtworkOverlaySpec(solidCard)
        assertFalse(solidOverlay.isGlassActive)
        assertEquals(Color.Transparent, solidOverlay.topSheenColor)
        assertEquals(solidCard.borderColor, solidOverlay.borderColor)
    }

    private fun assertNeutralColor(color: Color, label: String) {
        assertTrue(
            abs(color.red - color.green) < 0.002f && abs(color.green - color.blue) < 0.002f,
            "Expected neutral zero-chroma color for $label, got $color",
        )
    }

    private fun contrastRatio(a: Color, b: Color): Double {
        val l1 = maxOf(a.luminance().toDouble(), b.luminance().toDouble())
        val l2 = minOf(a.luminance().toDouble(), b.luminance().toDouble())
        return (l1 + 0.05) / (l2 + 0.05)
    }
}
