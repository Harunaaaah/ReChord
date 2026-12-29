package com.music.bitchord.data.stats

import com.music.bitchord.data.local.LocalPlayHistory
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ListeningStatsClearTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun clearAllRemovesBucketsResetsSummaryAndBumpsChanges() = runBlocking {
        val dir = tempFolder.newFolder("listening_stats_clear")
        ListeningStats.initForTesting(dir)

        val beforeRevision = ListeningStats.changes.value
        val song = Song(
            videoId = "test-track-1",
            title = "Night Drive",
            artist = "Test Artist",
            thumbnailUrl = null,
            fromAutoplay = false,
            albumName = "Test Album",
            localUri = "content://media/external/audio/media/42",
            localPath = "/storage/emulated/0/Music/night_drive.flac",
        )
        ListeningStats.record(song, playedMs = 90_000L, countsAsPlay = true)
        val beforeClear = ListeningStats.summary(ReplayPeriod.ALL_TIME)
        assertTrue(beforeClear.totalMs >= 90_000L)
        assertTrue(ListeningStats.months().isNotEmpty())
        assertTrue(File(dir, "listening_test.db").isFile)
        assertTrue(ListeningStats.exportAll().isNotEmpty())

        // Create leftover legacy .json, .bak, and .tmp files to verify clearAll cleans them too.
        File(dir, "2026-01.json").writeText("{}")
        File(dir, "2026-01.json.bak").writeText("{}")
        File(dir, "2026-01.json.tmp").writeText("{}")

        ListeningRecorder.resetSession()
        ListeningStats.clearAll()

        assertEquals(beforeRevision + 1L, ListeningStats.changes.value)
        assertTrue(ListeningStats.months().isEmpty())
        assertTrue(ListeningStats.exportAll().isEmpty())
        assertTrue(dir.listFiles()?.none { it.name.endsWith(".json") || it.name.endsWith(".tmp") || it.name.endsWith(".bak") } == true)

        val afterClear = ListeningStats.summary(ReplayPeriod.ALL_TIME)
        assertTrue(afterClear.isEmpty)
        assertEquals(0L, afterClear.totalMs)
    }

    @Test
    fun rustReplayAggregationMergesOwnAndPeerWithOwnLocalPrecedence() = runBlocking {
        val dir = tempFolder.newFolder("listening_stats_peer_merge")
        ListeningStats.initForTesting(dir)
        val month = java.time.YearMonth.now().toString()
        val day = java.time.LocalDate.now().toString()
        val dayOfMonth = java.time.LocalDate.now().dayOfMonth

        val ownSong = Song(
            videoId = "content://media/external/audio/media/10",
            title = "Midnight City",
            artist = "M83 feat. Guest",
            thumbnailUrl = "own-art",
            fromAutoplay = false,
            albumName = "Hurry Up",
            albumId = "alb-own",
        )
        ListeningStats.record(ownSong, playedMs = 120_000L, countsAsPlay = true)

        val peerBucket = StoredBucket(
            month = month,
            tracks = listOf(
                TrackEntry(
                    id = "content://media/external/audio/media/999",
                    title = "midnight city",
                    artist = "m83 feat. guest",
                    album = "Hurry Up",
                    art = "peer-art",
                    ms = 45_000L,
                    plays = 1,
                    days = mutableMapOf(day to DayStats(45_000L, 1)),
                ),
            ),
            artists = listOf(
                NameEntry(
                    name = "M83",
                    ms = 45_000L,
                    plays = 1,
                    days = mutableMapOf(day to DayStats(45_000L, 1)),
                ),
            ),
            albums = listOf(
                NameEntry(
                    name = "Hurry Up",
                    sub = "M83 feat. Guest",
                    ms = 45_000L,
                    plays = 1,
                    days = mutableMapOf(day to DayStats(45_000L, 1)),
                ),
            ),
            days = mapOf(dayOfMonth to 45_000L),
        )
        PeerListening.putMonth(
            deviceId = "peer-tablet-1",
            name = "Tablet",
            updatedAt = 1_000L,
            month = month,
            bytes = BucketMath.canonicalBytes(peerBucket),
            md5 = "md5-1",
        )
        ListeningStats.peersChanged()

        val summary = ListeningStats.summary(ReplayPeriod.ALL_TIME)
        assertEquals(165_000L, summary.totalMs)
        assertEquals(2, summary.totalPlays)
        assertEquals(1, summary.songs.size)
        assertEquals("content://media/external/audio/media/10", summary.songs.single().song.videoId)
        assertEquals("own-art", summary.songs.single().song.thumbnailUrl)
        assertEquals("M83", summary.artists.single().title)
        assertEquals(165_000L, summary.artists.single().ms)
        assertEquals(1, summary.albums.size)
        assertEquals("alb-own", summary.albums.single().browseId)

        val yearData = ListeningStats.year(java.time.LocalDate.now().year)
        assertEquals(1, yearData.monthTops.size)
        assertEquals("content://media/external/audio/media/10", yearData.busiestDaySong?.videoId)
    }

    @Test
    fun localPlayHistoryClearResetsRecentAndCounts() {
        val localSong = Song(
            videoId = "local:1",
            title = "Lossless Track",
            artist = "Local Artist",
            thumbnailUrl = null,
            fromAutoplay = false,
            localUri = "content://media/external/audio/media/99",
            localPath = "/storage/emulated/0/Music/lossless.flac",
        )
        LocalPlayHistory.recordStart(localSong)
        LocalPlayHistory.recordCountedPlay(localSong)
        assertTrue(LocalPlayHistory.recentKeys.value.isNotEmpty())
        assertTrue(LocalPlayHistory.playCounts.value.isNotEmpty())

        LocalPlayHistory.clear()

        assertTrue(LocalPlayHistory.recentKeys.value.isEmpty())
        assertTrue(LocalPlayHistory.playCounts.value.isEmpty())
    }
}
