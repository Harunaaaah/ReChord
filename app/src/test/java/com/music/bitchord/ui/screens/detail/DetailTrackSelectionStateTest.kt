package com.music.bitchord.ui.screens.detail

import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailTrackSelectionStateTest {

    private fun song(id: String, title: String = "Track $id") = Song(
        videoId = id,
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        fromAutoplay = false,
    )

    @Test
    fun startEmptyAndWithInitialSong() {
        val state = DetailTrackSelectionState()
        assertFalse(state.active)
        assertTrue(state.selectedIds.isEmpty())

        state.start()
        assertTrue(state.active)
        assertTrue(state.selectedIds.isEmpty())

        state.clear()
        assertFalse(state.active)

        val first = song("a")
        state.start(first)
        assertTrue(state.active)
        assertEquals(setOf("a"), state.selectedIds)
    }

    @Test
    fun toggleAddsAndRemovesWithoutExitingSelectionMode() {
        val state = DetailTrackSelectionState()
        val a = song("a")
        val b = song("b")

        state.start(a)
        state.toggle(b)
        assertEquals(setOf("a", "b"), state.selectedIds)

        state.toggle(a)
        assertEquals(setOf("b"), state.selectedIds)
        assertTrue(state.active)

        state.toggle(b)
        assertTrue(state.selectedIds.isEmpty())
        assertTrue(state.active)
    }

    @Test
    fun toggleSelectAllSelectsAndDeselectsVisibleList() {
        val state = DetailTrackSelectionState()
        val songs = listOf(song("a"), song("b"), song("c"))

        state.toggleSelectAll(songs)
        assertTrue(state.active)
        assertTrue(state.isAllSelected(songs))
        assertEquals(listOf("a", "b", "c"), state.selectedSongs(songs).map { it.videoId })

        // Tapping again deselects all visible tracks
        state.toggleSelectAll(songs)
        assertFalse(state.isAllSelected(songs))
        assertTrue(state.selectedIds.isEmpty())
        assertTrue(state.active)
    }

    @Test
    fun toggleSelectAllOnFilteredListOnlyAffectsVisibleSubset() {
        val state = DetailTrackSelectionState()
        val all = listOf(song("a"), song("b"), song("c"))
        val filtered = listOf(song("b"), song("c"))

        state.start(all[0])
        state.toggleSelectAll(filtered)
        assertEquals(setOf("a", "b", "c"), state.selectedIds)
        assertTrue(state.isAllSelected(filtered))

        // Deselecting filtered subset preserves "a"
        state.toggleSelectAll(filtered)
        assertEquals(setOf("a"), state.selectedIds)
        assertFalse(state.isAllSelected(filtered))
    }

    @Test
    fun selectedSongsDeduplicatesDuplicateVideoIdsAndPreservesOrder() {
        val state = DetailTrackSelectionState()
        val songs = listOf(song("a", "A1"), song("b", "B"), song("a", "A2"))

        state.toggleSelectAll(songs)
        val selected = state.selectedSongs(songs)
        assertEquals(listOf("A1", "B"), selected.map { it.title })
    }

    @Test
    fun clearResetsActiveAndSelection() {
        val state = DetailTrackSelectionState()
        state.start(song("a"))
        state.clear()
        assertFalse(state.active)
        assertTrue(state.selectedIds.isEmpty())
    }
}
