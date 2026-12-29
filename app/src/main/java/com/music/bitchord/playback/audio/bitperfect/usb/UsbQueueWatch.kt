/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

/**
 * Notices when usbdac's thread came back later than its USB queue of [queueMs] could cover. The DAC
 * then ran out of audio, which neither the lost frames nor the underruns count.
 *
 * usbdac gives only the longest wait since the stream started, so a wait is seen once it is the longest.
 */
internal class UsbQueueWatch(private val queueMs: Int) {
    private var longestMs = 0L
    private var settledAtMs = Long.MIN_VALUE
    private var reportedAtMs: Long? = null
    private var unreportedMs = 0L

    /** A start, a pause or a seek: a wait around it is not heard. */
    @Synchronized
    fun disturbed(nowMs: Long) {
        settledAtMs = nowMs + SETTLE_MS
    }

    /** The wait to report, at most once per [REPORT_EVERY_MS]; null when all is well. */
    @Synchronized
    fun late(nowMs: Long, longestWaitMs: Long, playing: Boolean): Long? {
        if (longestWaitMs > longestMs) {
            longestMs = longestWaitMs
            if (playing && nowMs >= settledAtMs && longestWaitMs > queueMs) unreportedMs = longestWaitMs
        }
        if (unreportedMs == 0L || reportedAtMs?.let { nowMs - it < REPORT_EVERY_MS } == true) return null
        reportedAtMs = nowMs
        return unreportedMs.also { unreportedMs = 0L }
    }

    companion object {
        /** Longer than the time between two polls of the counters, so a wait before it is not blamed on the music. */
        const val SETTLE_MS = 500L
        const val REPORT_EVERY_MS = 10_000L
    }
}
