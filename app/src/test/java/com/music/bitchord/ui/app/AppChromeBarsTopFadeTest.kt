package com.music.bitchord.ui.app

import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.components.chrome.shouldShowRailLabels
import com.music.bitchord.ui.components.glass.ReChordChromeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppChromeBarsTopFadeTest {

    @Test
    fun hidesTopChromeFadeWhileReorderingPlaylist() {
        assertFalse(shouldShowTopChromeFade(reorderActive = true))
    }

    @Test
    fun showsTopChromeFadeWhenNotReordering() {
        assertTrue(shouldShowTopChromeFade(reorderActive = false))
    }

    @Test
    fun listBottomPaddingDropsToGestureFloorInLeftRailMode() {
        assertEquals(210.dp, computeListBottomPadding(ReChordChromeMode.BOTTOM_STACKED, hasSong = true, navBarBottom = 15.dp))
        assertEquals(140.dp, computeListBottomPadding(ReChordChromeMode.BOTTOM_STACKED, hasSong = false, navBarBottom = 15.dp))
        assertEquals(127.dp, computeListBottomPadding(ReChordChromeMode.BOTTOM_SIDE_BY_SIDE, hasSong = true, navBarBottom = 15.dp))
        assertEquals(31.dp, computeListBottomPadding(ReChordChromeMode.LEFT_RAIL_TOP_MINIPLAYER, hasSong = true, navBarBottom = 15.dp))
        assertEquals(31.dp, computeListBottomPadding(ReChordChromeMode.LEFT_RAIL_TOP_MINIPLAYER, hasSong = false, navBarBottom = 15.dp))
    }

    @Test
    fun railBarsPxSignalsFullHeightInLandscapeAndFoldModes() {
        assertEquals(-1, railBarsPx(853.dp, 411.dp, measured = 180))
        assertEquals(-1, railBarsPx(690.dp, 820.dp, measured = 180))
        assertEquals(180, railBarsPx(390.dp, 844.dp, measured = 180))
    }

    @Test
    fun landscapeNavRailDropsLabelsOnlyWhenHeightOrFontScaleIsTooTight() {
        // Normal 360dp landscape phone (~253dp available below top bar) at 1.0x font scale fits 4 labeled tabs
        assertTrue(shouldShowRailLabels(availableHeightDp = 253f, tabCount = 4, fontScale = 1.0f))
        // 411dp landscape phone (~304dp available) fits comfortably even at 1.3x font scale
        assertTrue(shouldShowRailLabels(availableHeightDp = 304f, tabCount = 4, fontScale = 1.3f))
        // 360dp DAP with large 1.5x accessibility font scale drops labels to prevent bottom tab clipping
        assertFalse(shouldShowRailLabels(availableHeightDp = 220f, tabCount = 4, fontScale = 1.5f))
        // LOCAL_ONLY (3 tabs) still fits at 1.5x font scale
        assertTrue(shouldShowRailLabels(availableHeightDp = 220f, tabCount = 3, fontScale = 1.5f))
        assertFalse(shouldShowRailLabels(availableHeightDp = 0f, tabCount = 4, fontScale = 1.0f))
    }
}
