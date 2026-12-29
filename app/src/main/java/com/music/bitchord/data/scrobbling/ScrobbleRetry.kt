package com.music.bitchord.data.scrobbling

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The Android half of durable scrobbling.
 *
 * [ScrobbleOutbox] decides what to keep and when to retry; this object gives it
 * somewhere to keep it, turns a queued row into the provider call it stands for,
 * and asks WorkManager to come back later. Playback hands work to
 * [submitListenBrainz] and never awaits a network response.
 *
 * ## Why WorkManager
 *
 * The app already runs its background work through WorkManager (see
 * [com.music.bitchord.download.PlaylistSync]) and its own configuration, so a
 * one-shot constrained worker is the smallest thing that is still durable
 * across process death and Doze. A coroutine would retry only while the process
 * lived, which is exactly the case a commute tests.
 */
object ScrobbleRetry {
    private const val TAG = "ScrobbleRetry"
    private const val PREFS_NAME = "bitchord_scrobble_outbox"
    private const val PREF_KEY = "pending"
    private const val KV_NAMESPACE = "scrobble_outbox"
    private const val KV_SCHEMA = 1
    private const val KEY_MIGRATED_PREFS = "_migrated_prefs_v1"
    private const val WORK_NAME = "scrobble-outbox"
    private const val RETRY_BACKOFF_SECONDS = 30L

    /** Its own scope: delivery must outlive a service being torn down. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var outbox: ScrobbleOutbox? = null

    @Volatile
    private var appContext: Context? = null

    /** Called once from [com.music.bitchord.BitChordApplication]. */
    fun install(context: Context) {
        appContext = context.applicationContext
        if (outbox == null) {
            synchronized(this) {
                if (outbox == null) outbox = ScrobbleOutbox(SqliteScrobbleStore(context.applicationContext))
            }
        }
    }

    private fun requireOutbox(): ScrobbleOutbox? {
        val existing = outbox
        if (existing != null) return existing
        val context = appContext ?: return null
        install(context)
        return outbox
    }

    /** The account a queued ListenBrainz listen belongs to, or "" when signed out. */
    fun listenBrainzAccount(): String {
        val token = AppSettings.listenBrainzToken.value
        return if (token.isBlank()) "" else "listenbrainz:${ScrobbleOutbox.fingerprint(token)}"
    }

    /** Queues one finished ListenBrainz listen, then starts delivery. */
    suspend fun submitListenBrainz(
        song: Song,
        startMs: Long,
        endMs: Long,
        durationMs: Long?,
        primaryArtistOnly: Boolean,
    ) {
        val account = listenBrainzAccount()
        val box = requireOutbox()
        if (account.isBlank() || box == null) return
        val artist = if (primaryArtistOnly) song.artist.primaryArtist() else song.artist
        val durationSeconds = durationMs?.takeIf { it > 0 }?.div(1000)?.toInt()
        val listenedAt = clampListenedAt(startMs / 1000L)
        val queued =
            withContext(Dispatchers.IO) {
                try {
                    box.enqueue(
                        PendingScrobble(
                            provider = ScrobbleProvider.LISTENBRAINZ,
                            account = account,
                            artist = artist,
                            track = song.title,
                            album = song.albumName,
                            durationSeconds = durationSeconds,
                            timestampSeconds = listenedAt,
                            listenedAtSeconds = listenedAt,
                            startMs = startMs,
                            endMs = endMs,
                        ),
                    )
                } catch (e: IOException) {
                    Log.w(TAG, "Failed to enqueue ListenBrainz scrobble: ${e.message}")
                    false
                }
            }
        if (queued) flushAsync() else scheduleRetry()
    }

    /** Starts a delivery pass without blocking the caller. */
    fun flushAsync() {
        scope.launch {
            try {
                flush()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: IOException) {
                Log.w(TAG, "Scrobble flush I/O failure; scheduling retry: ${e.message}")
                scheduleRetry()
            }
        }
    }

    /**
     * Delivers everything that is due, then schedules whatever is left.
     *
     * Reads the accounts at call time rather than caching them: the user may
     * have switched or signed out since the queue was written, and a listen
     * must never be submitted under an account it does not belong to.
     */
    suspend fun flush() = flushLock.withLock { flushLocked() }

    private val flushLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun flushLocked() {
        val box = requireOutbox() ?: return
        val scrobblingAvailable = AppSettings.scrobblingAvailable
        val signedInListenBrainz = listenBrainzAccount()
        val retainedAccounts =
            buildSet {
                if (signedInListenBrainz.isNotBlank()) add(signedInListenBrainz)
            }

        // Leftovers from a replaced credential or a sign-out that raced the
        // cleanup: not deliverable, and not something to keep on disk.
        // Pausing the toggle (listenBrainzEnabled == false) keeps the token,
        // so queued listens stay on disk until re-enabled or signed out.
        withContext(Dispatchers.IO) { box.retainAccounts(retainedAccounts) }

        val drainAccounts =
            buildSet {
                if (scrobblingAvailable && AppSettings.listenBrainzEnabled.value && signedInListenBrainz.isNotBlank()) {
                    add(signedInListenBrainz)
                }
            }
        if (drainAccounts.isEmpty()) return

        val result =
            box.drain(drainAccounts) { event ->
                deliver(event)
            }
        if (result.sent > 0 || result.dropped > 0) {
            Log.d(TAG, "scrobble drain: sent=${result.sent} dropped=${result.dropped} retrying=${result.retrying}")
        }
        if (result.remaining > 0) scheduleRetry()
    }

    /** Number of listens still waiting, for diagnostics. */
    fun pendingCount(): Int = runCatching { requireOutbox()?.pendingCount() ?: 0 }.getOrDefault(0)

    /** Sign-out: the listens belong to the account that just left. */
    fun clearListenBrainz() {
        runCatching { requireOutbox()?.clearProvider(ScrobbleProvider.LISTENBRAINZ) }
            .onFailure { Log.w(TAG, "Failed to clear ListenBrainz outbox: ${it.message}") }
    }

    fun clearAll() {
        runCatching { requireOutbox()?.clearProvider(ScrobbleProvider.LISTENBRAINZ) }
            .onFailure { Log.w(TAG, "Failed to clear scrobble outbox: ${it.message}") }
    }

    private suspend fun deliver(event: PendingScrobble): ScrobbleDelivery =
        when (event.provider) {
            ScrobbleProvider.LISTENBRAINZ -> {
                val token = AppSettings.listenBrainzToken.value
                if (token.isBlank()) {
                    // Signed out between the drain starting and this row.
                    ScrobbleDelivery.Permanent("signed out")
                } else {
                    val code =
                        ListenBrainzManager.submitListen(
                            token = token,
                            artist = event.artist,
                            track = event.track,
                            album = event.album,
                            durationSeconds = event.durationSeconds,
                            startMs = event.startMs,
                            endMs = event.endMs,
                            listenedAtSeconds = event.listenedAtSeconds,
                        )
                    classifyListenBrainz(code)
                }
            }
        }

    /**
     * Turns an HTTP status into a retry decision for ListenBrainz.
     *
     * A negative code is [ListenBrainzManager.HTTP_TRANSPORT_FAILURE]: the
     * request never got an answer, which is the definition of "try again".
     */
    internal fun classifyListenBrainz(code: Int): ScrobbleDelivery =
        when {
            code in 200..299 -> ScrobbleDelivery.Sent
            code == ListenBrainzManager.HTTP_TRANSPORT_FAILURE -> ScrobbleDelivery.Transient("no response")
            code == 429 -> ScrobbleDelivery.Transient("rate limited", RETRY_AFTER_RATE_LIMIT_MS)
            code == 401 || code == 403 -> ScrobbleDelivery.Permanent("token rejected")
            code == 408 || code in 500..599 -> ScrobbleDelivery.Transient("HTTP $code")
            code in 400..499 -> ScrobbleDelivery.Permanent("HTTP $code")
            else -> ScrobbleDelivery.Transient("HTTP $code")
        }

    private fun scheduleRetry() {
        val context = appContext ?: return
        val request =
            OneTimeWorkRequestBuilder<ScrobbleRetryWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
        runCatching {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }.onFailure { Log.w(TAG, "could not schedule scrobble retry: ${it.message}") }
    }

    /**
     * Nothing before 2005 is a real listen start, and a clock that says 1970 is
     * a clock that has not synced yet. Last.fm and ListenBrainz both reject
     * those, so they are replaced with "now" exactly once, when queuing.
     */
    private fun clampListenedAt(seconds: Long): Long {
        if (seconds >= MIN_LISTEN_TIMESTAMP) return seconds
        return System.currentTimeMillis() / 1000L
    }

    private const val MIN_LISTEN_TIMESTAMP = 1_033_430_400L
    private const val RETRY_AFTER_RATE_LIMIT_MS = 15 * 60 * 1000L

    private enum class MigrationState { USE_SQLITE, USE_PREFS, ERROR }

    private class SqliteScrobbleStore(
        private val context: Context,
    ) : ScrobbleStore {
        private val lock = Any()
        private val legacyPrefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
        @Volatile
        private var migrated = false

        private fun ensureMigrated(store: uniffi.rechord_core.StoreHandle): MigrationState {
            if (migrated) return MigrationState.USE_SQLITE
            synchronized(lock) {
                if (migrated) return MigrationState.USE_SQLITE
                val markerCheck = runCatching { store.getKvBlob(KV_NAMESPACE, KEY_MIGRATED_PREFS) }
                if (markerCheck.isFailure) return MigrationState.ERROR
                if (markerCheck.getOrNull() != null) {
                    migrated = true
                    return MigrationState.USE_SQLITE
                }
                // While the marker is absent, the app never writes to SQLite, so legacy prefs are
                // authoritative; overwriting any partial pre-marker copy recovers interrupted migrations.
                val legacyRaw = legacyPrefs.getString(PREF_KEY, null)?.takeIf { it.isNotBlank() }
                val markerCommitted = runCatching {
                    if (legacyRaw != null) {
                        store.putKvBlob(KV_NAMESPACE, PREF_KEY, KV_SCHEMA, legacyRaw)
                        store.checkpointDurable()
                    } else {
                        store.deleteKvBlob(KV_NAMESPACE, PREF_KEY)
                    }
                    store.putKvBlob(KV_NAMESPACE, KEY_MIGRATED_PREFS, KV_SCHEMA, "1")
                    true
                }.onFailure { Log.w(TAG, "Scrobble outbox SQLite migration failed: ${it.message}") }
                    .getOrDefault(false)
                if (!markerCommitted) return MigrationState.USE_PREFS

                migrated = true
                if (legacyRaw != null && runCatching { store.checkpointDurable() }.isSuccess) {
                    legacyPrefs.edit().clear().apply()
                }
                return MigrationState.USE_SQLITE
            }
        }

        override fun read(): String? {
            val store = ReChordStoreBridge.store(context)
            if (store != null) {
                return when (ensureMigrated(store)) {
                    MigrationState.USE_SQLITE -> try {
                        store.getKvBlob(KV_NAMESPACE, PREF_KEY)
                    } catch (e: Exception) {
                        throw IOException("Failed to read scrobble outbox from SQLite", e)
                    }
                    MigrationState.USE_PREFS -> legacyPrefs.getString(PREF_KEY, null)
                    MigrationState.ERROR -> throw IOException("Scrobble outbox SQLite migration check failed")
                }
            }
            if (!migrated && !ReChordStoreBridge.dbFile(context).isFile) {
                return legacyPrefs.getString(PREF_KEY, null)
            }
            throw IOException("Scrobble outbox store unavailable")
        }

        override fun write(text: String) {
            val store = ReChordStoreBridge.store(context)
            if (store != null) {
                when (ensureMigrated(store)) {
                    MigrationState.USE_SQLITE -> {
                        try {
                            if (text.isBlank()) {
                                store.deleteKvBlob(KV_NAMESPACE, PREF_KEY)
                            } else {
                                store.putKvBlob(KV_NAMESPACE, PREF_KEY, KV_SCHEMA, text)
                            }
                            store.checkpointDurable()
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to persist scrobble outbox to SQLite: ${e.message}")
                            throw IOException("Failed to persist scrobble outbox", e)
                        }
                        return
                    }
                    MigrationState.USE_PREFS -> {
                        if (!legacyPrefs.edit().putString(PREF_KEY, text).commit()) {
                            throw IOException("Failed to commit legacy scrobble outbox")
                        }
                        return
                    }
                    MigrationState.ERROR -> throw IOException("Scrobble outbox SQLite migration check failed")
                }
            }
            if (!migrated && !ReChordStoreBridge.dbFile(context).isFile) {
                if (!legacyPrefs.edit().putString(PREF_KEY, text).commit()) {
                    throw IOException("Failed to commit legacy scrobble outbox")
                }
                return
            }
            throw IOException("Scrobble outbox store unavailable")
        }
    }
}

/** WorkManager's wake-up call for a queue that still has listens in it. */
class ScrobbleRetryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        ScrobbleRetry.install(applicationContext)
        return try {
            ScrobbleRetry.flush()
            if (ScrobbleRetry.pendingCount() > 0) Result.retry() else Result.success()
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (failure: IOException) {
            Result.retry()
        }
    }
}
