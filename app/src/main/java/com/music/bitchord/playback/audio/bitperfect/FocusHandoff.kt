package com.music.bitchord.playback.audio.bitperfect

import android.os.SystemClock
import androidx.media3.common.Player

/**
 * Whether another app holds the audio, and how often the listener has pressed
 * play or pause since. A sink uses the first to give the DAC up quickly, and the
 * second to tell a listener's play from audio simply coming back.
 */
internal class FocusHandoff(
    private val onTaken: () -> Unit = {},
    /** The listener pressed play, here or from a remote. */
    private val onListenerPlay: () -> Unit = {},
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /** Lost until the listener acts, and lost until the other app finishes. */
    @Volatile
    private var lasting = false

    @Volatile
    private var passing = false

    val taken: Boolean get() = lasting || passing

    private var passingSinceMs = 0L
    private var shortLossEndedAtMs: Long? = null

    /** Settled when a loss starts, so it does not change while it is being waited out. */
    @Volatile
    private var holdMs = BRIEF_HOLD_MS

    /**
     * How long a DAC may be kept through the loss under way, so that a sound of a second does
     * not cost a close and a reopen; null for a loss that is not a passing one.
     */
    val briefHoldMs: Long? get() = if (passing && !lasting) holdMs else null

    @Volatile
    var playerPaused: Boolean = false
        private set

    /** The queue ended, or the player was stopped. */
    @Volatile
    private var finished = false

    /** Nothing is meant to be playing, as opposed to playback waiting for data. */
    val stopped: Boolean get() = playerPaused || finished

    @Volatile
    var listenerActions = 0
        private set

    fun onPlayWhenReady(playWhenReady: Boolean, reason: Int) {
        playerPaused = !playWhenReady
        val wasTaken = taken
        when (reason) {
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> if (!playWhenReady) lasting = true
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE,
            -> {
                lasting = false
                passing = false
                listenerActions++
                if (playWhenReady) onListenerPlay()
            }
        }
        if (!wasTaken && taken) onTaken()
    }

    fun onPlaybackState(state: Int) {
        finished = state == Player.STATE_ENDED || state == Player.STATE_IDLE
    }

    fun onSuppression(reason: Int) {
        val wasTaken = taken
        val passes = reason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        val now = clock()
        if (passes && !passing) {
            passingSinceMs = now
            val repeated = shortLossEndedAtMs?.let { now - it < REPEAT_WINDOW_MS } == true
            holdMs = if (repeated) REPEATED_HOLD_MS else BRIEF_HOLD_MS
        } else if (!passes && passing && !lasting && now - passingSinceMs <= SHORT_LOSS_MS) {
            shortLossEndedAtMs = now
        }
        passing = passes
        if (!wasTaken && taken) onTaken()
    }

    companion object {
        const val BRIEF_HOLD_MS = 1_500L

        /** For an app that keeps taking the audio and giving it back. */
        const val REPEATED_HOLD_MS = 4_000L
        const val REPEAT_WINDOW_MS = 30_000L
        const val SHORT_LOSS_MS = 5_000L
    }
}
