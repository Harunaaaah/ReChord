package com.music.bitchord.data

import com.music.bitchord.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * When a run of the app is written to disk. The Preview app saves every step. The production app
 * keeps its steps in memory and saves them only at an urgent one: a pause, a stop, the app swiped
 * away, and every few minutes of playback. Android may close the app at any time, and the steps
 * would be gone with it. Once something goes wrong, every step is saved from then on.
 */
internal class LogPolicy(private val savesEverything: Boolean) {
    private val troubled = AtomicBoolean()

    /** Something went wrong. */
    fun trouble() = troubled.set(true)

    fun maySave(urgent: Boolean): Boolean = savesEverything || urgent || troubled.get()

    companion object {
        fun ofThisBuild() = LogPolicy(savesEverything = BuildConfig.FLAVOR == "dev")
    }
}
