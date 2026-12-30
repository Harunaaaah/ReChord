package com.music.bitchord.playback.recovery

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StuckTrackEscalatorTest {

    @Test
    fun firstTwoStuckHitsGoToOutputRecoveryThirdAtSamePositionEscalates() {
        var now = 1_000L
        val escalator = StuckTrackEscalator(nowMs = { now })
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        now += 10_000L
        assertTrue(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        // After escalating, state clears so a later retry starts fresh.
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
    }

    @Test
    fun repeatedStuckWithinOneSecondWindowEscalates() {
        var now = 1_000L
        val escalator = StuckTrackEscalator(nowMs = { now })
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 100L))
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 400L))
        now += 10_000L
        assertTrue(escalator.shouldEscalateToStreamRecovery("track-1", 900L))
    }

    @Test
    fun progressBeyondWindowOrExpiredTimeGivesOutputRecoveryFreshChance() {
        var now = 1_000L
        val escalator = StuckTrackEscalator(nowMs = { now })
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        // Advancing past 1s resets the streak.
        now += 15_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 15_000L))
        // Expiring past the 2-minute window also resets the streak.
        now += StuckTrackEscalator.REPEATED_STUCK_WINDOW_MS + 1L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 15_200L))
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 15_200L))
        now += 10_000L
        assertTrue(escalator.shouldEscalateToStreamRecovery("track-1", 15_200L))
    }

    @Test
    fun onTrackChangedPreservesCurrentTrackAndClearsOtherTracks() {
        var now = 1_000L
        val escalator = StuckTrackEscalator(nowMs = { now })
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        // Same track re-preparing after output recovery must NOT clear its stuck record.
        escalator.onTrackChanged("track-1")
        now += 10_000L
        assertTrue(escalator.shouldEscalateToStreamRecovery("track-1", 0L))

        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
        // Moving to a different track clears the old track's record.
        escalator.onTrackChanged("track-2")
        now += 10_000L
        assertFalse(escalator.shouldEscalateToStreamRecovery("track-1", 0L))
    }
}
