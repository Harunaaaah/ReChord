package com.music.bitchord.playback.audio.bitperfect.usb

import org.junit.Assert.assertEquals
import org.junit.Test

class UsbFeedGapTest {
    private val gap = UsbFeedGap()

    @Test
    fun theLongestWaitCountsUntilItIsOld() {
        gap.fed(100_000)
        gap.fed(100_020)
        gap.fed(100_320)
        gap.fed(100_340)
        assertEquals(300, gap.longest(100_345))
        assertEquals("reading does not clear it", 300, gap.longest(100_346))
        for (at in 100_360L..125_000L step 20) gap.fed(at)
        assertEquals(20, gap.longest(125_000))
    }

    @Test
    fun aWaitThatStillGoesOnCounts() {
        gap.fed(100_000)
        assertEquals(700, gap.longest(100_700))
        assertEquals(30_000, gap.longest(130_000))
    }

    @Test
    fun aPauseIsNotAWait() {
        gap.fed(100_000)
        gap.idle(100_010)
        gap.fed(105_000)
        assertEquals(10, gap.longest(105_000))
    }
}
