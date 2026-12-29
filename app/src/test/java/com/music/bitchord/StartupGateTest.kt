package com.music.bitchord

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.music.bitchord.data.StartupGate
import com.music.bitchord.data.canvas.CanvasCache
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.download.Downloads
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class StartupGateTest {

    @After
    fun tearDown() {
        CanvasCache.resetForTesting()
        SourceRegistry.resetStartupGateForTesting()
        Downloads.resetStartupGateForTesting()
    }

    @Test
    fun `unscheduled gate returns immediately without blocking unit tests`() {
        val gate = StartupGate(defaultTimeoutMs = 5_000L)
        val startNanos = System.nanoTime()
        assertTrue(gate.awaitReady())
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
        assertTrue("unscheduled gate should not wait (took ${elapsedMs}ms)", elapsedMs < 200)
        assertFalse(gate.isScheduled)
        assertFalse(gate.isReady)
    }

    @Test
    fun `scheduled gate blocks waiter until markReady runs`() {
        val gate = StartupGate(defaultTimeoutMs = 2_000L)
        gate.markScheduled()
        assertTrue(gate.isScheduled)
        assertFalse(gate.isReady)

        val waiterStarted = CountDownLatch(1)
        val waiterReleased = CountDownLatch(1)
        val result = AtomicBoolean(false)

        val worker = thread {
            waiterStarted.countDown()
            result.set(gate.awaitReady())
            waiterReleased.countDown()
        }

        assertTrue(waiterStarted.await(1, TimeUnit.SECONDS))
        assertFalse("waiter must stay blocked before markReady()", waiterReleased.await(50, TimeUnit.MILLISECONDS))

        gate.markReady()
        assertTrue(waiterReleased.await(1, TimeUnit.SECONDS))
        worker.join(1_000)
        assertTrue(result.get())
        assertTrue(gate.isReady)
    }

    @Test
    fun `markScheduled after markReady does not re-arm the gate`() {
        val gate = StartupGate(defaultTimeoutMs = 2_000L)
        gate.markReady()
        gate.markScheduled()
        assertTrue(gate.isReady)
        assertTrue(gate.awaitReady(50L))
    }

    @Test
    fun `scheduled gate returns false on bounded timeout without deadlocking`() {
        val gate = StartupGate(defaultTimeoutMs = 40L)
        gate.markScheduled()
        assertFalse(gate.awaitReady())
    }

    @OptIn(UnstableApi::class)
    @Test
    fun `CanvasCache dataSourceFactory falls back to upstream when uninitialized`() {
        CanvasCache.resetForTesting()
        val upstreamDs = object : DataSource {
            override fun addTransferListener(transferListener: TransferListener) = Unit
            override fun open(dataSpec: DataSpec): Long = 0L
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
            override fun getUri() = null
            override fun close() = Unit
        }
        val factory = CanvasCache.dataSourceFactory(DataSource.Factory { upstreamDs })
        assertSame(upstreamDs, factory.createDataSource())
    }

    @Test
    fun `SourceRegistry awaits scheduled startup before returning configs`() {
        val previous = SourceRegistry.configs.value
        try {
            SourceRegistry.resetStartupGateForTesting()
            SourceRegistry.configs.value = emptyList()
            SourceRegistry.markStartupScheduled()

            val expected = SourceConfig(id = "yt-test", kind = SourceKind.YOUTUBE, enabled = true)
            val callerReady = CountDownLatch(1)
            val callerDone = CountDownLatch(1)
            val observed = AtomicReference<SourceConfig?>(null)

            val reader = thread {
                callerReady.countDown()
                observed.set(SourceRegistry.config("yt-test"))
                callerDone.countDown()
            }

            assertTrue(callerReady.await(1, TimeUnit.SECONDS))
            assertFalse("config() must wait while startup init is in flight", callerDone.await(50, TimeUnit.MILLISECONDS))
            SourceRegistry.configs.value = listOf(expected)
            SourceRegistry.markStartupReadyForTesting()
            assertTrue(callerDone.await(1, TimeUnit.SECONDS))
            reader.join(1_000)
            assertEquals(expected, observed.get())
        } finally {
            SourceRegistry.configs.value = previous
            SourceRegistry.resetStartupGateForTesting()
        }
    }

    @Test
    fun `Downloads hasSavedId returns without blocking when startup was not scheduled`() {
        Downloads.resetStartupGateForTesting()
        val startNanos = System.nanoTime()
        assertFalse(Downloads.hasSavedId("nonexistent-video-id"))
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
        assertTrue("unscheduled Downloads.hasSavedId should not wait (${elapsedMs}ms)", elapsedMs < 200)
    }

    @Test
    fun `Downloads orphan reclaim stays fail-closed unless init completed cleanly`() {
        Downloads.resetStartupGateForTesting()
        assertFalse(
            "reclaim must never run when Downloads.init() did not complete cleanly",
            Downloads.canReclaimOrphans(),
        )
    }

    @Test
    fun `SourceRegistry writers fail closed when startup gate times out`() {
        val previous = SourceRegistry.configs.value
        val existing = SourceConfig(id = "existing-yt", kind = SourceKind.YOUTUBE, enabled = true)
        val extra = SourceConfig(id = "addon-1", kind = SourceKind.ADDON, baseUrl = "https://example.invalid")
        try {
            SourceRegistry.resetStartupGateForTesting()
            SourceRegistry.configs.value = listOf(existing)
            SourceRegistry.setStartupTimeoutForTesting(30L)
            SourceRegistry.markStartupScheduled()
            SourceRegistry.add(extra)
            assertEquals(
                "add() must not overwrite or mutate configs while startup init is still pending",
                listOf(existing),
                SourceRegistry.configs.value,
            )
        } finally {
            SourceRegistry.configs.value = previous
            SourceRegistry.resetStartupGateForTesting()
        }
    }
}
