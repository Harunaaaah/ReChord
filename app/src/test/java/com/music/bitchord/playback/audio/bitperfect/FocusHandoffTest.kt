package com.music.bitchord.playback.audio.bitperfect

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusHandoffTest {
    private val focus = FocusHandoff()

    @Test
    fun aShortLossIsTakenUntilItEnds() {
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertTrue(focus.taken)
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        assertFalse(focus.taken)
        assertEquals(0, focus.listenerActions)
    }

    @Test
    fun aPassingLossIsHeldBrieflyAndLongerWhenItKeepsHappening() {
        var now = 0L
        val timed = FocusHandoff(clock = { now })
        val lost = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        val back = Player.PLAYBACK_SUPPRESSION_REASON_NONE
        assertNull(timed.briefHoldMs)

        timed.onSuppression(lost)
        assertEquals(FocusHandoff.BRIEF_HOLD_MS, timed.briefHoldMs)
        now += 3_000
        timed.onSuppression(back)
        assertNull(timed.briefHoldMs)

        now += FocusHandoff.REPEAT_WINDOW_MS - 1
        timed.onSuppression(lost)
        assertEquals(FocusHandoff.REPEATED_HOLD_MS, timed.briefHoldMs)
        now += 3_000
        assertEquals("does not change under way", FocusHandoff.REPEATED_HOLD_MS, timed.briefHoldMs)

        // A long one, such as a call, says nothing about the next.
        now += FocusHandoff.REPEAT_WINDOW_MS
        timed.onSuppression(back)
        timed.onSuppression(lost)
        assertEquals(FocusHandoff.BRIEF_HOLD_MS, timed.briefHoldMs)
    }

    @Test
    fun aLastingLossIsNeverHeld() {
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertTrue(focus.taken)
        assertNull(focus.briefHoldMs)

        // Nor does it make the next short one count as a repeat.
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        focus.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertEquals(FocusHandoff.BRIEF_HOLD_MS, focus.briefHoldMs)
    }

    @Test
    fun aLastingLossIsTakenUntilTheListenerActs() {
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertTrue(focus.taken)
        focus.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(focus.taken)
        assertEquals(1, focus.listenerActions)
    }

    @Test
    fun aShortLossThatTurnsLastingStaysTaken() {
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        assertTrue(focus.taken)
    }

    @Test
    fun onlyTheListenersOwnPlayIsReportedAsOne() {
        var plays = 0
        val tracked = FocusHandoff(onListenerPlay = { plays++ })
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        tracked.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertEquals(0, plays)
        tracked.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        tracked.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
        assertEquals(2, plays)
    }

    @Test
    fun theListenersOwnPauseIsNotALoss() {
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(focus.taken)
        assertTrue(focus.playerPaused)
        focus.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(focus.playerPaused)
    }

    @Test
    fun aWaitForDataIsNotAStopButTheEndOfTheQueueIs() {
        focus.onPlaybackState(Player.STATE_READY)
        focus.onPlaybackState(Player.STATE_BUFFERING)
        assertFalse(focus.stopped)
        focus.onPlaybackState(Player.STATE_ENDED)
        assertTrue(focus.stopped)
        focus.onPlaybackState(Player.STATE_BUFFERING)
        assertFalse(focus.stopped)
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertTrue(focus.stopped)
    }

    @Test
    fun onTakenCallbackFiresOncePerFocusLossTransition() {
        var callbacks = 0
        val tracked = FocusHandoff(onTaken = { callbacks++ })
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertEquals(0, callbacks)

        tracked.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertEquals(1, callbacks)

        // Turning into lasting loss while already taken must not double-fire.
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertEquals(1, callbacks)

        // Listener resumes, then another lasting loss fires again.
        tracked.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(tracked.taken)
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertEquals(2, callbacks)
    }
}
