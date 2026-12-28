/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

/**
 * What Direct USB did since the app started, as numbers in memory. A healthy stream writes no log
 * line; this is how an exported report still answers whether anything was lost.
 */
internal class UsbSessionTally {
    private var streams = 0
    private var troubled = 0
    private var streamedMs = 0L
    private var underruns = 0L
    private var lostFrames = 0L
    private var slowestStartMs = 0L
    private var slowestLeadInMs = 0L

    @Synchronized
    fun streamClosed(streamedMs: Long, underruns: Long, lostFrames: Long, stalls: Long) {
        streams++
        if (isTrouble(underruns, lostFrames, stalls)) troubled++
        this.streamedMs += streamedMs
        this.underruns += underruns
        this.lostFrames += lostFrames
    }

    /** [leadInMs] of the wait is the silence played on purpose. */
    @Synchronized
    fun started(tookMs: Long, leadInMs: Long) {
        if (tookMs <= slowestStartMs) return
        slowestStartMs = tookMs
        slowestLeadInMs = leadInMs
    }

    /** One line for an exported report; empty when Direct USB was not used. */
    @Synchronized
    fun summary(): String {
        if (streams == 0 && slowestStartMs == 0L) return ""
        return "USB streams closed: $streams, $troubled with trouble, ${streamedMs / 60_000} min streamed, " +
            "underruns=$underruns lost=$lostFrames, " +
            "slowest start $slowestStartMs ms (lead-in silence $slowestLeadInMs ms)"
    }

    @Synchronized
    fun reset() {
        streams = 0
        troubled = 0
        streamedMs = 0L
        underruns = 0L
        lostFrames = 0L
        slowestStartMs = 0L
        slowestLeadInMs = 0L
    }

    companion object {
        /** The one of this process. */
        val process = UsbSessionTally()

        fun isTrouble(underruns: Long, lostFrames: Long, stalls: Long): Boolean =
            underruns > 0 || lostFrames > 0 || stalls > 0
    }
}
