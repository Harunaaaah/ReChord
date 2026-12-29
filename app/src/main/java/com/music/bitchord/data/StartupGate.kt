package com.music.bitchord.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates asynchronous startup initialization without blocking
 * `Application.onCreate()` or stalling isolated unit tests that never invoke `init()`.
 *
 * Call [markScheduled] synchronously on the main thread before launching the background
 * init worker, and [markReady] in a `finally` block when initialization completes.
 * Readers call [awaitReady]; if [markScheduled] was never called (unit tests) or
 * [markReady] has already run, [awaitReady] returns immediately with zero contention.
 */
internal class StartupGate(private val defaultTimeoutMs: Long = 5_000L) {
    private val scheduled = AtomicBoolean(false)
    @Volatile
    private var ready = false
    @Volatile
    private var latch = CountDownLatch(1)
    @Volatile
    private var timeoutMs = defaultTimeoutMs

    val isScheduled: Boolean
        get() = scheduled.get()

    val isReady: Boolean
        get() = ready

    /** Marks async initialization as in-flight unless [markReady] already ran. */
    fun markScheduled() {
        if (ready) return
        scheduled.set(true)
    }

    /** Marks initialization complete and wakes all waiters. */
    fun markReady() {
        ready = true
        latch.countDown()
    }

    /**
     * Waits up to [timeoutMs] if async initialization was scheduled and has not finished yet.
     *
     * Returns `true` if initialization was never scheduled, already finished, or finished
     * before [timeoutMs]; returns `false` only on timeout or thread interruption.
     */
    fun awaitReady(timeoutMs: Long = this.timeoutMs): Boolean {
        if (!scheduled.get() || ready) return true
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ready
        }
    }

    /** Overrides the wait timeout for deterministic timeout unit tests. */
    internal fun setTimeoutForTesting(ms: Long) {
        timeoutMs = ms
    }

    /** Resets the gate between isolated unit tests, releasing any stray waiter first. */
    internal fun resetForTesting() {
        val oldLatch = latch
        scheduled.set(false)
        ready = false
        timeoutMs = defaultTimeoutMs
        latch = CountDownLatch(1)
        oldLatch.countDown()
    }
}
