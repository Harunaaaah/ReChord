/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

/**
 * Gathers a DAC's lost-audio events into few log lines. Some DACs lose a few frames dozens of
 * times a second: a line each would push everything else out of the log, and writing them adds
 * work at the worst moment. [lost] only counts. The next [due] tells the first loss, together with
 * counters that already include it; later ones are told once per [WINDOW_MS].
 *
 * The library also tells of silence the DAC did not take, during a pause or a change of format.
 * That is no loss: only a grown count of lost audio is reported.
 *
 * Events and checks come from different threads.
 */
internal class UsbLossSummary {
    data class Report(val events: Int, val frames: Long, val overMs: Long, val medianGapMs: Long?) {
        override fun toString() = "events=$events frames=$frames over=${overMs / 1_000}s medianGapMs=${medianGapMs ?: "-"}"
    }

    private var reportedAtMs: Long? = null
    private var firstAtMs = 0L
    private var lastAtMs: Long? = null
    private var events = 0
    private var toldLost = 0L
    private val gaps = ArrayList<Long>()

    /** The DAC did not take a transfer, of audio or of silence. */
    @Synchronized
    fun lost(nowMs: Long) {
        if (events == 0) firstAtMs = nowMs
        events++
        lastAtMs?.let { if (gaps.size < MAX_GAPS) gaps += nowMs - it }
        lastAtMs = nowMs
    }

    /**
     * What was lost since the last report, once its time has come; null with nothing to say.
     * [audioLost] is the stream's total of lost audio frames.
     */
    @Synchronized
    fun due(nowMs: Long, audioLost: Long): Report? {
        val reported = reportedAtMs
        return if (reported != null && nowMs - reported < WINDOW_MS) null else take(nowMs, audioLost)
    }

    /** Losses up to [audioLost] were reported elsewhere, because their count came after their event. */
    @Synchronized
    fun told(audioLost: Long) {
        toldLost = audioLost
    }

    /** Whatever is left, when the stream ends. */
    @Synchronized
    fun finish(nowMs: Long, audioLost: Long): Report? = take(nowMs, audioLost)

    private fun take(nowMs: Long, audioLost: Long): Report? {
        if (events == 0) return null
        val frames = audioLost - toldLost
        val report = if (frames > 0) {
            reportedAtMs = nowMs
            toldLost = audioLost
            Report(events, frames, nowMs - firstAtMs, gaps.sorted().getOrNull(gaps.size / 2))
        } else {
            lastAtMs = null
            null
        }
        events = 0
        gaps.clear()
        return report
    }

    companion object {
        const val WINDOW_MS = 10_000L
        private const val MAX_GAPS = 512
    }
}
