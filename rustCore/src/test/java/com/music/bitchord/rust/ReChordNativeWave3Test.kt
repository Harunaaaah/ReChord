package com.music.bitchord.rust

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReChordNativeWave3Test {

    @Test
    fun groupsRustPureLogicMatchesLibraryRules() {
        assertTrue("Expected librechord_core host library to load", ReChordNative.ensureLoaded())
        assertEquals("Beyonce", ReChordNative.foldAccents("Beyoncé"))
        assertEquals("Motorhead", ReChordNative.foldAccents("Motörhead"))
        assertEquals("Various Artists", ReChordNative.normalizeAlbumArtist("V.A."))
        assertEquals("Various Artists", ReChordNative.normalizeAlbumArtist("va"))
        assertEquals("Daft Punk", ReChordNative.normalizeAlbumArtist("  Daft Punk  "))
        assertNull(ReChordNative.normalizeAlbumArtist("   "))
        assertEquals("random access memories", ReChordNative.normalizeAlbumTitle("  Random   Access\tMemories "))
        assertEquals(
            ReChordNative.normalizeAlbumTitle("ΟΔΟΣ"),
            ReChordNative.normalizeAlbumTitle("Οδος"),
        )
        assertNull(ReChordNative.normalizeAlbumTitle(" "))

        assertEquals(
            "/storage/emulated/0/Music",
            ReChordNative.deepestCommonDirectory(
                listOf("/storage/emulated/0/Music/Rock", "/storage/emulated/0/Music/Jazz"),
                "/storage/emulated/0",
            ),
        )
        assertEquals(
            listOf("/storage/emulated/0/Music/Rock", "/storage/emulated/0/Music/Jazz"),
            ReChordNative.immediateChildDirectories(
                "/storage/emulated/0/Music",
                listOf(
                    "/storage/emulated/0/Music/Rock/90s",
                    "/storage/emulated/0/Music/Rock/80s",
                    "/storage/emulated/0/Music/Jazz",
                ),
            ),
        )
        val labels = mapOf("/storage/1A2B-3C4D" to "SanDisk 512G")
        val crumbs = ReChordNative.buildDirectoryBreadcrumbs(
            dirPath = "/storage/emulated/0/Music/FLAC\\",
            volumeLabels = labels,
            externalFallback = "SD Card",
            internalLabel = "Internal Storage",
        )
        assertEquals(3, crumbs.size)
        assertEquals("/storage/emulated/0" to "Internal Storage", crumbs[0].path to crumbs[0].label)
        assertEquals("/storage/emulated/0/Music/FLAC" to "FLAC", crumbs[2].path to crumbs[2].label)
        assertEquals(
            "Music/FLAC",
            ReChordNative.formatReadableDirectoryPath("/storage/emulated/0/Music/FLAC", labels, "SD Card"),
        )
        assertEquals(
            "/storage/1A2B-3C4D",
            ReChordNative.resolveDirectoryVolumeRoot("/storage/1A2B-3C4D/Albums", labels, "SD Card"),
        )
        val ext = ReChordNative.resolveDirectoryExternalRoot("/storage/1A2B-3C4D/Albums", labels, "SD Card")
        assertEquals("/storage/1A2B-3C4D" to "SanDisk 512G", ext?.path to ext?.label)
        assertNull(ReChordNative.resolveDirectoryExternalRoot("/storage/emulated/0/Music", labels, "SD Card"))
    }
}
