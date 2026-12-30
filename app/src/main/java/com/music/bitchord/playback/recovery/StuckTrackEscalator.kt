package com.music.bitchord.playback.recovery

import com.music.bitchord.data.MonotonicClock
import kotlin.math.abs

/**
 * Escalates repeated [StuckPlayerException] timeouts at the same playback
 * position from audio-output recovery to stream recovery (cache eviction +
 * YouTube fallback).
 *
 * The first two stuck timeouts still go to output recovery so [AudioErrorRecovery]
 * can run both `RETRY` and `SYSTEM_DEFAULT` (recovering a wedged USB DAC or
 * audio sink without downgrading a lossless stream). If the same track stalls
 * a third time within [SAME_POSITION_WINDOW_MS] of the same position and within
 * [REPEATED_STUCK_WINDOW_MS], the cached/resolved stream itself is wedged and
 * escalates to stream recovery.
 */
internal class StuckTrackEscalator(
    private val nowMs: () -> Long = { MonotonicClock.nowMs() },
) {
    private data class StuckRecord(
        val positionMs: Long,
        val lastAtMs: Long,
        val count: Int,
    )

    private val records = mutableMapOf<String, StuckRecord>()

    fun shouldEscalateToStreamRecovery(mediaId: String, positionMs: Long): Boolean {
        val now = nowMs()
        val prev = records[mediaId]
        val sameStall = prev != null &&
            abs(positionMs - prev.positionMs) <= SAME_POSITION_WINDOW_MS &&
            (now - prev.lastAtMs) in 0L..REPEATED_STUCK_WINDOW_MS
        val nextCount = if (sameStall) prev!!.count + 1 else 1
        if (nextCount >= ESCALATE_ON_HIT) {
            records.remove(mediaId)
            return true
        }
        records[mediaId] = StuckRecord(positionMs = positionMs, lastAtMs = now, count = nextCount)
        return false
    }

    fun onTrackChanged(becameCurrent: String?) {
        if (becameCurrent == null) {
            records.clear()
        } else {
            records.keys.retainAll(setOf(becameCurrent))
        }
    }

    fun remove(mediaId: String) {
        records.remove(mediaId)
    }

    fun clear() {
        records.clear()
    }

    companion object {
        const val SAME_POSITION_WINDOW_MS = 1_000L
        const val REPEATED_STUCK_WINDOW_MS = 120_000L
        const val ESCALATE_ON_HIT = 3
    }
}
