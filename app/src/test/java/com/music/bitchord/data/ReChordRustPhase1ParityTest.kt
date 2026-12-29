package com.music.bitchord.data

import com.music.bitchord.data.model.EntityType
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.SearchHistory
import com.music.bitchord.rust.ReChordNative
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uniffi.rechord_core.FfiLocalIndexMeta
import uniffi.rechord_core.FfiLocalTrackRecord
import uniffi.rechord_core.FfiTrackSortOrder
import com.music.bitchord.data.local.FastAudioTagReader
import com.music.bitchord.data.local.LocalArtistSplitter
import com.music.bitchord.data.local.LocalDuplicateDetector
import com.music.bitchord.data.local.LocalGenreSplitter
import com.music.bitchord.data.playlists.PlaylistFileParser

class ReChordRustPhase1ParityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun rustCoreIsActiveInAppUnitTests() {
        assertTrue("Expected librechord_core host library to load in :app unit tests", ReChordNative.isAvailable)
        assertTrue(ReChordNative.versionOrNull()?.startsWith("rechord-core/") == true)
    }

    @Test
    fun rustSqliteMigrationAndFtsSearchWorkEndToEnd() {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        val likedDir = File(filesDir, "liked_order").apply { mkdirs() }
        val legacyLiked = File(likedDir, "user1.json")
        legacyLiked.writeText("""{"schema":1,"videoIds":["v1","v2","v3"]}""")

        val dbFile = File(filesDir, "rechord.db")
        val report = ReChordNative.migrateLegacyJson(dbFile, filesDir, cacheDir)
        assertNotNull(report)
        assertEquals(1u, report!!.migratedFiles)
        assertFalse("Legacy JSON should be backed up to .bak", legacyLiked.exists())
        assertTrue("Legacy JSON backup must be preserved", File(likedDir, "user1.json.bak").exists())

        val store = ReChordNative.openStore(dbFile)
        assertNotNull(store)
        assertTrue(store!!.quickCheck())
        assertTrue(store.getKvBlob("liked_order", "user1")?.contains("v3") == true)

        val meta = FfiLocalIndexMeta(
            sourceKey = "all",
            mediaStoreSignature = "sig-1",
            cueSignature = "",
            cueExpansionJson = null,
            updatedAtMs = 1_000L,
        )
        val tracks = listOf(
            FfiLocalTrackRecord(
                stableKey = "t1",
                sourceKey = "all",
                title = "夜に駆ける",
                artist = "YOASOBI",
                album = "THE BOOK",
                albumArtist = "YOASOBI",
                genre = "J-Pop",
                year = 2021,
                releaseDateKey = 20210106,
                durationMs = 261_000L,
                sampleRateHz = 96_000,
                bitsPerSample = 24,
                dateAddedSec = 100L,
                lastModifiedMs = 100_000L,
                sizeBytes = 55_000_000L,
                folderPath = "/Music/JPOP",
                coverSignature = "",
                artworkRevision = 1,
                tagSchemaVersion = 9,
                songJson = """{"videoId":"t1","title":"夜に駆ける","artist":"YOASOBI"}""",
            ),
            FfiLocalTrackRecord(
                stableKey = "t2",
                sourceKey = "all",
                title = "Around the World",
                artist = "Daft Punk",
                album = "Homework",
                albumArtist = "Daft Punk",
                genre = "Electronic",
                year = 1997,
                releaseDateKey = 19970120,
                durationMs = 429_000L,
                sampleRateHz = 44_100,
                bitsPerSample = 16,
                dateAddedSec = 200L,
                lastModifiedMs = 200_000L,
                sizeBytes = 42_000_000L,
                folderPath = "/Music/Electro",
                coverSignature = "",
                artworkRevision = 1,
                tagSchemaVersion = 9,
                songJson = """{"videoId":"t2","title":"Around the World","artist":"Daft Punk"}""",
            ),
        )
        store.replaceLocalLibrary(meta, tracks, emptyList())
        assertEquals(2L, store.countLocalTracks("all"))
        assertEquals(2L, store.countAllLocalTracks())
        val loadedLib = store.loadLocalLibrary()
        assertNotNull(loadedLib)
        assertEquals("all", loadedLib!!.meta.sourceKey)
        assertEquals(2, loadedLib.tracks.size)
        assertEquals(1, store.searchLocalTracksFts("all", "daft", 10).size)
        assertEquals(1, store.searchLocalTracksFts("all", "YOASOBI", 10).size)
        val page = store.queryLocalTracksPage("all", FfiTrackSortOrder.TITLE_ASC, 1, 0)
        assertEquals(1, page.size)
        assertTrue(page[0].contains("Around the World"))
        ReChordNative.trimMemory()
    }

    @Test
    fun rustBridgesHandleUtf16RepairCueParsingAndDirectBufferJni() {
        assertEquals("Nina", FastAudioTagReader.repairByteSwappedUtf16Ascii("\u4E00\u6900\u6E00\u6100"))
        assertEquals("宇多田ヒカル", FastAudioTagReader.repairByteSwappedUtf16Ascii("宇多田ヒカル"))
        assertTrue(FastAudioTagReader.isHiResAudio("flac", 96_000, 24))
        assertFalse(FastAudioTagReader.isHiResAudio("mp3", 48_000, 24))

        val parsed = PlaylistFileParser.parse(
            "#EXTM3U\n#PLAYLIST:Test\n#EXTINF:200,M83 - Midnight City\ntrack.flac\n",
            "test.m3u8",
        )
        assertEquals("Test", parsed.title)
        assertEquals(1, parsed.entries.size)
        assertEquals("M83", parsed.entries[0].artist)

        val buf = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(floatArrayOf(0.8f, -0.4f))
        assertFalse(ReChordNative.applyGainDirectBuffer(buf.asReadOnlyBuffer(), 2, 0.5f))
        assertTrue(ReChordNative.applyGainDirectBuffer(buf, 2, 0.5f))
        val out = FloatArray(2)
        buf.asFloatBuffer().get(out)
        assertEquals(0.4f, out[0], 1e-6f)
        assertEquals(-0.2f, out[1], 1e-6f)
    }

    @Test
    fun duplicateDetectorAndSplittersExecuteViaRust() {
        assertEquals(
            listOf("Tyler, The Creator", "Kali Uchis"),
            LocalArtistSplitter.split("Tyler, The Creator feat. Kali Uchis"),
        )
        assertEquals(
            listOf("R&B/Soul", "Hip-Hop/Rap"),
            LocalGenreSplitter.split("R&B/Soul; Hip-Hop/Rap"),
        )
        val flac = Song(
            videoId = "u1",
            title = "Midnight City",
            artist = "M83",
            thumbnailUrl = null,
            durationText = "4:03",
            localUri = "content://media/1",
            localPath = "/Music/a.flac",
            localFormat = "flac",
            localBitsPerSample = 24,
            localSampleRateHz = 96_000,
            localFileSizeBytes = 40_000_000L,
        )
        val mp3 = Song(
            videoId = "u2",
            title = "Midnight City",
            artist = "M83",
            thumbnailUrl = null,
            durationText = "4:03",
            localUri = "content://media/2",
            localPath = "/Music/a.mp3",
            localFormat = "mp3",
            localFileSizeBytes = 9_000_000L,
        )
        val groups = LocalDuplicateDetector.findDuplicates(listOf(mp3, flac))
        assertEquals(1, groups.size)
        assertEquals(flac, groups[0].recommendedKeep)
        assertEquals("FLAC \u00B7 24-bit / 96 kHz", LocalDuplicateDetector.formatSpecsLabel(flac))
        assertEquals("2024-05-17", FastAudioTagReader.parseReleaseDate("20240517"))

        // Verify in-memory SQLite store separates play start vs counted play cleanly.
        val memStore = ReChordNative.openInMemoryStore()
        try {
            memStore.recordLocalPlayStart("track:a", 1_000L)
            memStore.recordLocalPlayStart("track:b", 2_000L)
            memStore.recordLocalCountedPlay("track:a")
            memStore.recordLocalCountedPlay("track:a")
            assertEquals(listOf("track:b", "track:a"), memStore.recentLocalPlays(10).map { it.trackKey })
            val most = memStore.mostPlayedLocal(10)
            assertEquals(1, most.size)
            assertEquals("track:a", most[0].trackKey)
            assertEquals(2L, most[0].playCount)
        } finally {
            memStore.close()
        }
    }

    @Test
    fun searchHistoryReplaysPreLoadRecordWithoutErasingDiskHistory() = runBlocking {
        val memStore = ReChordNative.openInMemoryStore()
        try {
            memStore.putKvBlob(
                "search_history",
                "recent",
                1,
                """[{"id":"q:existing","title":"Existing Query","subtitle":"","artworkUrl":null,"entityType":"TRACK"}]""",
            )
            val entered = CountDownLatch(1)
            val gate = CountDownLatch(1)
            val job = SearchHistory.initForTesting(memStore) {
                entered.countDown()
                gate.await(3, TimeUnit.SECONDS)
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            SearchHistory.record(
                SearchHistoryEntity(
                    id = "q:early",
                    title = "Early Search",
                    subtitle = "",
                    artworkUrl = null,
                    entityType = EntityType.TRACK,
                ),
            )
            gate.countDown()
            job.join()
            // Wait up to 5s for the post-replay persist coroutine on the single-lane IO dispatcher.
            var persisted = ""
            for (i in 0 until 500) {
                persisted = memStore.getKvBlob("search_history", "recent").orEmpty()
                if ("q:early" in persisted && "q:existing" in persisted) break
                Thread.sleep(10)
            }
            assertEquals(listOf("q:early", "q:existing"), SearchHistory.recent.value.map { it.id })
            assertTrue(
                "Expected both early and existing queries persisted in SQLite",
                "q:early" in persisted && "q:existing" in persisted,
            )
        } finally {
            SearchHistory.clearTestStore()
            memStore.close()
        }
    }
}
