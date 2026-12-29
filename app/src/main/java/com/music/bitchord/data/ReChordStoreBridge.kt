package com.music.bitchord.data

import android.content.Context
import android.os.Looper
import com.music.bitchord.rust.ReChordNative
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uniffi.rechord_core.StoreHandle

/**
 * Single owner for opening ReChord's unified Rust SQLite store (`rechord.db`)
 * and running the one-time non-destructive legacy JSON migration off the main thread.
 */
internal object ReChordStoreBridge {
    private const val DB_FILE_NAME = "rechord.db"
    private val migrationScheduled = AtomicBoolean(false)
    @Volatile private var migrationDone = false
    private val migrationLatch = CountDownLatch(1)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun dbFile(context: Context): File =
        File(context.applicationContext.filesDir, DB_FILE_NAME)

    /** True if no background migration is in flight (never started or already finished). */
    fun isMigrationSettled(): Boolean = !migrationScheduled.get() || migrationDone

    /**
     * Waits briefly off the main thread when one-time legacy migration is currently running
     * so concurrent cold-start reads never race with legacy `.json -> .json.bak` renames.
     */
    fun awaitMigrationOffMainThread(timeoutMs: Long = 3_000L) {
        if (isMigrationSettled()) return
        val isMain = runCatching { Looper.getMainLooper()?.thread == Thread.currentThread() }.getOrDefault(false)
        if (isMain) return
        runCatching { migrationLatch.await(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    /** Returns the open SQLite [StoreHandle], or `null` in isolated JVM tests without `filesDir`/native lib. */
    fun store(context: Context): StoreHandle? {
        val filesDir = runCatching { context.applicationContext?.filesDir ?: context.filesDir }.getOrNull()
            ?: return null
        return ReChordNative.openStore(File(filesDir, DB_FILE_NAME))
    }

    /** Opens an isolated SQLite [StoreHandle] at [dbFile] for deterministic JVM tests. */
    fun openIsolatedStore(dbFile: File): StoreHandle? =
        if (ReChordNative.isAvailable) runCatching { ReChordNative.openIsolatedStore(dbFile) }.getOrNull() else null

    /** Opens `rechord.db` and runs one-time legacy JSON -> SQLite migration asynchronously. */
    fun initAsync(context: Context) {
        if (!migrationScheduled.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        ioScope.launch {
            try {
                val filesDir = runCatching { appContext.filesDir }.getOrNull() ?: return@launch
                val cacheDir = runCatching { appContext.cacheDir }.getOrNull()
                ReChordNative.migrateLegacyJson(
                    dbFile = File(filesDir, DB_FILE_NAME),
                    filesDir = filesDir,
                    cacheDir = cacheDir,
                )
            } finally {
                migrationDone = true
                migrationLatch.countDown()
            }
        }
    }

    /** Shrinks SQLite page cache and performs a passive WAL checkpoint off the main thread. */
    fun trimMemory() {
        ioScope.launch {
            ReChordNative.trimMemory()
        }
    }
}
