package com.music.bitchord.rust

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReChordNativeSmokeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun rustCoreLoadsAndExecutesUniffiAndDirectByteBufferJni() {
        assertTrue("Expected host librechord_core to load", ReChordNative.isAvailable)
        val ver = ReChordNative.versionOrNull()
        assertNotNull(ver)
        assertTrue("Unexpected version: $ver", ver!!.startsWith("rechord-core/"))

        // UniFFI artist + genre splitter parity check (including unlisted generic bands)
        assertEquals(
            listOf("Tyler, The Creator", "Kali Uchis"),
            ReChordNative.splitArtistsList("Tyler, The Creator feat. Kali Uchis"),
        )
        assertEquals(
            listOf("Alex, The Astronaut", "KO/DA"),
            ReChordNative.splitArtistsList("Alex, The Astronaut; KO/DA"),
        )
        assertEquals(
            listOf("Lock, Stock & Barrel"),
            ReChordNative.splitArtistsList("Lock, Stock & Barrel"),
        )
        assertEquals(
            listOf("R&B/Soul", "Electronic"),
            ReChordNative.splitGenresList("R&B/Soul; Electronic"),
        )

        // UniFFI SQLite store check
        val dbFile = tmp.newFile("rechord_smoke.db")
        val store = ReChordNative.openStore(dbFile)
        assertNotNull(store)
        assertTrue(store!!.quickCheck())
        store.putKvBlob("smoke", "k1", 1, """{"ok":true}""")
        assertEquals("""{"ok":true}""", store.getKvBlob("smoke", "k1"))
        ReChordNative.trimMemory()

        // Raw JNI zero-copy DirectByteBuffer check
        val buf = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(floatArrayOf(0.5f, -0.25f, 1.0f, 0.0f))
        assertTrue(ReChordNative.applyGainDirectBuffer(buf, 4, 0.5f))
        val out = FloatArray(4)
        buf.asFloatBuffer().get(out)
        assertEquals(0.25f, out[0], 1e-6f)
        assertEquals(-0.125f, out[1], 1e-6f)
        assertEquals(0.5f, out[2], 1e-6f)
        assertEquals(0.0f, out[3], 1e-6f)
    }
}
