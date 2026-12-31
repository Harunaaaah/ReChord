package com.music.bitchord.ui.player.controls

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerDockFlightTest {

    @Test
    fun topDockedMiniPlayerFliesMonotonicallyUpwardWithoutDownwardDip() {
        val topMini = Rect(left = 320f, top = 28f, right = 350f, bottom = 58f)
        val expanded = Rect(left = 80f, top = 96f, right = 320f, bottom = 336f)
        val sheetTravel = 411f

        val atOpen = resolveArtworkFlightRect(topMini, expanded, offset = 0f, openFraction = 1f)
        assertEquals(expanded, atOpen)

        val atClosed = resolveArtworkFlightRect(topMini, expanded, offset = sheetTravel, openFraction = 0f)
        assertEquals(topMini, atClosed)

        // Step down from 1.0 -> 0.0 as the sheet slides downward (offset increases 0 -> sheetTravel).
        var previousCenterY = expanded.center.y
        for (step in 9 downTo 1) {
            val fraction = step / 10f
            val offset = (1f - fraction) * sheetTravel
            val rect = resolveArtworkFlightRect(topMini, expanded, offset = offset, openFraction = fraction)
            assertTrue(
                rect.center.y <= previousCenterY + 0.01f,
                "Top-docked cover must fly monotonically upward at f=$fraction: ${rect.center.y} > $previousCenterY",
            )
            assertTrue(
                rect.bottom <= expanded.bottom + 0.01f,
                "Top-docked cover must never dip below expanded cover at f=$fraction: ${rect.bottom} > ${expanded.bottom}",
            )
            previousCenterY = rect.center.y
        }
    }

    @Test
    fun bottomDockedMiniPlayerKeepsExistingSheetRidingCurve() {
        val bottomMini = Rect(left = 32f, top = 740f, right = 72f, bottom = 780f)
        val expanded = Rect(left = 40f, top = 120f, right = 360f, bottom = 440f)
        val sheetTravel = 844f

        val atOpen = resolveArtworkFlightRect(bottomMini, expanded, offset = 0f, openFraction = 1f)
        assertEquals(expanded, atOpen)

        val atClosed = resolveArtworkFlightRect(bottomMini, expanded, offset = sheetTravel, openFraction = 0f)
        assertEquals(bottomMini, atClosed)

        val midFraction = 0.5f
        val midOffset = sheetTravel * 0.5f
        val mid = resolveArtworkFlightRect(bottomMini, expanded, offset = midOffset, openFraction = midFraction)
        // t = 1 - 0.5^3 = 0.875; liveTarget.top = 120 + 422 = 542; lerp(740, 542, 0.875) = 566.75
        assertEquals(566.75f, mid.top, 0.5f)
    }
}
