package com.music.bitchord

import com.music.bitchord.data.subsonic.SubsonicClient
import com.music.bitchord.data.subsonic.SubsonicConfig
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubsonicClientTest {

    @Test
    fun mapSong_populatesMetadataAndDirectPlayFlags() {
        val item = SubsonicClient.SubsonicSong(
            id = "track-99",
            title = "Blue in Green",
            artist = "Miles Davis",
            displayArtist = "Miles Davis, Bill Evans",
            albumArtist = "Miles Davis",
            album = "Kind of Blue",
            coverArt = "al-1",
            duration = 327,
            year = 1959,
            genres = listOf(
                SubsonicClient.SubsonicGenre("Jazz"),
                SubsonicClient.SubsonicGenre("Modal Jazz"),
            ),
            discNumber = 1,
            track = 3,
            suffix = "flac",
            size = 42_000_000L,
            samplingRate = 96_000,
            bitDepth = 24,
            channelCount = 2,
        )

        val song = SubsonicClient.mapSong("https://nd.example.com", item)!!
        assertEquals("subsonic:track-99", song.videoId)
        assertTrue(song.isDirectFilePlayback)
        assertEquals("Blue in Green", song.title)
        assertEquals("Miles Davis, Bill Evans", song.artist)
        assertEquals("Kind of Blue", song.albumName)
        assertEquals("5:27", song.durationText)
        assertEquals("FLAC", song.localFormat)
        assertEquals(96_000, song.localSampleRateHz)
        assertEquals(24, song.localBitsPerSample)
        assertEquals(2, song.localChannels)
        assertEquals(42_000_000L, song.localFileSizeBytes)
        assertEquals(1959, song.localYear)
        assertEquals("Jazz, Modal Jazz", song.localGenre)
        assertEquals(1, song.localDiscNumber)
        assertEquals(3, song.trackNumber)
        assertEquals(SubsonicConfig.BROWSE_ID, song.playbackSourceId)
        assertEquals("https://nd.example.com/rest/stream?id=track-99&format=raw", song.localUri)
        assertEquals("https://nd.example.com/rest/getCoverArt?id=al-1&size=1200", song.thumbnailUrl)
    }

    @Test
    fun mapSong_fallsBackToAlbumIdForCoverArtWhenCoverArtMissing() {
        val item = SubsonicClient.SubsonicSong(
            id = "track-2",
            title = "Fallback Cover",
            albumId = "alb-42",
        )
        val song = SubsonicClient.mapSong("https://nd.example.com", item)!!
        assertEquals("https://nd.example.com/rest/getCoverArt?id=alb-42&size=1200", song.thumbnailUrl)
    }

    @Test
    fun mapSong_handlesMissingOptionalFieldsAndSkipsBlankId() {
        val minimal = SubsonicClient.mapSong("http://192.168.1.5:4533", SubsonicClient.SubsonicSong(id = "min-1"))!!
        assertEquals("Untitled", minimal.title)
        assertEquals("Unknown Artist", minimal.artist)
        assertNull(minimal.durationText)
        assertNull(minimal.thumbnailUrl)
        assertEquals("http://192.168.1.5:4533/rest/stream?id=min-1&format=raw", minimal.localUri)

        assertNull(SubsonicClient.mapSong("https://nd.example.com", SubsonicClient.SubsonicSong(id = "")))
        assertNull(SubsonicClient.mapSong("https://nd.example.com", SubsonicClient.SubsonicSong(id = null)))
    }

    @Test
    fun ping_parsesOpenSubsonicAndRejectsInvalidCredentials() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val baseUrl = server.url("").toString().trimEnd('/')

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","serverVersion":"0.53.3","openSubsonic":true}}""",
                ),
            )
            val ok = SubsonicClient.ping(baseUrl, "alice", "secret").getOrThrow()
            assertEquals("navidrome", ok.serverType)
            assertEquals("0.53.3", ok.serverVersion)
            assertTrue(ok.openSubsonic)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"subsonic-response":{"status":"failed","version":"1.16.1","error":{"code":40,"message":"Wrong username or password"}}}""",
                ),
            )
            val failed = SubsonicClient.ping(baseUrl, "alice", "wrong")
            assertTrue(failed.exceptionOrNull() is SubsonicClient.SubsonicApiException)
            assertEquals(40, (failed.exceptionOrNull() as SubsonicClient.SubsonicApiException).code)
        }
    }

    @Test
    fun listAudioSongs_paginatesSearch3AndRetriesTransient503() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val baseUrl = server.url("").toString().trimEnd('/')
            val page1 = (0 until 500).joinToString(",") { """{"id":"s1-$it","title":"Track $it"}""" }
            val page2 = """{"id":"s2-0","title":"Final A"},{"id":"s2-1","title":"Final B"}"""

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","searchResult3":{"song":[$page1]}}}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","searchResult3":{"song":[$page2]}}}"""))

            val songs = SubsonicClient.listAudioSongs(baseUrl, "alice", "secret").getOrThrow()
            assertEquals(502, songs.size)
            assertEquals("Final B", songs.last().title)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun listAudioSongs_stopsImmediatelyWhenSearch3RepeatsSamePage() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val baseUrl = server.url("").toString().trimEnd('/')
            val repeatedPage = (0 until 500).joinToString(",") { """{"id":"dup-$it","title":"Track $it"}""" }

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","searchResult3":{"song":[$repeatedPage]}}}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","searchResult3":{"song":[$repeatedPage]}}}"""))

            val songs = SubsonicClient.listAudioSongs(baseUrl, "alice", "secret").getOrThrow()
            assertEquals(500, songs.size)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun listAudioSongs_fallsBackToAlbumList2WhenSearch3Empty() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val baseUrl = server.url("").toString().trimEnd('/')

            // Empty search3 response triggers fallback to getAlbumList2 + getAlbum.
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","searchResult3":{"song":[]}}}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","albumList2":{"album":[{"id":"alb-1","name":"Discovery","artist":"Daft Punk","coverArt":"al-1"}]}}}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok","album":{"id":"alb-1","name":"Discovery","song":[{"id":"t-1","title":"One More Time","duration":320,"suffix":"flac"}]}}}"""))

            val songs = SubsonicClient.listAudioSongs(baseUrl, "alice", "secret").getOrThrow()
            assertEquals(1, songs.size)
            assertEquals("One More Time", songs.first().title)
            assertEquals("Discovery", songs.first().albumName)
            assertEquals("Daft Punk", songs.first().artist)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun starredAndPlaylists_roundTripAgainstMockServer() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val baseUrl = server.url("").toString().trimEnd('/')

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"subsonic-response":{"status":"ok","starred2":{"song":[{"id":"fav-1","title":"Starred Track","artist":"Artist","coverArt":"al-9"}]}}}""",
                ),
            )
            val starred = SubsonicClient.getStarredSongs(baseUrl, "alice", "secret").getOrThrow()
            assertEquals(1, starred.size)
            assertEquals("subsonic:fav-1", starred.first().videoId)

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"subsonic-response":{"status":"ok"}}"""))
            assertTrue(SubsonicClient.setStarred(baseUrl, "alice", "secret", "fav-1", starred = true).isSuccess)
            val starReq = server.takeRequest() // getStarred2
            assertTrue(starReq.path!!.contains("/rest/getStarred2.view"))
            val mutateReq = server.takeRequest() // star.view
            assertTrue(mutateReq.path!!.contains("/rest/star.view"))
            assertTrue(mutateReq.path!!.contains("id=fav-1"))

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"subsonic-response":{"status":"ok","playlists":{"playlist":[{"id":"pl-1","name":"Road Trip","coverArt":"pl-cov-1"}]}}}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"subsonic-response":{"status":"ok","playlist":{"id":"pl-1","name":"Road Trip","entry":[{"id":"t-10","title":"Highway","artist":"Band"}]}}}""",
                ),
            )
            val playlists = SubsonicClient.listPlaylists(baseUrl, "alice", "secret").getOrThrow()
            assertEquals(1, playlists.size)
            assertEquals("Road Trip", playlists.first().name)
            assertEquals(1, playlists.first().songs.size)
            assertEquals("subsonic:t-10", playlists.first().songs.first().videoId)
            assertEquals("$baseUrl/rest/getCoverArt?id=pl-cov-1&size=1200", playlists.first().coverArtUrl)
        }
    }
}
