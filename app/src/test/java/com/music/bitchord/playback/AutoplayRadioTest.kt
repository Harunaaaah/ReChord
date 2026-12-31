package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplayRadioTest {
    private fun song(id: String) = Song(id, id, "Artist $id", null)

    @Test
    fun artistCardContinuesItsOwnPageBeforeStartingNewRadio() = runBlocking {
        val first = song("aaaaaaaaaaa")
        val next = song("bbbbbbbbbbb")
        val banned = song("ccccccccccc").copy(artist = "Seed Artist", artistId = "seed")
        val calls = mutableListOf<String?>()
        val radio = AutoplayRadio(
            page = { _, cursor, _ ->
                calls += cursor
                YtMusicRepository.SongPage(listOf(first, banned, next), null)
            },
            related = { error("Should use artist continuation first") },
            artistSongs = { _, _ -> error("Should use artist continuation first") },
        )
        radio.continueArtistRadio(first, "artist-page-2", "Seed Artist", "seed")
        assertEquals(listOf(next.videoId), radio.load(listOf(first), listOf(first), 5).map { it.videoId })
        assertEquals(listOf("artist-page-2"), calls)
    }

    @Test
    fun resumesOnlyWhenEndedAndListenerStillWantsPlayback() {
        assertTrue(shouldResumeAutoplay(ended = true, playWhenReady = true, hasNext = true))
        assertFalse(shouldResumeAutoplay(ended = true, playWhenReady = false, hasNext = true))
        assertFalse(shouldResumeAutoplay(ended = false, playWhenReady = true, hasNext = true))
        assertFalse(shouldResumeAutoplay(ended = true, playWhenReady = true, hasNext = false))
    }

    @Test
    fun continuesLatestEligibleSeedBeforeTryingEarlierSeeds() = runBlocking {
        val earlier = song("aaaaaaaaaaa")
        val latest = song("bbbbbbbbbbb")
        val first = song("ccccccccccc")
        val next = song("ddddddddddd")
        val calls = mutableListOf<Pair<String, String?>>()
        val radio = AutoplayRadio(
            page = { id, token, _ ->
                calls += id to token
                if (token == null) YtMusicRepository.SongPage(listOf(latest, first), "page-2")
                else YtMusicRepository.SongPage(listOf(next), null)
            },
            related = { error("No related fallback expected") },
            artistSongs = { _, _ -> error("No artist fallback expected") },
        )
        val queue = listOf(earlier, latest, song("content://local"))
        assertEquals(listOf(first.videoId), radio.load(queue, queue, 1).map { it.videoId })
        assertEquals(listOf(next.videoId), radio.load(queue + first, queue + first, 1).map { it.videoId })
        assertEquals(listOf(latest.videoId to null, latest.videoId to "page-2"), calls)
    }

    @Test
    fun fallsBackThroughRelatedToArtistWhenEarlierSourcesRepeatQueue() = runBlocking {
        val seed = song("aaaaaaaaaaa")
        val result = song("bbbbbbbbbbb")
        val calls = mutableListOf<String>()
        val radio = AutoplayRadio(
            page = { _, _, _ ->
                calls += "radio"
                YtMusicRepository.SongPage(listOf(seed), null)
            },
            related = { calls += "related"; listOf(seed) },
            artistSongs = { _, _ -> calls += "artist"; listOf(result) },
        )
        assertEquals(listOf(result.videoId), radio.load(listOf(seed), listOf(seed), 3).map { it.videoId })
        assertEquals(listOf("radio", "related", "artist"), calls)
    }

    @Test
    fun transientFailureDoesNotBurnSeedForSubsequentRetry() = runBlocking {
        val seed = song("ccccccccccc")
        val next = song("ddddddddddd")
        var attempt = 0
        val radio = AutoplayRadio(
            page = { _, _, _ ->
                attempt++
                if (attempt == 1) null else YtMusicRepository.SongPage(listOf(next), "page-2")
            },
            related = { emptyList() },
            artistSongs = { _, _ -> emptyList() },
        )
        assertEquals(emptyList<String>(), radio.load(listOf(seed), listOf(seed), 3).map { it.videoId })
        assertEquals(listOf(next.videoId), radio.load(listOf(seed), listOf(seed), 3).map { it.videoId })
        assertEquals(2, attempt)
    }

    @Test
    fun permanentlyEmptySeedRetiresAfterTwoFailuresAndFallsBackToEarlierSeed() = runBlocking {
        val earlier = song("eeeeeeeeeee")
        val dead = song("fffffffffff")
        val fallbackTrack = song("ggggggggggg")
        val radio = AutoplayRadio(
            page = { id, _, _ ->
                if (id == earlier.videoId) YtMusicRepository.SongPage(listOf(fallbackTrack), null) else null
            },
            related = { emptyList() },
            artistSongs = { _, _ -> emptyList() },
        )
        val queue = listOf(earlier, dead)
        assertEquals(emptyList<String>(), radio.load(queue, queue, 3).map { it.videoId })
        assertEquals(emptyList<String>(), radio.load(queue, queue, 3).map { it.videoId })
        // After 2 failed attempts, `dead` is retired so the 3rd load advances to `earlier`.
        assertEquals(listOf(fallbackTrack.videoId), radio.load(queue, queue, 3).map { it.videoId })
    }

    @Test
    fun fallbackForNewSeedClearsPreviousSeedContinuation() = runBlocking {
        val seedA = song("aaaaaaaaaa1")
        val seedB = song("bbbbbbbbbb2")
        val aFirst = song("aaaaaaaaaa3")
        val aPage2 = song("aaaaaaaaaa4")
        val bRelated = song("bbbbbbbbbb5")
        val calls = mutableListOf<Pair<String, String?>>()
        val radio = AutoplayRadio(
            page = { id, cont, _ ->
                calls += id to cont
                when {
                    id == seedA.videoId && cont == null -> YtMusicRepository.SongPage(listOf(aFirst), "a-page-2")
                    id == seedA.videoId && cont == "a-page-2" -> YtMusicRepository.SongPage(listOf(aPage2), null)
                    else -> null
                }
            },
            related = { id -> if (id == seedB.videoId) listOf(bRelated) else emptyList() },
            artistSongs = { _, _ -> emptyList() },
        )
        assertEquals(listOf(aFirst.videoId), radio.load(listOf(seedA), listOf(seedA), 1).map { it.videoId })
        // Exhaust seedA's continuation with already-queued aPage2, then switch to seedB whose page() fails
        // but related() succeeds; seedB must clear seedA's old continuation/pending.
        val existingWithAExhausted = listOf(seedA, aFirst, aPage2, seedB)
        assertEquals(listOf(bRelated.videoId), radio.load(existingWithAExhausted, listOf(seedB), 1).map { it.videoId })
        // Subsequent load on seedB must never re-use seedA's continuation.
        radio.load(existingWithAExhausted + bRelated, listOf(seedB, bRelated), 1)
        assertEquals(
            listOf(
                seedA.videoId to null,
                seedA.videoId to "a-page-2",
                seedB.videoId to null,
                bRelated.videoId to null,
            ),
            calls,
        )
    }
}
