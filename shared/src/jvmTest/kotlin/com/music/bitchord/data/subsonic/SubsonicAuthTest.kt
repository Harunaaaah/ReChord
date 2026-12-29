package com.music.bitchord.data.subsonic

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.isYouTubeVideoId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubsonicAuthTest {

    @AfterTest
    fun tearDown() {
        SubsonicAuth.update(host = null, port = null, isHttps = true, username = null, password = null)
    }

    @Test
    fun computeAuthParams_matchesSubsonicSpecVector() {
        val params = SubsonicAuth.computeAuthParams(
            username = "joe",
            password = "sesame",
            salt = "c19b2d",
        )
        assertEquals("joe", params.username)
        assertEquals("c19b2d", params.salt)
        assertEquals("26719a1196d2a940705a59634eb18eab", params.token)
        assertEquals(SubsonicAuth.API_VERSION, params.apiVersion)
        assertEquals(SubsonicAuth.CLIENT_NAME, params.clientName)
    }

    @Test
    fun generateSalt_producesDistinct24CharHexValues() {
        val s1 = SubsonicAuth.generateSalt()
        val s2 = SubsonicAuth.generateSalt()
        assertEquals(24, s1.length)
        assertEquals(24, s2.length)
        assertTrue(s1.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(s1, s2)
    }

    @Test
    fun authParamsFor_enforcesExactSchemeHostAndPort() {
        SubsonicAuth.update(
            host = "navidrome.local",
            port = 4533,
            isHttps = true,
            username = "alice",
            password = "secret",
        )

        val match = SubsonicAuth.authParamsFor("NAVIDROME.LOCAL", 4533, requestIsHttps = true)
        assertNotNull(match)
        assertEquals("alice", match.username)
        assertEquals(SubsonicAuth.md5Hex("secret" + match.salt), match.token)

        assertNull(SubsonicAuth.authParamsFor("navidrome.local", 4533, requestIsHttps = false))
        assertNull(SubsonicAuth.authParamsFor("navidrome.local", 4534, requestIsHttps = true))
        assertNull(SubsonicAuth.authParamsFor("other.local", 4533, requestIsHttps = true))
        assertFalse(SubsonicAuth.shouldAuthorize("navidrome.local", 4533, requestIsHttps = false))
    }

    @Test
    fun update_rejectsInvalidPortOrBlankCredentials() {
        SubsonicAuth.update(host = "navidrome.local", port = 0, isHttps = true, username = "alice", password = "secret")
        assertFalse(SubsonicAuth.shouldAuthorize("navidrome.local", 0, requestIsHttps = true))

        SubsonicAuth.update(host = "navidrome.local", port = 4533, isHttps = true, username = "   ", password = "secret")
        assertFalse(SubsonicAuth.shouldAuthorize("navidrome.local", 4533, requestIsHttps = true))

        SubsonicAuth.update(host = "navidrome.local", port = 4533, isHttps = true, username = "alice", password = "")
        assertFalse(SubsonicAuth.shouldAuthorize("navidrome.local", 4533, requestIsHttps = true))
    }

    @Test
    fun song_isDirectFilePlaybackRecognizesSubsonicIdEvenWithoutLocalUri() {
        val song = Song(
            videoId = "subsonic:tr-42",
            title = "Test",
            artist = "Artist",
            thumbnailUrl = null,
            durationText = null,
        )
        assertTrue(song.isDirectFilePlayback)
        assertFalse(song.videoId.isYouTubeVideoId())
    }

    @Test
    fun isSameRestMount_rejectsCrossAppRedirectsOnSameOrigin() {
        assertTrue(SubsonicAuth.isSameRestMount("/music/rest/stream", "/music/rest/stream"))
        assertTrue(SubsonicAuth.isSameRestMount("/music/rest/getCoverArt", "/music/rest/other"))
        assertTrue(SubsonicAuth.isSameRestMount("/rest/stream", "/rest/stream"))
        assertFalse(SubsonicAuth.isSameRestMount("/music/rest/stream", "/otherapp/rest/stream"))
        assertFalse(SubsonicAuth.isSameRestMount("/music/rest/stream", "/rest/stream"))
        assertFalse(SubsonicAuth.isSameRestMount("/rest/stream", "/other/login"))
        assertTrue(SubsonicAuth.isSameRestMount("/rest/music/rest/stream", "/rest/music/rest/stream"))
        assertFalse(SubsonicAuth.isSameRestMount("/rest/music/rest/stream", "/rest/other/rest/stream"))
    }
}
