package com.music.bitchord.playback.smart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalysisStoreTest {

    private class MemoryBacking : AnalysisStore.Backing {
        val entries = LinkedHashMap<String, String>()
        val deletedKeys = mutableListOf<String>()
        var pruneCalls = 0
        var lastPruneLimit = -1
        var failNextRead = false

        override fun read(key: String): String? {
            if (failNextRead) {
                failNextRead = false
                error("transient sqlite read error")
            }
            return entries[key]
        }

        override fun write(key: String, payload: String) {
            entries[key] = payload
        }

        override fun delete(key: String) {
            deletedKeys += key
            entries.remove(key)
        }

        override fun pruneToMaxEntries(maxEntries: Int) {
            pruneCalls++
            lastPruneLimit = maxEntries
        }
    }

    private fun usableAnalysis(trackId: String, bpm: Double = 124.5) = TrackAnalysis(
        status = TrackAnalysis.STATUS_READY,
        trackId = trackId,
        duration = 210.0,
        bpm = bpm,
        beatInterval = 60.0 / bpm,
        beatConfidence = 0.92,
        key = "Am",
    )

    @Test
    fun backingRoundTripPreservesKeyFormatAndDelegatesPrune() {
        val backing = MemoryBacking()
        val store = AnalysisStore(backing)
        val trackId = "dQw4w9WgXcQ"
        val expectedKey = "${trackId.hashCode().toUInt()}_${trackId.length}"

        store.save(trackId, usableAnalysis(trackId))

        assertTrue(backing.entries.containsKey(expectedKey))
        assertEquals(1, backing.pruneCalls)
        assertEquals(2_000, backing.lastPruneLimit)

        val restored = store.load(trackId)
        assertNotNull(restored)
        assertEquals(124.5, restored.bpm)
        assertEquals("Am", restored.key)
    }

    @Test
    fun transientReadFailureDoesNotDeleteEntryOrPoisonMissCache() {
        val backing = MemoryBacking()
        val store = AnalysisStore(backing)
        val trackId = "track-transient"
        store.save(trackId, usableAnalysis(trackId, bpm = 118.0))

        backing.failNextRead = true
        assertNull(store.load(trackId))
        assertTrue(backing.deletedKeys.isEmpty())

        val recovered = store.load(trackId)
        assertNotNull(recovered)
        assertEquals(118.0, recovered.bpm)
    }

    @Test
    fun unavailableStoreOnFirstReadDoesNotPoisonMissCache() {
        val backing = MemoryBacking()
        val store = AnalysisStore(backing)
        val trackId = "track-unavail-first"
        val key = "${trackId.hashCode().toUInt()}_${trackId.length}"
        store.save(trackId, usableAnalysis(trackId, bpm = 128.0))
        // Simulate a fresh AnalysisStore instance whose backing throws before becoming ready.
        val freshStore = AnalysisStore(backing)
        backing.failNextRead = true
        assertNull(freshStore.load(trackId))
        assertTrue(backing.entries.containsKey(key))

        val restored = freshStore.load(trackId)
        assertNotNull(restored)
        assertEquals(128.0, restored.bpm)
    }

    @Test
    fun corruptAndOutdatedSchemaEntriesAreDeleted() {
        val backing = MemoryBacking()
        val store = AnalysisStore(backing)
        val corruptId = "track-corrupt"
        val oldSchemaId = "track-old-schema"
        val corruptKey = "${corruptId.hashCode().toUInt()}_${corruptId.length}"
        val oldSchemaKey = "${oldSchemaId.hashCode().toUInt()}_${oldSchemaId.length}"

        backing.entries[corruptKey] = "{not-valid-json"
        backing.entries[oldSchemaKey] = """{"version":2,"bpm":120.0}"""

        assertNull(store.load(corruptId))
        assertNull(store.load(oldSchemaId))
        assertEquals(listOf(corruptKey, oldSchemaKey), backing.deletedKeys)
        assertTrue(backing.entries.isEmpty())
    }
}
