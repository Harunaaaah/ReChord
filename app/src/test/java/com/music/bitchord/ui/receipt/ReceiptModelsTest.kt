package com.music.bitchord.ui.receipt

import android.media.AudioDeviceInfo
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.RankedEntry
import com.music.bitchord.data.stats.RankedSong
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.data.stats.ReplaySummary
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.output.AudioRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ReceiptModelsTest {

    private val fixedDate = LocalDate.of(2026, 12, 30)

    private fun sampleSummary(): ReplaySummary = ReplaySummary(
        period = ReplayPeriod.THIS_MONTH,
        label = "December 2026",
        totalMs = 5_400_000L,
        totalPlays = 24,
        songs = (1..12).map { i ->
            RankedSong(
                song = Song(
                    videoId = "v$i",
                    title = "Track $i",
                    artist = "Artist $i",
                    thumbnailUrl = null,
                ),
                ms = (13 - i) * 300_000L,
                plays = 13 - i,
            )
        },
        artists = listOf(
            RankedEntry("Nujabes", null, null, null, 3_600_000L, 18),
            RankedEntry("Lamp", null, null, null, 1_800_000L, 9),
        ),
        albums = listOf(
            RankedEntry("Modal Soul", "Nujabes", null, null, 3_600_000L, 18),
        ),
        genres = emptyList(),
        hourOfDay = List(24) { 0L },
        busiestDay = "2026-12-25",
        busiestDayMs = 1_200_000L,
        distinctSongs = 12,
        distinctArtists = 2,
        distinctAlbums = 1,
        since = "2026-01",
    )

    @Test
    fun `buildReplayReceipt caps at 10 tracks and formats listen time and plays`() {
        val timeReceipt = buildReplayReceipt(
            summary = sampleSummary(),
            holder = "Allan",
            kind = ReplayReceiptKind.TRACKS,
            metric = ReplayReceiptMetric.LISTEN_TIME,
            dacLabel = "FiiO KA17",
            today = fixedDate,
        )
        assertEquals(10, timeReceipt.rows.size)
        assertEquals(10, timeReceipt.totalItems)
        assertEquals("1h", timeReceipt.rows.first().amount)
        assertEquals("FiiO KA17", timeReceipt.dacLabel)
        assertEquals("ALLAN", timeReceipt.cardholder)
        assertEquals("TOTAL TIME", timeReceipt.totalLabel)

        val playsReceipt = buildReplayReceipt(
            summary = sampleSummary(),
            holder = "",
            kind = ReplayReceiptKind.ARTISTS,
            metric = ReplayReceiptMetric.PLAYS,
            dacLabel = null,
            today = fixedDate,
        )
        assertEquals(2, playsReceipt.rows.size)
        assertEquals("18x", playsReceipt.rows.first().amount)
        assertEquals("27x", playsReceipt.totalAmount)
        assertEquals("RECHORD LISTENER", playsReceipt.cardholder)
        assertNull(playsReceipt.dacLabel)
    }

    @Test
    fun `buildPlaylistReceipt parses durations sums runtime and caps at 20 rows`() {
        val songs = (1..25).map { i ->
            Song(
                videoId = "p$i",
                title = "Song $i",
                artist = "Band $i",
                thumbnailUrl = null,
                durationText = if (i == 2) null else "3:00",
            )
        }
        val receipt = buildPlaylistReceipt(
            title = "Late Night Drive",
            subtitle = "Curated",
            songs = songs,
            holder = "Allan",
            dacLabel = "iBasso DC07Pro",
            today = fixedDate,
        )
        assertEquals(20, receipt.rows.size)
        assertEquals(25, receipt.totalItems)
        assertEquals(5, receipt.omittedCount)
        assertEquals("3:00", receipt.rows[0].amount)
        assertEquals("--:--", receipt.rows[1].amount)
        // 24 tracks * 3:00 = 1:12:00
        assertEquals("1:12:00", receipt.totalAmount)
        assertEquals("iBasso DC07Pro", receipt.dacLabel)
    }

    @Test
    fun `resolveCurrentDacLabel prioritizes custom then live then idle USB then hidden`() {
        val idleSnapshot = AudioOutputStatus.Snapshot(deviceName = "System default")
        val liveSnapshot = AudioOutputStatus.Snapshot(deviceName = "Qudelix-5K")
        val outputs = listOf(
            AudioRouting.Device(1, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone Speaker", AudioRouting.Kind.PHONE, isActive = true),
            AudioRouting.Device(2, AudioDeviceInfo.TYPE_USB_DEVICE, "FiiO KA17", AudioRouting.Kind.USB, isActive = false),
        )

        // Hidden when toggle is off
        assertNull(resolveCurrentDacLabel(liveSnapshot, outputs, "Custom", showDac = false))

        // Custom override wins over live and outputs
        assertEquals("FiiO KA17 + Dusk", resolveCurrentDacLabel(liveSnapshot, outputs, " FiiO KA17 + Dusk ", showDac = true))

        // Live snapshot wins over idle outputs
        assertEquals("Qudelix-5K", resolveCurrentDacLabel(liveSnapshot, outputs, null, showDac = true))

        // Idle snapshot ("System default") falls back to connected USB DAC
        assertEquals("FiiO KA17", resolveCurrentDacLabel(idleSnapshot, outputs, null, showDac = true))
    }

    @Test
    fun `parseDurationSeconds handles mm_ss hh_mm_ss and invalid strings`() {
        assertEquals(222L, parseDurationSeconds("3:42"))
        assertEquals(3910L, parseDurationSeconds("1:05:10"))
        assertNull(parseDurationSeconds(null))
        assertNull(parseDurationSeconds(""))
        assertNull(parseDurationSeconds("abc"))
        assertNull(parseDurationSeconds("-1:20"))
    }

    @Test
    fun `buildReplayReceipt in PLAYS mode ranks by play count descending before capping`() {
        val summary = sampleSummary().copy(
            songs = listOf(
                RankedSong(Song("long", "Long Opus", "Composer", null), ms = 9_000_000L, plays = 3),
                RankedSong(Song("short", "Short Banger", "DJ", null), ms = 600_000L, plays = 40),
            ),
        )
        val playsReceipt = buildReplayReceipt(
            summary = summary,
            holder = "Allan",
            kind = ReplayReceiptKind.TRACKS,
            metric = ReplayReceiptMetric.PLAYS,
            dacLabel = null,
            today = fixedDate,
        )
        assertEquals("Short Banger", playsReceipt.rows[0].title)
        assertEquals("40x", playsReceipt.rows[0].amount)
        assertEquals("Long Opus", playsReceipt.rows[1].title)
        assertEquals("3x", playsReceipt.rows[1].amount)
    }

    @Test
    fun `sanitizeFileSlug strips path unsafe characters`() {
        assertEquals("lo-fi-study-2026", sanitizeFileSlug("Lo-Fi / Study: 2026"))
        assertEquals("receipt", sanitizeFileSlug("///:::"))
    }

    @Test
    fun `buildReplayReceipt respects custom 20-item limit for Story 9_16`() {
        val twentyFive = sampleSummary().copy(
            songs = (1..25).map { i ->
                RankedSong(Song("s$i", "Track $i", "Artist $i", null), ms = (26 - i) * 60_000L, plays = 26 - i)
            },
        )
        val storyReceipt = buildReplayReceipt(
            summary = twentyFive,
            holder = "Allan",
            kind = ReplayReceiptKind.TRACKS,
            metric = ReplayReceiptMetric.LISTEN_TIME,
            dacLabel = null,
            limit = PLAYLIST_RECEIPT_LIMIT,
            today = fixedDate,
        )
        assertEquals(20, storyReceipt.rows.size)
        assertEquals(20, storyReceipt.totalItems)
    }

    @Test
    fun `ReceiptReplayPeriod maps all ReplayPeriod values and daily receipt formats exact date`() {
        assertEquals(ReceiptReplayPeriod.THIS_WEEK, ReceiptReplayPeriod.from(ReplayPeriod.THIS_WEEK))
        assertEquals(ReceiptReplayPeriod.THIS_MONTH, ReceiptReplayPeriod.from(ReplayPeriod.THIS_MONTH))
        assertEquals(ReceiptReplayPeriod.THIS_YEAR, ReceiptReplayPeriod.from(ReplayPeriod.THIS_YEAR))
        assertEquals(ReceiptReplayPeriod.ALL_TIME, ReceiptReplayPeriod.from(ReplayPeriod.ALL_TIME))
        assertNull(ReceiptReplayPeriod.TODAY.replayPeriod)

        val dailySummary = sampleSummary().copy(
            period = ReplayPeriod.THIS_WEEK,
            label = "Dec 31, 2026",
        )
        val dailyReceipt = buildReplayReceipt(
            summary = dailySummary,
            holder = "Allan",
            kind = ReplayReceiptKind.TRACKS,
            metric = ReplayReceiptMetric.LISTEN_TIME,
            dacLabel = null,
            today = LocalDate.of(2026, 12, 31),
        )
        assertEquals("DEC 31, 2026 · TOP TRACKS", dailyReceipt.subtitle)
        assertEquals("replay-dec-31-2026", dailyReceipt.fileSlug)
    }
}
