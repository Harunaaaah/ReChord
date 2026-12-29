package com.music.bitchord.ui.viewmodel

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TopPick
import com.music.bitchord.data.model.TopPickKind
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedTopPicksRefreshTest {

    private fun songPick(id: String, title: String, artist: String): TopPick {
        val song = Song(videoId = id, title = title, artist = artist, thumbnailUrl = null)
        return TopPick(
            kind = TopPickKind.RELATED_SONG,
            title = title,
            subtitle = artist,
            recommendations = listOf(song),
        )
    }

    @Test
    fun rebuildReplacesCappedCarouselWithFreshPicks() {
        val oldPicks = listOf(
            songPick("old1", "Old Song 1", "Old Artist 1"),
            songPick("old2", "Old Song 2", "Old Artist 2"),
            songPick("old3", "Old Song 3", "Old Artist 3"),
            songPick("old4", "Old Song 4", "Old Artist 4"),
            songPick("old5", "Old Song 5", "Old Artist 5"),
            songPick("old6", "Old Song 6", "Old Artist 6"),
            TopPick(kind = TopPickKind.PERSONAL_STATION, title = "Old Radio"),
            TopPick(kind = TopPickKind.DISCOVERY_STATION, title = "Old Discovery"),
            TopPick(kind = TopPickKind.MOOD, title = "Old Mood"),
        )
        val freshPicks = listOf(
            songPick("new1", "New Song 1", "New Artist 1"),
            songPick("new2", "New Song 2", "New Artist 2"),
            TopPick(kind = TopPickKind.PERSONAL_STATION, title = "Fresh Radio"),
            TopPick(kind = TopPickKind.DISCOVERY_STATION, title = "Fresh Discovery"),
            TopPick(kind = TopPickKind.MOOD, title = "Fresh Mood"),
        )

        val updated = resolveTopPicksUpdate(
            current = oldPicks,
            incoming = freshPicks,
            replaceExisting = true,
        )

        assertEquals(freshPicks, updated)
    }

    @Test
    fun rebuildPreservesContinueListeningCardWhenNotInIncoming() {
        val continueCard = TopPick(kind = TopPickKind.CONTINUE_LISTENING, title = "Resume")
        val oldStation = TopPick(kind = TopPickKind.DISCOVERY_STATION, title = "Old Discovery")
        val freshStation = TopPick(kind = TopPickKind.DISCOVERY_STATION, title = "Fresh Discovery")

        val updated = resolveTopPicksUpdate(
            current = listOf(continueCard, oldStation),
            incoming = listOf(freshStation),
            replaceExisting = true,
        )

        assertEquals(listOf(continueCard, freshStation), updated)
    }

    @Test
    fun emptyIncomingKeepsCurrentPicksIntactOffline() {
        val current = listOf(
            songPick("keep1", "Keep Song", "Keep Artist"),
            TopPick(kind = TopPickKind.DISCOVERY_STATION, title = "Keep Discovery"),
        )

        val updated = resolveTopPicksUpdate(
            current = current,
            incoming = emptyList(),
            replaceExisting = true,
        )

        assertEquals(current, updated)
    }

    @Test
    fun incrementalColdStartKeepsExistingOrderAndAppendsNewCards() {
        val first = songPick("s1", "Song 1", "Artist 1")
        val second = songPick("s2", "Song 2", "Artist 2")

        val updated = resolveTopPicksUpdate(
            current = listOf(first),
            incoming = listOf(second),
            replaceExisting = false,
        )

        assertEquals(listOf(first, second), updated)
    }
}
