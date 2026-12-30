package com.music.bitchord.playback.cache

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.playback.upgrade.QualityUpgradeController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class ChunkedDataSourceTest {

    @Test
    fun parseContentRangeExtractsStartEndAndTotalCaseInsensitively() {
        val parsed = parseContentRange(
            mapOf("content-range" to listOf("bytes 1048576-3145727/28500000")),
        )
        assertEquals(ContentRange(1_048_576L, 3_145_727L, 28_500_000L), parsed)

        assertNull(parseContentRange(mapOf("Content-Range" to listOf("bytes 0-100/*"))))
        assertNull(parseContentRange(emptyMap()))
    }

    @Test
    fun planCappedRangeActivatesChunkingForUnboundedCapped206() {
        val range = ContentRange(start = 1_048_576L, end = 3_145_727L, total = 28_500_000L)
        val plan = planCappedRange(
            position = 1_048_576L,
            requestedLength = C.LENGTH_UNSET.toLong(),
            contentRange = range,
            chunkBytes = 2L * 1024 * 1024,
        )
        assertNotNull(plan)
        assertEquals(28_500_000L - 1_048_576L, plan!!.bytesRemaining)
        assertEquals(2_097_152L, plan.chunkRemaining)
        assertEquals(2_097_152L, plan.rangeBytes)
    }

    @Test
    fun planCappedRangeActivatesChunkingForBoundedRequestRunningToEnd() {
        // Simulates CacheDataSource asking for [50_000, 250_000) after exo_len is known,
        // where OkHttpDataSource.open() returns dataSpec.length (200_000) even though
        // the proxy caps the 206 response to 64 KiB (end = 115_535).
        val range = ContentRange(start = 50_000L, end = 115_535L, total = 250_000L)
        val plan = planCappedRange(
            position = 50_000L,
            requestedLength = 200_000L,
            contentRange = range,
            chunkBytes = 2L * 1024 * 1024,
        )
        assertNotNull(plan)
        assertEquals(200_000L, plan!!.bytesRemaining)
        assertEquals(65_536L, plan.chunkRemaining)
        assertEquals(65_536L, plan.rangeBytes)
    }

    @Test
    fun planCappedRangeReturnsNullWhenFullRequestWasDeliveredOrNoContentRange() {
        val fullRange = ContentRange(start = 0L, end = 99_999L, total = 100_000L)
        assertNull(
            planCappedRange(
                position = 0L,
                requestedLength = C.LENGTH_UNSET.toLong(),
                contentRange = fullRange,
                chunkBytes = 2L * 1024 * 1024,
            ),
        )
        assertNull(
            planCappedRange(
                position = 0L,
                requestedLength = C.LENGTH_UNSET.toLong(),
                contentRange = null,
                chunkBytes = 2L * 1024 * 1024,
            ),
        )
    }

    @Test
    fun provenLoadFloorRejectsTruncated3MbLosslessFlacButAllowsNormalStreams() {
        val losslessFloor = QualityUpgradeController.provenLoadFloorBytes(
            bufferedPercentage = 100,
            durationMs = 188_000L,
            positionMs = 10_000L,
            isLossless = true,
        )
        assertTrue(
            "3 MB truncated 3-min lossless FLAC must be below proven floor ($losslessFloor)",
            3L * 1024 * 1024 < losslessFloor,
        )

        val compressedFloor = QualityUpgradeController.provenLoadFloorBytes(
            bufferedPercentage = 100,
            durationMs = 188_000L,
            positionMs = 10_000L,
            isLossless = false,
        )
        assertTrue(
            "Compressed stream floor must remain bounded at <= 1 MB",
            compressedFloor <= QualityUpgradeController.MIN_PROVEN_LOAD_BYTES,
        )
    }
}
