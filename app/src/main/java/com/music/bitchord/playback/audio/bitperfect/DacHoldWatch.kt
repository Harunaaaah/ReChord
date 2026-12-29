package com.music.bitchord.playback.audio.bitperfect

/**
 * Looks for another app's music while a DAC is held through a pause. A sink that has let its
 * stream go no longer looks for itself, so without this an app that starts later would play
 * without the DAC.
 */
internal class DacHoldWatch(
    /** Starts telling of every change in what the phone plays; returns how to stop that. */
    private val follow: (onChange: () -> Unit) -> (() -> Unit),
    /** Schedules [task] after [delayMs] and returns how to cancel it if superseded or stopped. */
    private val later: (delayMs: Long, task: () -> Unit) -> (() -> Unit),
    private val taken: () -> Boolean,
    private val release: () -> Unit,
) {
    private var stopFollowing: (() -> Unit)? = null
    private var epoch = 0
    private val pending = arrayOfNulls<() -> Unit>(LOOKS_MS.size)

    val watching: Boolean @Synchronized get() = stopFollowing != null

    @Synchronized
    fun start() {
        if (stopFollowing != null) return
        val mine = ++epoch
        stopFollowing = follow { look(mine) }
        // What already plays changes nothing more, so nothing would tell of it.
        look(mine)
    }

    @Synchronized
    fun stop() {
        epoch++
        cancelPendingLocked()
        stopFollowing?.invoke()
        stopFollowing = null
    }

    @Synchronized
    private fun takeSlotIfCurrent(watch: Int, slot: Int): Boolean {
        if (watch != epoch || stopFollowing == null) return false
        pending[slot] = null
        return true
    }

    private fun cancelPendingLocked() {
        for (i in pending.indices) {
            pending[i]?.invoke()
            pending[i] = null
        }
    }

    /** Android tells of a player before its sound is known, and a short sound is not worth the DAC. */
    @Synchronized
    private fun look(watch: Int) {
        if (watch != epoch || stopFollowing == null) return
        for (slot in LOOKS_MS.indices) {
            // Keep the short check non-starving while re-arming the final slow-start check.
            if (slot == LOOKS_MS.lastIndex) {
                pending[slot]?.invoke()
            } else if (pending[slot] != null) {
                continue
            }
            pending[slot] = later(LOOKS_MS[slot]) {
                if (takeSlotIfCurrent(watch, slot) && taken()) release()
            }
        }
    }

    companion object {
        /** The first is the time an idle DAC is given up after; the second is for an app that starts slowly. */
        val LOOKS_MS = listOf(BitPerfectAudioSink.FOCUS_RELEASE_MS, 2_000L)
    }
}
