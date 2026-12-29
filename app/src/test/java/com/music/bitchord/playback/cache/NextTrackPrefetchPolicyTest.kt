package com.music.bitchord.playback.cache

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextTrackPrefetchPolicyTest {

    @Test
    fun preEndWindowFiresWithinLeadAndNotTooEarlyOrTooLate() {
        val duration = 180_000L
        assertFalse(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 150_000L, durationMs = duration))
        assertTrue(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 162_000L, durationMs = duration))
        assertTrue(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 178_500L, durationMs = duration))
        assertFalse(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 179_500L, durationMs = duration))
    }

    @Test
    fun preEndWindowScalesForShortTracksAndRejectsInvalidDurations() {
        assertFalse(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 5_000L, durationMs = 8_000L))
        assertFalse(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = -1L, durationMs = 120_000L))
        assertFalse(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 0L, durationMs = 0L))
        // 20s track -> 40% lead = 8s -> triggers at 12s..19s
        assertFalse(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 10_000L, durationMs = 20_000L))
        assertTrue(NextTrackPrefetchPolicy.isInPreEndWindow(positionMs = 13_000L, durationMs = 20_000L))
    }

    @Test
    fun streamUrlPrefetchHonorsOfflineLocalVideoAndDedup() {
        assertTrue(
            NextTrackPrefetchPolicy.shouldPrefetchStreamUrl(
                isOffline = false,
                isDirectFile = false,
                needsVideoConversion = false,
                alreadyWarmedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchStreamUrl(
                isOffline = true,
                isDirectFile = false,
                needsVideoConversion = false,
                alreadyWarmedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchStreamUrl(
                isOffline = false,
                isDirectFile = true,
                needsVideoConversion = false,
                alreadyWarmedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchStreamUrl(
                isOffline = false,
                isDirectFile = false,
                needsVideoConversion = true,
                alreadyWarmedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchStreamUrl(
                isOffline = false,
                isDirectFile = false,
                needsVideoConversion = false,
                alreadyWarmedForId = true,
            ),
        )
    }

    @Test
    fun coverArtPrefetchRespectsOfflineMeteredPressureAndAutoMixDedup() {
        assertTrue(
            NextTrackPrefetchPolicy.shouldPrefetchCoverArt(
                artworkUrl = "https://lh3.googleusercontent.com/cover.jpg",
                isOffline = false,
                isMetered = false,
                isUnderMemoryPressure = false,
                isAutoMixArmedForSameTrack = false,
                alreadyPrefetchedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchCoverArt(
                artworkUrl = "https://lh3.googleusercontent.com/cover.jpg",
                isOffline = true,
                isMetered = false,
                isUnderMemoryPressure = false,
                isAutoMixArmedForSameTrack = false,
                alreadyPrefetchedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchCoverArt(
                artworkUrl = "https://lh3.googleusercontent.com/cover.jpg",
                isOffline = false,
                isMetered = true,
                isUnderMemoryPressure = false,
                isAutoMixArmedForSameTrack = false,
                alreadyPrefetchedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchCoverArt(
                artworkUrl = "https://lh3.googleusercontent.com/cover.jpg",
                isOffline = false,
                isMetered = false,
                isUnderMemoryPressure = true,
                isAutoMixArmedForSameTrack = false,
                alreadyPrefetchedForId = false,
            ),
        )
        assertFalse(
            NextTrackPrefetchPolicy.shouldPrefetchCoverArt(
                artworkUrl = "https://lh3.googleusercontent.com/cover.jpg",
                isOffline = false,
                isMetered = false,
                isUnderMemoryPressure = false,
                isAutoMixArmedForSameTrack = true,
                alreadyPrefetchedForId = false,
            ),
        )
        // Local file/content artwork does not hit the network, so offline/metered still allows it.
        assertTrue(
            NextTrackPrefetchPolicy.shouldPrefetchCoverArt(
                artworkUrl = "content://media/external/audio/albumart/42",
                isOffline = true,
                isMetered = true,
                isUnderMemoryPressure = false,
                isAutoMixArmedForSameTrack = false,
                alreadyPrefetchedForId = false,
            ),
        )
    }
}
