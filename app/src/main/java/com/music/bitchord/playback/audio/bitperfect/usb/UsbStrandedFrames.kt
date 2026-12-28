/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

/**
 * Frames handed to usbdac that will never be reported as played, because the DAC
 * did not take them. usbdac leaves them out of its played count, so without this
 * the stream looks unfinished for good and the player never moves on.
 *
 * They are set aside only once the stream holds no audio at all and nothing has
 * changed between two checks. One empty reading is not proof: the played count and
 * the audio still pending are read one after the other, and audio may finish between.
 * Call it from the playback thread.
 */
internal class UsbStrandedFrames {
    var frames = 0L
        private set
    private var seenAccepted = NONE
    private var seenPlayed = NONE

    fun reset() {
        frames = 0L
        forget()
    }

    /** Returns true when frames were newly set aside. [playedFrames] is usbdac's own count. */
    fun check(acceptedFrames: Long, playedFrames: Long, pendingFrames: Long): Boolean {
        val left = acceptedFrames - playedFrames
        // A closed stream also answers zero; one that never played is the watchdog's to judge.
        if (playedFrames <= 0L || pendingFrames > 0L || left <= frames) {
            forget()
            return false
        }
        if (acceptedFrames != seenAccepted || playedFrames != seenPlayed) {
            seenAccepted = acceptedFrames
            seenPlayed = playedFrames
            return false
        }
        frames = left
        forget()
        return true
    }

    private fun forget() {
        seenAccepted = NONE
        seenPlayed = NONE
    }

    private companion object {
        const val NONE = -1L
    }
}
