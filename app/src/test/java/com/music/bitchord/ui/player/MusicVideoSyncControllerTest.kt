package com.music.bitchord.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MusicVideoSyncControllerTest {

    @Test
    fun bluetoothBackwardSnapAndSawtoothJitterTriggersZeroSeeksAndSteadyRate() {
        val sync = MusicVideoSyncController()
        var nowMs = 10_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = 27_000L)

        // Replay RC-JZSE9Q Bluetooth A2DP jitter: raw position snaps backward
        // (28_000 -> 27_100 -> 28_050) and oscillates by +-350ms while video advances smoothly.
        val rawSamples = longArrayOf(
            27_180L,
            27_360L,
            27_540L,
            27_720L,
            27_900L,
            28_080L,
            27_100L, // backward snap like 0:28 -> 0:27
            28_440L,
            28_050L, // another backward dip
            28_800L,
            28_500L, // sawtooth lag
            29_160L,
            29_340L,
            29_520L,
            29_050L, // transient 470ms stall
            29_880L,
        )

        var videoPosMs = 27_000L
        for (raw in rawSamples) {
            nowMs += 180L
            videoPosMs += 180L
            val action = sync.evaluate(
                rawAudioPosMs = raw,
                audioIsPlaying = true,
                audioSpeed = 1f,
                videoPosMs = videoPosMs,
                videoDurationMs = 240_000L,
                videoIsBuffering = false,
                videoIsEnded = false,
                nowMs = nowMs,
            )
            assertEquals(true, action.playWhenReady)
            assertNull("Bluetooth jitter must not trigger hard seek at raw=$raw", action.seekToMs)
            val speed = action.targetSpeed ?: 1f
            assertTrue("Expected steady ~1.0x speed under BT jitter, got $speed", abs(speed - 1f) < 0.02f)
        }
    }

    @Test
    fun healthyMonotonicSpeakerOrUsbPlaybackStaysLockedAtBaseSpeed() {
        val sync = MusicVideoSyncController()
        var nowMs = 1_000L
        var posMs = 5_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = posMs)

        repeat(20) {
            nowMs += 180L
            posMs += 180L
            val action = sync.evaluate(
                rawAudioPosMs = posMs,
                audioIsPlaying = true,
                audioSpeed = 1f,
                videoPosMs = posMs + 15L,
                videoDurationMs = 200_000L,
                videoIsBuffering = false,
                videoIsEnded = false,
                nowMs = nowMs,
            )
            assertNull(action.seekToMs)
            assertEquals(1f, action.targetSpeed!!, 0.0001f)
        }
    }

    @Test
    fun announcedDiscontinuitySeeksImmediatelyEvenInsideCooldown() {
        val sync = MusicVideoSyncController()
        sync.reset(nowMs = 1_000L, initialAudioPosMs = 10_000L)

        // User scrubs forward to 60_000ms immediately after load.
        sync.onDiscontinuity()
        val action = sync.evaluate(
            rawAudioPosMs = 60_000L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 10_180L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = 1_180L,
        )
        assertEquals(true, action.playWhenReady)
        assertNotNull(action.seekToMs)
        assertEquals(60_000L + sync.currentSeekLeadMs, action.seekToMs)
    }

    @Test
    fun sustainedRealDriftTriggersConfirmedSeekAndRespectsCooldown() {
        val sync = MusicVideoSyncController()
        var nowMs = 5_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = 20_000L)
        // First in-sync tick settles the initial landing window.
        nowMs += 180L
        sync.evaluate(
            rawAudioPosMs = 20_180L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 20_180L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        nowMs += 1_820L // past initial load cooldown

        // Tick 1 with 900ms drift in steady playback: must NOT seek on single tick.
        val first = sync.evaluate(
            rawAudioPosMs = 22_000L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 21_100L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        assertNull(first.seekToMs)

        // Tick 2 with 900ms drift in same direction: confirmed seek fires.
        nowMs += 180L
        val second = sync.evaluate(
            rawAudioPosMs = 22_180L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 21_280L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        assertNotNull(second.seekToMs)

        // Subsequent ticks inside 1800ms cooldown must NOT seek again.
        repeat(3) {
            nowMs += 180L
            val inCooldown = sync.evaluate(
                rawAudioPosMs = 22_180L + (it + 1) * 180L,
                audioIsPlaying = true,
                audioSpeed = 1f,
                videoPosMs = 21_280L,
                videoDurationMs = 240_000L,
                videoIsBuffering = false,
                videoIsEnded = false,
                nowMs = nowMs,
            )
            assertNull(inCooldown.seekToMs)
        }
    }

    @Test
    fun moderateDriftUsesGentleEmaNudgeWithoutHardSeek() {
        val sync = MusicVideoSyncController()
        var nowMs = 1_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = 10_000L)

        var lastSpeed = 1f
        repeat(6) {
            nowMs += 180L
            val audioPos = 10_000L + (it + 1) * 180L
            val action = sync.evaluate(
                rawAudioPosMs = audioPos,
                audioIsPlaying = true,
                audioSpeed = 1f,
                videoPosMs = audioPos - 250L, // video 250ms behind
                videoDurationMs = 240_000L,
                videoIsBuffering = false,
                videoIsEnded = false,
                nowMs = nowMs,
            )
            assertNull(action.seekToMs)
            lastSpeed = action.targetSpeed!!
        }
        assertTrue("Expected gentle speed-up > 1.01x and <= 1.06x, got $lastSpeed", lastSpeed in 1.01f..1.06f)
    }

    @Test
    fun pausedScrubAndEndedRewindSeekAccurately() {
        val sync = MusicVideoSyncController()
        sync.reset(nowMs = 1_000L, initialAudioPosMs = 30_000L)

        val pausedAction = sync.evaluate(
            rawAudioPosMs = 45_000L,
            audioIsPlaying = false,
            audioSpeed = 1f,
            videoPosMs = 30_000L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = 1_500L,
        )
        assertEquals(false, pausedAction.playWhenReady)
        assertEquals(45_000L, pausedAction.seekToMs)

        sync.onDiscontinuity()
        val endedRewind = sync.evaluate(
            rawAudioPosMs = 1_000L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 240_000L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = true,
            nowMs = 2_000L,
        )
        assertEquals(1_000L, endedRewind.seekToMs)
    }

    @Test
    fun seekLeadStaysCappedBelowHardSeekThreshold() {
        val sync = MusicVideoSyncController()
        sync.reset(nowMs = 1_000L, initialAudioPosMs = 10_000L)
        sync.onDiscontinuity()
        sync.evaluate(
            rawAudioPosMs = 50_000L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 10_000L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = 2_000L,
        )
        // Simulate slow 2_000ms decoder seek landing.
        sync.onVideoReady(nowMs = 4_000L)
        assertTrue(sync.currentSeekLeadMs <= MusicVideoSyncController.MAX_SEEK_LEAD_MS)
        assertTrue(sync.currentSeekLeadMs < MusicVideoSyncController.HARD_SEEK_DRIFT_MS)
    }

    @Test
    fun nonUnitPlaybackSpeedAdvancesMonotonicClockProportionally() {
        val sync = MusicVideoSyncController()
        var nowMs = 1_000L
        var posMs = 10_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = posMs)

        repeat(10) {
            nowMs += 200L
            posMs += 300L // 1.5x speed
            val action = sync.evaluate(
                rawAudioPosMs = posMs,
                audioIsPlaying = true,
                audioSpeed = 1.5f,
                videoPosMs = posMs,
                videoDurationMs = 240_000L,
                videoIsBuffering = false,
                videoIsEnded = false,
                nowMs = nowMs,
            )
            assertNull(action.seekToMs)
            assertEquals(1.5f, action.targetSpeed!!, 0.001f)
        }
    }

    @Test
    fun lateSeekLandingTriggersSingleOneShotCorrectionWithoutLooping() {
        val sync = MusicVideoSyncController()
        var nowMs = 1_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = 20_000L)

        // Decoder took 800ms to prepare and landed 580ms behind audio (under 700ms steady threshold).
        nowMs += 800L
        val landing = sync.evaluate(
            rawAudioPosMs = 20_800L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 20_220L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        assertNotNull("Late landing > 320ms must correct immediately", landing.seekToMs)

        // If the correction still lands 450ms off, it must NOT loop another landing seek.
        nowMs += 360L
        val afterCorrection = sync.evaluate(
            rawAudioPosMs = 21_160L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 20_710L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        assertNull("One-shot landing correction must not loop", afterCorrection.seekToMs)
    }

    @Test
    fun videoMapChangeResyncsWithoutAcceptingBluetoothBackwardSnap() {
        val sync = MusicVideoSyncController()
        var nowMs = 10_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = 30_000L)

        // Companion time map refines (+2_000ms video offset) on a tick where BT reports a backward snap.
        nowMs += 180L
        sync.onVideoMapChanged()
        val action = sync.evaluate(
            rawAudioPosMs = 29_100L, // backward BT snap during map change
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 30_180L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
            mapToVideoPosition = { it + 2_000L },
        )
        assertNotNull(action.seekToMs)
        // Must seek relative to monotonic ~30_180 + 2_000 + lead, NOT backward 29_100!
        assertTrue("Expected seek >= 32_180ms, got ${action.seekToMs}", action.seekToMs!! >= 32_180L)
    }

    @Test
    fun seekWhileAudioBufferingKeepsLandingCorrectionArmedOnResume() {
        val sync = MusicVideoSyncController()
        var nowMs = 1_000L
        sync.reset(nowMs = nowMs, initialAudioPosMs = 10_000L)

        // User seeks to an unbuffered spot: audio briefly reports isPlaying = false.
        nowMs += 500L
        sync.onDiscontinuity()
        val pausedSeek = sync.evaluate(
            rawAudioPosMs = 60_000L,
            audioIsPlaying = false,
            audioSpeed = 1f,
            videoPosMs = 10_500L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        assertEquals(60_000L, pausedSeek.seekToMs)

        // Audio resumes playing while video landed 580ms behind: one-shot landing correction fires.
        nowMs += 600L
        val resumed = sync.evaluate(
            rawAudioPosMs = 60_600L,
            audioIsPlaying = true,
            audioSpeed = 1f,
            videoPosMs = 60_020L,
            videoDurationMs = 240_000L,
            videoIsBuffering = false,
            videoIsEnded = false,
            nowMs = nowMs,
        )
        assertNotNull("Landing correction must fire after buffering seek resumes", resumed.seekToMs)
    }
}
