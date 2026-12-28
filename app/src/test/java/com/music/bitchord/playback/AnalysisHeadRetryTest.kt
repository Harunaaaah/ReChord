package com.music.bitchord.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisHeadRetryTest {
    private val retry = AnalysisHeadRetry()

    @Test
    fun aTrackThatNeverFailedIsNotDue() {
        assertFalse(retry.takeDue("a", Long.MAX_VALUE))
    }

    @Test
    fun aFailedTrackIsDueOnceAfterTheWait() {
        retry.failed("a", 1_000)
        assertFalse(retry.takeDue("a", 30_999))
        assertTrue(retry.takeDue("a", 31_000))
        assertFalse("handed out once", retry.takeDue("a", 500_000))
    }

    @Test
    fun thereAreTwoRetriesAndTheSecondWaitsLonger() {
        retry.failed("a", 0)
        assertTrue(retry.takeDue("a", 30_000))
        retry.failed("a", 40_000)
        assertFalse(retry.takeDue("a", 159_999))
        assertTrue(retry.takeDue("a", 160_000))
        retry.failed("a", 170_000)
        assertFalse(retry.takeDue("a", Long.MAX_VALUE))
    }

    @Test
    fun failuresOfRoundsThatWereNotRetriesSpendNothing() {
        repeat(5) { retry.failed("a", it * 1_000L) }
        assertTrue(retry.takeDue("a", 34_000))
        retry.failed("a", 40_000)
        assertTrue(retry.takeDue("a", 160_000))
    }

    @Test
    fun withoutAConnectionTheRetryIsKept() {
        retry.failed("a", 0)
        assertFalse(retry.takeDue("a", 60_000) { false })
        assertFalse("asked again only after a while", retry.takeDue("a", 60_250) { error("asked") })
        assertTrue(retry.takeDue("a", 65_000) { true })
        // The connection went away during that try, so it does not count.
        retry.failed("a", 66_000, offline = true)
        assertTrue(retry.takeDue("a", 96_000))
        retry.failed("a", 97_000)
        assertTrue(retry.takeDue("a", 217_000))
    }

    @Test
    fun anotherCallersRoundEndingOfflineGivesNothingBack() {
        retry.failed("a", 0)
        assertTrue(retry.takeDue("a", 30_000))
        retry.failed("a", 40_000)
        assertTrue(retry.takeDue("a", 160_000))
        retry.failed("a", 170_000)
        repeat(3) { retry.failed("a", 180_000L + it, offline = true) }
        assertFalse(retry.takeDue("a", Long.MAX_VALUE))
    }

    @Test
    fun forgetAndClearStartAfreshAndTracksAreIndependent() {
        retry.failed("a", 0)
        retry.failed("b", 0)
        retry.forget("a")
        assertFalse(retry.takeDue("a", 60_000))
        assertTrue(retry.takeDue("b", 60_000))
        retry.failed("b", 60_000)
        retry.clear()
        assertFalse(retry.takeDue("b", Long.MAX_VALUE))
    }
}
