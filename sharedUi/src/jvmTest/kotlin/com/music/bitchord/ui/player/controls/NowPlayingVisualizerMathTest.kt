package com.music.bitchord.ui.player.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingVisualizerMathTest {

    @Test
    fun `visibility policy enforces toggle, motion, panel state, and compact height floor`() {
        assertTrue(
            isNowPlayingVisualizerAllowed(
                audioVisualizerEnabled = true,
                reduceAnimation = false,
                lyricsOpen = false,
                queueOpen = false,
                containerHeightDp = 720f,
            ),
        )
        assertFalse(isNowPlayingVisualizerAllowed(false, false, false, false, 720f))
        assertFalse(isNowPlayingVisualizerAllowed(true, true, false, false, 720f))
        assertFalse(isNowPlayingVisualizerAllowed(true, false, true, false, 720f))
        assertFalse(isNowPlayingVisualizerAllowed(true, false, false, true, 720f))
        assertFalse(isNowPlayingVisualizerAllowed(true, false, false, false, 459f))
        assertTrue(isNowPlayingVisualizerAllowed(true, false, false, false, 460f))
        assertFalse(isNowPlayingVisualizerAllowed(true, false, false, false, Float.NaN))
    }

    @Test
    fun `mirrored mapping is strictly symmetric and center-weighted`() {
        val raw = FloatArray(NOW_PLAYING_VISUALIZER_BANDS) { 0.8f }
        val out = FloatArray(NOW_PLAYING_VISUALIZER_BANDS)
        mapSpectrumToMirroredBars(raw, out)

        for (i in 0 until NOW_PLAYING_VISUALIZER_BANDS / 2) {
            assertEquals(out[i], out[NOW_PLAYING_VISUALIZER_BANDS - 1 - i], 1e-6f)
        }
        val center = out[NOW_PLAYING_VISUALIZER_BANDS / 2]
        val edge = out[0]
        assertTrue("Expected center ($center) taller than edge ($edge)", center > edge)
    }

    @Test
    fun `mirrored mapping guards NaN, infinity, and out-of-range inputs`() {
        val raw = FloatArray(NOW_PLAYING_VISUALIZER_BANDS) { i ->
            when (i % 4) {
                0 -> Float.NaN
                1 -> Float.POSITIVE_INFINITY
                2 -> -0.5f
                else -> 3.0f
            }
        }
        val out = FloatArray(NOW_PLAYING_VISUALIZER_BANDS)
        mapSpectrumToMirroredBars(raw, out)

        out.forEach { v ->
            assertTrue("Expected finite value in 0..1, got $v", v.isFinite() && v in 0f..1f)
        }
    }

    @Test
    fun `envelope attacks smoothly on audio and settles completely to zero when paused`() {
        val current = FloatArray(NOW_PLAYING_VISUALIZER_BANDS)
        val target = FloatArray(NOW_PLAYING_VISUALIZER_BANDS) { 0.9f }

        val firstPeak = stepVisualizerEnvelope(current, target, dtSeconds = 0.016f, listening = true)
        assertTrue("Should attack upward immediately", firstPeak > 0.2f && firstPeak < 0.9f)

        var peak = firstPeak
        repeat(40) {
            peak = stepVisualizerEnvelope(current, target, dtSeconds = 0.016f, listening = true)
        }
        assertTrue("Should converge near target", peak > 0.85f)

        repeat(120) {
            peak = stepVisualizerEnvelope(current, target, dtSeconds = 0.016f, listening = false)
        }
        assertEquals("Paused bars must settle to exact zero so frame loop stops", 0f, peak, 0f)
        assertTrue(current.all { it == 0f })
    }
}
