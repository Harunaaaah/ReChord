/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

/**
 * The longest recent wait between two pieces of audio the app gave the DAC. Longer than the buffer
 * means the app was late; a loss with a short one happened after the audio was handed over.
 *
 * Written by the playback thread, read by whichever thread reports a fault.
 */
internal class UsbFeedGap {
    private var lastFedAtMs: Long? = null
    private var windowStartedAtMs = 0L
    private var longest = 0L
    private var longestBefore = 0L

    @Synchronized
    fun fed(nowMs: Long) {
        note(nowMs)
        lastFedAtMs = nowMs
    }

    /** Nothing has to be fed until the next [fed]: a pause, a seek or the end of the track. */
    @Synchronized
    fun idle(nowMs: Long) {
        note(nowMs)
        lastFedAtMs = null
    }

    /** The longest wait in the last [WINDOW_MS] to twice that, counting one that still goes on. */
    @Synchronized
    fun longest(nowMs: Long): Long {
        note(nowMs)
        return maxOf(longest, longestBefore)
    }

    private fun note(nowMs: Long) {
        val age = nowMs - windowStartedAtMs
        if (age >= WINDOW_MS) {
            longestBefore = if (age < 2 * WINDOW_MS) longest else 0L
            longest = 0L
            windowStartedAtMs = nowMs
        }
        lastFedAtMs?.let { longest = maxOf(longest, nowMs - it) }
    }

    companion object {
        const val WINDOW_MS = 10_000L
    }
}
