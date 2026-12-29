package com.music.bitchord.playback.audio.bitperfect

import androidx.media3.common.util.UnstableApi
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.UsbBufferProfile
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver.USB_DIRECT
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSessionHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What listeners reported about Direct USB, by the reference of their report. None of it may come back. */
@androidx.annotation.OptIn(UnstableApi::class)
class UserReportReplayTest {
    private val world = OutputWorld(BitPerfectMode.USB_DIRECT)
    private val play = WorldPlayback(world)

    private fun startPlaying() {
        play.start()
        assertTrue(play.offer())
        assertEquals(USB_DIRECT, world.opened.single().driver)
        assertEquals(1, world.claims)
    }

    private fun pauseFor(ms: Long) {
        world.listenerPaused = true
        play.router.pause()
        repeat(10) {
            world.now += ms / 10
            play.tick()
        }
    }

    private fun resume() {
        world.listenerPaused = false
        play.router.play()
        play.offerNext()
        play.pump()
    }

    /** RC-UH6AEN: "let go" after a minute of pause, and claimed again at play. */
    @Test
    fun aPauseOfAnyLengthKeepsTheDac() {
        startPlaying()
        for (minutes in listOf(2L, 60L, 600L)) {
            pauseFor(minutes * 60_000)
            assertNotNull("$minutes min", world.held)
            assertFalse(world.opened.last().released)
            resume()
            assertTrue(world.opened.last().playing)
            assertEquals(USB_DIRECT, world.opened.last().driver)
            assertEquals("never taken from Android again", 1, world.claims)
        }
        assertTrue(play.normal.samples.isEmpty())
    }

    @Test
    fun anotherAppGetsTheDacAndRechordTakesItBack() {
        startPlaying()
        play.router.pause()
        world.taken = true
        world.now += BitPerfectAudioSink.FOCUS_RELEASE_MS
        play.tick()
        assertTrue(world.opened.single().released)
        assertNull(world.held)

        world.androidListed = true
        world.taken = false
        world.now += 60_000
        resume()
        assertEquals(USB_DIRECT, world.opened.last().driver)
        assertTrue(world.opened.last().playing)
        assertEquals(2, world.claims)
        assertTrue(play.normal.samples.isEmpty())
    }

    /** A held DAC that does not answer any more: claimed afresh, and the music plays. */
    @Test
    fun aHeldDacThatIsLostDoesNotStopTheMusic() {
        startPlaying()
        pauseFor(120_000)
        world.discardParked(this)
        resume()
        assertEquals(2, world.claims)
        assertTrue(world.opened.last().playing)
        assertTrue(play.normal.samples.isEmpty())
    }

    /** RC-RA84VH: the DAC was away for 2.6 s. */
    @Test
    fun aDacAwayForLessThanThreeSecondsPlaysOn() {
        startPlaying()
        world.dropDac()
        play.pump(times = 26, step = 100)
        assertEquals(0, world.pauses)
        world.returnDac()
        play.pump(times = 8, step = 100)
        assertEquals(2, world.opened.size)
        assertTrue(world.opened.last().playing)
        assertEquals(0, world.pauses)
        assertTrue(play.normal.samples.isEmpty())
    }

    /** RC-9UCEPY: single packets lost again and again. The song goes on, on the same stream. */
    @Test
    fun lostPacketsNeitherReopenNorSwitchTheOutput() {
        startPlaying()
        val stream = world.opened.single()
        repeat(110) {
            stream.neverTaken++
            stream.advance(Long.MAX_VALUE / 2)
            play.pump(times = 4, step = 250)
            play.offerNext()
        }
        assertFalse(stream.released)
        assertEquals(1, world.opened.size)
        assertTrue(world.recovered.isEmpty())
        assertTrue(play.normal.samples.isEmpty())
        assertTrue("the song still moves", stream.written > 500)
    }

    /** RC-HJLKFH: waits of 22.9 ms with an 8 ms queue. RC-C729VV, RC-SVTUM8, RC-ZFYFRG: cuts nothing counted. */
    @Test
    fun theQueueCoversTheWaitsThePhonesShowed() {
        assertEquals(30, UsbdacSessionHost.queueMs(UsbBufferProfile.BALANCED))
        assertTrue(UsbdacSessionHost.queueMs(UsbBufferProfile.LOW_CPU) > 23)
    }
}
