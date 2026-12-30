package com.music.bitchord.playback.queue

import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.model.FlowMood
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TopPickMood
import com.music.bitchord.data.stats.RankedSong
import com.music.bitchord.ui.components.chrome.miniPlayerProgressFraction
import com.music.bitchord.ui.components.chrome.resolveMiniPlayerCoverTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowSeedSelectionTest {

    private fun song(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist $id",
        genre: String? = null,
        localUri: String? = null,
    ) = Song(
        videoId = id,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        localGenre = genre,
        localUri = localUri,
    )

    @Test
    fun forYouBoostsTimeOfDayMatchesAndKeepsDistinctSeedArtists() {
        val top = listOf(
            RankedSong(song("s1", artist = "Alpha"), ms = 900_000, plays = 20),
            RankedSong(song("s2", artist = "Alpha"), ms = 800_000, plays = 18),
            RankedSong(song("s3", artist = "Beta"), ms = 400_000, plays = 6),
            RankedSong(song("s4", artist = "Gamma"), ms = 300_000, plays = 4),
        )
        val seeds = FlowMixEngine.selectFlowSeeds(
            mood = FlowMood.FOR_YOU,
            timeOfDayVideoIds = setOf("s4"),
            timeOfDayArtistKeys = setOf("gamma"),
            topSongs = top,
            seedRandom = 42L,
            limit = 3,
        )
        assertEquals(3, seeds.size)
        assertEquals("s4", seeds.first().videoId)
        assertEquals(3, seeds.map { it.artist }.distinct().size)
    }

    @Test
    fun discoverySkipsTopThreeOverplayedHitsWhenDeeperHistoryExists() {
        val top = (1..8).map { i ->
            RankedSong(
                song("t$i", artist = "Artist $i"),
                ms = (9 - i) * 100_000L,
                plays = (9 - i) * 5,
            )
        }
        val seeds = FlowMixEngine.selectFlowSeeds(
            mood = FlowMood.DISCOVERY,
            timeOfDayVideoIds = emptySet(),
            timeOfDayArtistKeys = emptySet(),
            topSongs = top,
            seedRandom = 7L,
            limit = 3,
        )
        assertEquals(3, seeds.size)
        assertTrue(
            "Discovery should prefer deeper history over the top 3 overplayed tracks",
            seeds.none { it.videoId in setOf("t1", "t2", "t3") },
        )
    }

    @Test
    fun selectFlowSeedsExcludesLocalOnlyTracksFromOnlineSeeds() {
        val top = listOf(
            RankedSong(song("local1", localUri = "content://media/1"), ms = 999_000, plays = 50),
            RankedSong(song("yt1", artist = "Online Artist"), ms = 120_000, plays = 2),
        )
        val seeds = FlowMixEngine.selectFlowSeeds(
            mood = FlowMood.FOR_YOU,
            timeOfDayVideoIds = setOf("local1"),
            timeOfDayArtistKeys = emptySet(),
            topSongs = top,
            seedRandom = 1L,
        )
        assertEquals(listOf("yt1"), seeds.map { it.videoId })
    }

    @Test
    fun offlineFlowPrioritizesMatchingGenreAndFallsBackToFullLibrary() {
        val library = listOf(
            song("c1", genre = "Ambient Chill", artist = "A", localUri = "file:///1"),
            song("c2", genre = "Lo-Fi Acoustic", artist = "B", localUri = "file:///2"),
            song("e1", genre = "Heavy Metal", artist = "C", localUri = "file:///3"),
            song("e2", genre = "Hard Rock", artist = "D", localUri = "file:///4"),
        )
        val chillQueue = FlowMixEngine.buildOfflineFlowQueue(
            mood = FlowMood.CHILL,
            librarySongs = library,
            seedRandom = 99L,
        )
        assertEquals(4, chillQueue.size)
        assertEquals(setOf("c1", "c2"), chillQueue.take(2).map { it.videoId }.toSet())

        // Untyped tracks still produce a full non-empty shuffled queue.
        val untagged = listOf(
            song("u1", artist = "X", localUri = "file:///u1"),
            song("u2", artist = "Y", localUri = "file:///u2"),
        )
        assertEquals(2, FlowMixEngine.buildOfflineFlowQueue(FlowMood.FOCUS, untagged, seedRandom = 3L).size)
    }

    @Test
    fun offlineDiscoveryPutsLeastPlayedTracksFirst() {
        val library = listOf(
            song("played1", artist = "A", localUri = "file:///1"),
            song("played2", artist = "B", localUri = "file:///2"),
            song("fresh1", artist = "C", localUri = "file:///3"),
            song("fresh2", artist = "D", localUri = "file:///4"),
        )
        val queue = FlowMixEngine.buildOfflineFlowQueue(
            mood = FlowMood.DISCOVERY,
            librarySongs = library,
            playCounts = mapOf("played1" to 40, "played2" to 25),
            seedRandom = 11L,
        )
        assertEquals(setOf("fresh1", "fresh2"), queue.take(2).map { it.videoId }.toSet())
    }

    @Test
    fun offlineDiscoveryHandlesLargeTiedZeroPlayLibraryWithoutComparatorCrash() {
        val library = (1..120).map { i ->
            song("zero_$i", artist = "Artist ${i % 15}", localUri = "file:///zero_$i.flac")
        }
        val queue = FlowMixEngine.buildOfflineFlowQueue(
            mood = FlowMood.DISCOVERY,
            librarySongs = library,
            playCounts = emptyMap(),
            seedRandom = 12345L,
            limit = 40,
        )
        assertEquals(40, queue.size)
        assertEquals(40, queue.map { it.videoId }.distinct().size)
    }

    @Test
    fun moodMatchingUsesWordBoundariesNotSubstrings() {
        val library = listOf(
            song("false_rap", title = "Grapes of Wrath", artist = "A", localUri = "file:///1"),
            song("false_pop", title = "Popular Mechanics", artist = "B", localUri = "file:///2"),
            song("true_rap", title = "Freestyle", genre = "Hip-Hop / Rap", artist = "C", localUri = "file:///3"),
        )
        val queue = FlowMixEngine.buildOfflineFlowQueue(
            mood = FlowMood.ENERGY,
            librarySongs = library,
            seedRandom = 5L,
        )
        assertEquals("true_rap", queue.first().videoId)
    }

    @Test
    fun spaceArtistsAvoidsConsecutiveSameArtistWhenPossible() {
        val input = listOf(
            song("1", artist = "Same"),
            song("2", artist = "Same"),
            song("3", artist = "Other"),
            song("4", artist = "Third"),
        )
        val spaced = FlowMixEngine.spaceArtists(input)
        assertEquals(4, spaced.size)
        for (i in 1 until spaced.size) {
            assertNotEquals(spaced[i - 1].artist, spaced[i].artist)
        }
    }

    @Test
    fun mappedTopPickMoodCoversAllFlowMoods() {
        assertEquals(TopPickMood.CHILL, FlowMixEngine.mappedTopPickMood(FlowMood.CHILL))
        assertEquals(TopPickMood.FOCUS, FlowMixEngine.mappedTopPickMood(FlowMood.FOCUS))
        assertEquals(TopPickMood.ENERGY, FlowMixEngine.mappedTopPickMood(FlowMood.ENERGY))
        assertEquals(TopPickMood.AFTER_HOURS, FlowMixEngine.mappedTopPickMood(FlowMood.LATE_NIGHT))
    }

    @Test
    fun miniPlayerProgressFractionGuardsZeroDurationAndClampsRange() {
        assertEquals(0f, miniPlayerProgressFraction(15_000L, 0L), 0.0001f)
        assertEquals(0f, miniPlayerProgressFraction(15_000L, -100L), 0.0001f)
        assertEquals(0f, miniPlayerProgressFraction(-500L, 180_000L), 0.0001f)
        assertEquals(0.5f, miniPlayerProgressFraction(90_000L, 180_000L), 0.0001f)
        assertEquals(1f, miniPlayerProgressFraction(250_000L, 180_000L), 0.0001f)
    }

    @Test
    fun miniPlayerCoverTintSuppressesAmoledDisabledAndNeutralCovers() {
        val vividViolet = 0xFF8B5CF6.toInt()
        val paleOffWhite = 0xFFFFFDFB.toInt()
        assertEquals(
            Color.Transparent,
            resolveMiniPlayerCoverTint(vividViolet, isDark = true, isAmoled = true, enabled = true, isGlass = false),
        )
        assertEquals(
            Color.Transparent,
            resolveMiniPlayerCoverTint(vividViolet, isDark = true, isAmoled = false, enabled = false, isGlass = false),
        )
        assertEquals(
            Color.Transparent,
            resolveMiniPlayerCoverTint(paleOffWhite, isDark = true, isAmoled = false, enabled = true, isGlass = false),
        )
        val tinted = resolveMiniPlayerCoverTint(vividViolet, isDark = true, isAmoled = false, enabled = true, isGlass = false)
        assertTrue("Vivid cover on dark non-AMOLED MiniPlayer should produce visible subtle tint", tinted.alpha > 0.08f)
    }
}
