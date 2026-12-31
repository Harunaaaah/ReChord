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

    @Test
    fun selectionCarriesFromOnePageToTheNext() {
        val state = DetailTrackSelectionState()
        val album = listOf(song("a"), song("b"), song("c"))
        val results = listOf(song("x"), song("b"), song("y"))

        state.start(album[2])
        state.toggle(album[1])
        // Asking to select on another page adds to what is already selected.
        state.start()
        state.toggle(results[2])
        state.toggle(results[0])

        assertEquals(listOf("c", "x", "b", "y"), state.selectedSongs(results).map { it.videoId })
        assertEquals(listOf("y", "x", "b", "c"), state.selectedSongs(album).map { it.videoId })
        assertEquals(listOf("c", "b", "y", "x"), state.selectedSongs(emptyList()).map { it.videoId })
    }

    @Test
    fun selectAllOnOnePageLeavesTheOtherPagesAlone() {
        val state = DetailTrackSelectionState()
        val page = listOf(song("a"), song("b"))
        state.start(song("elsewhere"))

        state.toggleSelectAll(page)
        assertEquals(listOf("elsewhere", "a", "b"), state.selectedSongs(page).map { it.videoId })

        state.toggleSelectAll(page)
        assertEquals(setOf("elsewhere"), state.selectedIds)
    }

    @Test
    fun finishingEndsTheSelectionOnlyWhenNothingElseIsSelected() {
        val state = DetailTrackSelectionState()
        val added = listOf(song("a"), song("b"))
        added.forEach(state::toggle)
        // Selected while the first two were still being added to a playlist.
        state.toggle(song("later"))

        state.finish(added)
        assertTrue(state.active)
        assertEquals(setOf("later"), state.selectedIds)

        state.finish(listOf(song("later")))
        assertFalse(state.active)
        assertTrue(state.selectedIds.isEmpty())
    }

    @Test
    fun deviceSongsSelectedWithoutTheirFileGetItFromTheLibrary() {
        val library = listOf(
            song("local:1").copy(localUri = "content://media/1"),
            song("dQw4w9WgXcQ").copy(localUri = "content://media/2"),
        )
        val selected = listOf(song("local:1"), song("dQw4w9WgXcQ"), song("local:gone"))

        val resolved = selected.withDeviceFiles(library)

        assertEquals(selected.map { it.videoId }, resolved.map { it.videoId })
        // An online song stays online even with a copy on the device.
        assertEquals(listOf("content://media/1", null, null), resolved.map { it.localUri })
    }
}
