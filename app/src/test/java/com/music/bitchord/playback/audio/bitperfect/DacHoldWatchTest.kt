package com.music.bitchord.playback.audio.bitperfect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DacHoldWatchTest {
    private var now = 0L
    private var otherAppPlays = false
    private var releases = 0
    private var changed: (() -> Unit)? = null
    private val due = mutableListOf<Pair<Long, () -> Unit>>()
    private val watch: DacHoldWatch = DacHoldWatch(
        follow = { onChange ->
            changed = onChange
            { changed = null }
        },
        later = { delayMs, task ->
            val entry = now + delayMs to task
            due += entry
            { due.remove(entry) }
        },
        taken = { otherAppPlays },
        release = {
            releases++
            stopWatching()
        },
    )

    // As in the app, letting the DAC go ends the watch.
    private fun stopWatching(): Unit = watch.stop()

    private fun runTo(ms: Long) {
        now = ms
        due.filter { it.first <= ms }.also(due::removeAll).forEach { it.second() }
    }

    @Test
    fun aQuietPhoneKeepsTheDacForHours() {
        watch.start()
        runTo(8 * 3_600_000L)
        changed?.invoke()
        runTo(9 * 3_600_000L)
        assertEquals(0, releases)
        assertTrue(watch.watching)
    }

    @Test
    fun anAppThatStartsLongAfterThePauseGetsTheDacWithinHalfASecond() {
        watch.start()
        runTo(3_600_000L)
        otherAppPlays = true
        changed?.invoke()
        runTo(3_600_000L + 499)
        assertEquals(0, releases)
        runTo(3_600_000L + 500)
        assertEquals(1, releases)
        assertFalse(watch.watching)
    }

    @Test
    fun anAppThatStartsSlowlyStillGetsIt() {
        watch.start()
        changed?.invoke()
        runTo(500)
        otherAppPlays = true
        runTo(2_000)
        assertEquals(1, releases)
    }

    @Test
    fun anAppThatAlreadyPlaysWhenTheHoldBeginsGetsIt() {
        otherAppPlays = true
        watch.start()
        runTo(500)
        assertEquals(1, releases)
    }

    @Test
    fun aSoundShorterThanHalfASecondDoesNotCostTheDac() {
        watch.start()
        otherAppPlays = true
        changed?.invoke()
        otherAppPlays = false
        runTo(2_000)
        assertEquals(0, releases)
    }

    @Test
    fun nothingIsLetGoOnceTheMusicGoesOn() {
        watch.start()
        otherAppPlays = true
        changed?.invoke()
        watch.stop()
        watch.start()
        otherAppPlays = false
        runTo(400)
        assertEquals(0, releases)
        watch.stop()
        otherAppPlays = true
        runTo(10_000)
        assertEquals(0, releases)
        assertEquals(null, changed)
    }

    @Test
    fun repeatedChangesDoNotQueueDuplicatesOrStarveReleaseAndStopCancelsAll() {
        watch.start()
        assertEquals(2, due.size)
        otherAppPlays = true
        // Churning playback config every 200 ms must neither grow the queue nor postpone the 500 ms check.
        runTo(200)
        changed?.invoke()
        runTo(400)
        changed?.invoke()
        assertEquals(2, due.size)
        runTo(500)
        assertEquals(1, releases)
        assertTrue(due.isEmpty())
    }
}
