package com.music.bitchord.playback.audio.bitperfect.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsbQueueWatchTest {
    private val watch = UsbQueueWatch(queueMs = 30)

    @Test
    fun waitsTheQueueCoversAreNoTrouble() {
        assertNull(watch.late(1_000, 23, playing = true))
        assertNull(watch.late(1_250, 30, playing = true))
    }

    @Test
    fun aWaitLongerThanTheQueueIsReportedOnce() {
        assertEquals(41L, watch.late(1_000, 41, playing = true))
        assertNull(watch.late(1_250, 41, playing = true))
    }

    @Test
    fun atMostOneLineComesEveryTenSeconds() {
        assertEquals(41L, watch.late(1_000, 41, playing = true))
        assertNull(watch.late(2_000, 55, playing = true))
        assertEquals("the longest is still told", 55L, watch.late(11_000, 55, playing = true))
    }

    @Test
    fun aWaitAroundAStartAPauseOrASeekIsNotHeard() {
        watch.disturbed(1_000)
        assertNull(watch.late(1_100, 200, playing = true))
        assertNull(watch.late(2_000, 200, playing = true))
        assertNull(watch.late(3_000, 400, playing = false))
        assertNull(watch.late(4_000, 400, playing = true))
        assertEquals(500L, watch.late(5_000, 500, playing = true))
    }
}
