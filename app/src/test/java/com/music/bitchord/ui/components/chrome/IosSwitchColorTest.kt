package com.music.bitchord.ui.components.chrome

import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.ReChordBrandColors
import com.music.bitchord.ui.screens.detail.shouldShowReleaseAmbientBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IosSwitchColorTest {

    @Test
    fun switchThumbAlwaysStaysWhite() {
        assertEquals(Color.White, IosSwitchThumbColor)
    }

    @Test
    fun switchTrackUsesAccentWhenCheckedInColoredThemesAndIosGreenInMonochrome() {
        val darkAccent = Color(ReChordBrandColors.ACCENT_DARK)
        val amberAccent = Color(0xFFFBBF24)

        assertEquals(
            darkAccent,
            resolveIosSwitchTrackColor(
                checked = true,
                dark = true,
                accentStyle = AccentStyle.RECHORD,
                accent = darkAccent,
            ),
        )
        assertEquals(
            amberAccent,
            resolveIosSwitchTrackColor(
                checked = true,
                dark = true,
                accentStyle = AccentStyle.WARM_AMBER,
                accent = amberAccent,
            ),
        )
        assertEquals(
            Color(0xFF30D158),
            resolveIosSwitchTrackColor(
                checked = true,
                dark = true,
                accentStyle = AccentStyle.MONOCHROME,
                accent = Color.White,
            ),
        )
        assertEquals(
            Color(0xFF34C759),
            resolveIosSwitchTrackColor(
                checked = true,
                dark = false,
                accentStyle = AccentStyle.MONOCHROME,
                accent = Color.Black,
            ),
        )
        val uncheckedDark = resolveIosSwitchTrackColor(
            checked = false,
            dark = true,
            accentStyle = AccentStyle.RECHORD,
            accent = darkAccent,
        )
        assertEquals(0.36f, uncheckedDark.alpha, 0.005f)
    }

    @Test
    fun releaseAmbientBackdropShowsOnlyWhenNoMeshAndRootSurfaceIsTransparent() {
        // Local Music categories, Downloads, SMB/WebDAV, and coverless playlists:
        assertTrue(shouldShowReleaseAmbientBackdrop(useMesh = false, rootSurfaceColor = Color.Transparent))
        // Albums/artists with DetailMeshBackdrop:
        assertFalse(shouldShowReleaseAmbientBackdrop(useMesh = true, rootSurfaceColor = Color.Transparent))
        assertFalse(shouldShowReleaseAmbientBackdrop(useMesh = true, rootSurfaceColor = Color(0xFF141416)))
        // Artist photo wash or opaque theme override:
        assertFalse(shouldShowReleaseAmbientBackdrop(useMesh = false, rootSurfaceColor = Color(0xFF1C1C1E)))
    }
}
