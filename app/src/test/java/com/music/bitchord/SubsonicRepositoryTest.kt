package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.subsonic.SubsonicRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SubsonicRepositoryTest {

    private val trackA = Song(
        videoId = "subsonic:tr-a",
        title = "Track A",
        artist = "Artist",
        thumbnailUrl = null,
        durationText = "3:00",
    )

    private val trackB = Song(
        videoId = "subsonic:tr-b",
        title = "Track B",
        artist = "Artist",
        thumbnailUrl = null,
        durationText = "4:00",
    )

    @Before
    fun setUp() {
        SubsonicRepository.clearCollectionsLocked()
    }

    @After
    fun tearDown() {
        SubsonicRepository.clearCollectionsLocked()
    }

    @Test
    fun commitStarredIfCurrent_commitsHealthyRefresh() {
        val gen = SubsonicRepository.currentSessionGeneration()
        val epoch = SubsonicRepository.nextRefreshEpoch()

        SubsonicRepository.commitStarredIfCurrent(gen, epoch, listOf(trackA))

        assertTrue(SubsonicRepository.isStarred(trackA))
        assertEquals(listOf(trackA), SubsonicRepository.starredSongs.value)
    }

    @Test
    fun commitStarredIfCurrent_mergesServerListWithInFlightOrNewerToggle() {
        val gen = SubsonicRepository.currentSessionGeneration()
        val epochBefore = SubsonicRepository.nextRefreshEpoch()

        val mutation = SubsonicRepository.beginOptimisticStar(trackA, "tr-a")
        assertNotNull(mutation)
        assertTrue(SubsonicRepository.isStarred(trackA))

        // Refresh that started before the toggle merges server's Track B while keeping optimistic Track A.
        SubsonicRepository.commitStarredIfCurrent(gen, epochBefore, listOf(trackB))
        assertTrue(SubsonicRepository.isStarred(trackA))
        assertTrue(SubsonicRepository.isStarred(trackB))

        // Refresh started while toggle is still in flight stays merged even if toggle finishes before commit.
        val epochDuring = SubsonicRepository.nextRefreshEpoch()
        SubsonicRepository.finishOptimisticStar(mutation!!, succeeded = true)
        SubsonicRepository.commitStarredIfCurrent(gen, epochDuring, listOf(trackB))
        assertTrue(SubsonicRepository.isStarred(trackA))
        assertTrue(SubsonicRepository.isStarred(trackB))

        // A fresh refresh started after the toggle completed becomes authoritative and prunes the override.
        val epochAfter = SubsonicRepository.nextRefreshEpoch()
        SubsonicRepository.commitStarredIfCurrent(gen, epochAfter, listOf(trackA, trackB))
        assertTrue(SubsonicRepository.isStarred(trackA))
        assertTrue(SubsonicRepository.isStarred(trackB))

        // An older refresh arriving after a newer refresh committed is ignored.
        SubsonicRepository.commitStarredIfCurrent(gen, epochBefore, listOf(trackB))
        assertTrue(SubsonicRepository.isStarred(trackA))
        assertTrue(SubsonicRepository.isStarred(trackB))
    }

    @Test
    fun finishOptimisticStar_rollsBackFailureUnlessSuperseded() {
        val first = SubsonicRepository.beginOptimisticStar(trackA, "tr-a")!!
        assertTrue(SubsonicRepository.isStarred(trackA))
        SubsonicRepository.finishOptimisticStar(first, succeeded = false)
        assertFalse(SubsonicRepository.isStarred(trackA))

        // Superseding toggle prevents an older failing call from rolling back the newer intent.
        val m1 = SubsonicRepository.beginOptimisticStar(trackA, "tr-a")!!
        val m2 = SubsonicRepository.beginOptimisticStar(trackA, "tr-a")!!
        assertFalse(SubsonicRepository.isStarred(trackA))
        SubsonicRepository.finishOptimisticStar(m1, succeeded = false)
        assertFalse(SubsonicRepository.isStarred(trackA))
        SubsonicRepository.finishOptimisticStar(m2, succeeded = true)
        assertFalse(SubsonicRepository.isStarred(trackA))
    }
}
