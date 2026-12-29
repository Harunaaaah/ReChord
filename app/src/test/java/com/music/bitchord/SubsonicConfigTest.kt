package com.music.bitchord

import com.music.bitchord.data.subsonic.SubsonicAuth
import com.music.bitchord.data.subsonic.SubsonicCoilAuth
import com.music.bitchord.data.subsonic.SubsonicConfig
import com.music.bitchord.data.subsonic.updateFromUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubsonicConfigTest {

    @After
    fun tearDown() {
        SubsonicAuth.update(host = null, port = null, isHttps = true, username = null, password = null)
    }

    @Test
    fun normalizeUrl_addsHttpsTrimsSlashesAndStripsAccidentalRestSuffix() {
        assertEquals("https://navidrome.example.com", SubsonicConfig.normalizeUrl("navidrome.example.com/"))
        assertEquals("https://navidrome.example.com", SubsonicConfig.normalizeUrl("https://navidrome.example.com/rest/"))
        assertEquals("http://192.168.1.5:4533", SubsonicConfig.normalizeUrl(" http://192.168.1.5:4533/// "))
        assertEquals("https://media.example.com/navidrome", SubsonicConfig.normalizeUrl("https://media.example.com/navidrome/rest"))
        assertEquals("", SubsonicConfig.normalizeUrl("   "))
    }

    @Test
    fun cleartextRefusal_blocksHttpWhenDisallowed() {
        assertNotNull(SubsonicConfig.cleartextRefusal("http://192.168.1.5:4533", cleartextAllowed = false))
        assertNull(SubsonicConfig.cleartextRefusal("http://192.168.1.5:4533", cleartextAllowed = true))
        assertNull(SubsonicConfig.cleartextRefusal("https://navidrome.example.com", cleartextAllowed = false))
    }

    @Test
    fun hostPortOf_usesDefaultPortsWhenOmitted() {
        assertEquals("navidrome.example.com" to 443, SubsonicConfig.hostPortOf("https://navidrome.example.com"))
        assertEquals("192.168.1.5" to 80, SubsonicConfig.hostPortOf("http://192.168.1.5"))
        assertEquals("192.168.1.5" to 4533, SubsonicConfig.hostPortOf("http://192.168.1.5:4533/music"))
        assertEquals("::1" to 4533, SubsonicConfig.hostPortOf("http://[::1]:4533"))
        assertNull(SubsonicConfig.hostPortOf("not a valid url"))
    }

    @Test
    fun subsonicAuth_matchesOfficialSubsonicMd5TokenVector() {
        // Official Subsonic API v1.13+ documentation test vector:
        // password="sesame", salt="c19b2d" -> md5("sesamec19b2d") = "26719a1196d2a940705a59634eb18eab"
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
    fun subsonicAuth_scopesBySchemeHostAndPort() {
        SubsonicAuth.updateFromUrl("https://nas.example.com:4533", username = "alice", password = "secret")
        assertTrue(SubsonicAuth.shouldAuthorize("nas.example.com", 4533, requestIsHttps = true))
        assertFalse(SubsonicAuth.shouldAuthorize("nas.example.com", 4533, requestIsHttps = false))
        assertFalse(SubsonicAuth.shouldAuthorize("nas.example.com", 4534, requestIsHttps = true))
        assertFalse(SubsonicAuth.shouldAuthorize("other.example.com", 4533, requestIsHttps = true))

        assertEquals("https://nas.example.com:4533/navidrome", SubsonicConfig.originOf("https://nas.example.com:4533/navidrome"))
        assertEquals("http://nas.example.com:4533/navidrome", SubsonicConfig.originOf("http://nas.example.com:4533/navidrome"))
        assertEquals("https://nas.example.com:4533", SubsonicConfig.originOf("https://nas.example.com:4533/"))

        SubsonicAuth.updateFromUrl("", username = null, password = null)
        assertFalse(SubsonicAuth.shouldAuthorize("nas.example.com", 4533, requestIsHttps = true))
    }

    @Test
    fun streamAndCoverUrls_neverContainCredentials() {
        val stream = SubsonicConfig.streamUrl("http://192.168.1.5:4533/", "song-123")
        assertEquals("http://192.168.1.5:4533/rest/stream?id=song-123&format=raw", stream)
        assertFalse(stream.contains("&u="))
        assertFalse(stream.contains("&t="))
        assertFalse(stream.contains("&s="))
        assertFalse(stream.contains("&p="))

        val cover = SubsonicConfig.coverArtUrl("https://nd.example.com", "al-1", maxSize = 600)
        assertEquals("https://nd.example.com/rest/getCoverArt?id=al-1&size=600", cover)
    }

    @Test
    fun coilAuth_attachesParamsOnlyForRestPathsOnSavedOrigin() {
        SubsonicAuth.updateFromUrl("https://nas.example.com:4533", username = "alice", password = "secret")

        val authorized = SubsonicCoilAuth.authorizeUrl("https://nas.example.com:4533/rest/getCoverArt?id=al-1&size=800")
        assertNotNull(authorized)
        assertTrue(authorized!!.contains("u=alice"))
        assertTrue(authorized.contains("t="))
        assertTrue(authorized.contains("s="))

        // Non-/rest/ path on the same reverse-proxy origin must not receive credentials.
        assertNull(SubsonicCoilAuth.authorizeUrl("https://nas.example.com:4533/other/image.jpg"))
        // Scheme downgrade must not receive credentials.
        assertNull(SubsonicCoilAuth.authorizeUrl("http://nas.example.com:4533/rest/getCoverArt?id=al-1"))
        // Different host must not receive credentials.
        assertNull(SubsonicCoilAuth.authorizeUrl("https://evil.example.com:4533/rest/getCoverArt?id=al-1"))
        // Already authenticated URL must not be rewritten.
        assertNull(SubsonicCoilAuth.authorizeUrl("https://nas.example.com:4533/rest/getCoverArt?id=al-1&t=existing"))

        // Reverse-proxy mount path isolation: sibling app with /rest/ must not receive credentials.
        SubsonicAuth.updateFromUrl("https://proxy.example.com/music", username = "alice", password = "secret")
        assertNotNull(SubsonicCoilAuth.authorizeUrl("https://proxy.example.com/music/rest/getCoverArt?id=al-1"))
        assertNull(SubsonicCoilAuth.authorizeUrl("https://proxy.example.com/otherapp/rest/getCoverArt?id=al-1"))
        assertNull(SubsonicCoilAuth.authorizeUrl("https://proxy.example.com/rest/getCoverArt?id=al-1"))
    }

    @Test
    fun matchesSavedOrigin_requiresExactSchemeHostAndPort() {
        assertTrue(SubsonicConfig.matchesSavedOrigin("https://nas.example.com:4533", "https://nas.example.com:4533"))
        assertTrue(SubsonicConfig.matchesSavedOrigin("https://nas.example.com", "https://nas.example.com:443"))
        assertTrue(SubsonicConfig.matchesSavedOrigin("https://proxy.example.com/music", "https://proxy.example.com:443/music"))
        assertFalse(SubsonicConfig.matchesSavedOrigin("https://proxy.example.com/otherapp", "https://proxy.example.com:443/music"))
        assertFalse(SubsonicConfig.matchesSavedOrigin("http://nas.example.com:4533", "https://nas.example.com:4533"))
        assertFalse(SubsonicConfig.matchesSavedOrigin("https://other.example.com:4533", "https://nas.example.com:4533"))
        assertFalse(SubsonicConfig.matchesSavedOrigin("https://nas.example.com:4533", null))
    }

    @Test
    fun formatDurationFromSeconds_handlesZeroNullAndHours() {
        assertNull(SubsonicConfig.formatDurationFromSeconds(null))
        assertNull(SubsonicConfig.formatDurationFromSeconds(0))
        assertEquals("3:05", SubsonicConfig.formatDurationFromSeconds(185))
        assertEquals("1:02:03", SubsonicConfig.formatDurationFromSeconds(3723))
    }
}
