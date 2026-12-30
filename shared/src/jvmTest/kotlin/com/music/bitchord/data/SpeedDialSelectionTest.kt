package com.music.bitchord.data

import com.music.bitchord.data.model.HomeSections
import com.music.bitchord.data.model.PinnedSpeedDialTrack
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.selectSpeedDialSongs
import com.music.bitchord.data.model.toPinnedSpeedDialTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeedDialSelectionTest {

    private fun song(id: String, title: String = "Song $id", artist: String = "Artist $id", localUri: String? = null) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, localUri = localUri)

    @Test
    fun pinsAppearFirstInOrderAndRetainSnapshotEvenWhenAbsentFromCatalog() {
        val top = listOf(song("a"), song("b"), song("c"), song("d"))
        val recents = listOf(song("b_dup", title = "Song b", artist = "Artist b"), song("e"))
        val local = listOf(song("smb:Artist, The/track.flac", title = "Comma Track", artist = "Artist, The", localUri = "file:///loc1"))
        val archivedPin = PinnedSpeedDialTrack(videoId = "archived", title = "Archived Pin", artist = "Restored Artist")

        val selected = selectSpeedDialSongs(
            pinned = listOf(
                song("e").toPinnedSpeedDialTrack(),
                song("c").toPinnedSpeedDialTrack(),
                archivedPin,
                local.first().toPinnedSpeedDialTrack(),
            ),
            topPlayed = top,
            recentSongs = recents,
            localSongs = local,
            limit = 9,
        )
        assertEquals(
            listOf("e", "c", "archived", "smb:Artist, The/track.flac", "a", "b", "d"),
            selected.map { it.videoId },
        )
    }

    @Test
    fun localOnlyFiltersOutOnlineTracksAndRespectsLimit() {
        val mixed = (1..12).map { i ->
            song("s$i", localUri = if (i % 2 == 0) "file:///s$i" else null)
        }
        val selected = selectSpeedDialSongs(
            pinned = listOf(song("s1").toPinnedSpeedDialTrack(), song("s4", localUri = "file:///s4").toPinnedSpeedDialTrack()),
            topPlayed = mixed,
            localOnly = true,
            limit = 4,
        )
        assertEquals(listOf("s4", "s2", "s6", "s8"), selected.map { it.videoId })
    }

    @Test
    fun mixedOnlineAndLocalPinsRemainVisibleWhenReturningOnline() {
        val onlinePins = (1..9).map { song("yt_$it").toPinnedSpeedDialTrack() }
        val localPins = (1..9).map { song("loc_$it", localUri = "file:///loc_$it").toPinnedSpeedDialTrack() }
        val allMixedPins = onlinePins + localPins

        val localView = selectSpeedDialSongs(
            pinned = allMixedPins,
            topPlayed = emptyList(),
            localOnly = true,
            limit = 9,
        )
        assertEquals(9, localView.size)
        assertTrue(localView.all { it.videoId.startsWith("loc_") })

        val onlineView = selectSpeedDialSongs(
            pinned = allMixedPins,
            topPlayed = listOf(song("extra_top")),
            localOnly = false,
            limit = 9,
        )
        assertEquals(18, onlineView.size)
        assertTrue(onlineView.none { it.videoId == "extra_top" })
    }

    @Test
    fun flowAndSpeedDialHomeSectionsAreVisibleByDefaultAndToggleable() {
        assertTrue(HomeSections.FLOW in HomeSections.shelves)
        assertTrue(HomeSections.SPEED_DIAL in HomeSections.shelves)
        assertTrue(HomeSections.visible(HomeSections.FLOW, emptyMap()))
        assertTrue(HomeSections.visible(HomeSections.SPEED_DIAL, emptyMap()))
        assertFalse(HomeSections.visible(HomeSections.FLOW, mapOf(HomeSections.FLOW to false)))
        assertFalse(HomeSections.visible(HomeSections.SPEED_DIAL, mapOf(HomeSections.SPEED_DIAL to false)))
    }
}
