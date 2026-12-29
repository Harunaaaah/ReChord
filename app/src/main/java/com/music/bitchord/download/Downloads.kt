package com.music.bitchord.download

import android.os.SystemClock
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.music.bitchord.data.DebugLog as Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.music.bitchord.data.local.FastAudioTagReader
import com.music.bitchord.data.local.LocalLibraryIndex
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.StartupGate
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.DownloadQuality
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.playback.cache.AudioCache
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import uniffi.rechord_core.FfiKvWriteOp
import uniffi.rechord_core.StoreHandle
import java.io.OutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Where a track is between "not on this device" and "on it". */
sealed interface DownloadState {

    /** Accepted, waiting for the one in front of it. */
    data object Queued : DownloadState

    /** [fraction] is 0f until the length is known, which is the first thing asked for. */
    data class Running(val fraction: Float) : DownloadState

    data class Failed(val reason: String) : DownloadState
}

/**
 * The download queue, and the record of what came out of it.
 *
 * Split deliberately into two pieces of state that look similar and behave
 * nothing alike:
 *
 *  - [active] is what is happening now — queued, running, just failed. It lives
 *    in memory, is driven by [DownloadService], and is empty on a cold start
 *    because a download interrupted by the process dying did not happen.
 *  - [saved] is what exists on disk, keyed by videoId and remembered across
 *    launches. It is the only way the app can answer "do I already have this?"
 *    without a media-store query per row, and the only way it knows *which*
 *    file a track corresponds to when asked to delete it.
 *
 * [saved] is a claim about a folder this app does not own. The user is expected
 * to manage Downloads with a file manager, so an entry here can outlive the
 * file it names — which is why every read of it goes through [savedUri], and
 * why that verifies before it answers.
 */
object Downloads {

    internal const val TAG = "BitChord"
    internal const val KV_NAMESPACE = "downloads"
    internal const val KV_SCHEMA = 1
    internal const val KEY_MIGRATED_PREFS = "_migrated_prefs_v1"
    internal const val KEY_SAVED_METADATA = "downloaded_tracks_metadata"
    internal const val KEY_SAVED_COPIES = "downloaded_track_copies"
    internal const val KEY_SAVED_COLLECTIONS = "downloaded_collections"
    internal const val KEY_PENDING_JOBS = "pending_download_jobs_v1"
    internal const val RECOVERY_WORK = "download-recovery"
    internal const val RECOVERY_PERIODIC_WORK = "download-recovery-periodic"

    @Volatile
    internal var storeHandle: StoreHandle? = null
    @Volatile
    internal var legacyPrefsFallback: SharedPreferences? = null
    @Volatile
    internal var writesLocked: Boolean = false
    internal val json = Json { ignoreUnknownKeys = true }
    internal val serializer = MapSerializer(String.serializer(), String.serializer())
    internal val metadataSerializer = MapSerializer(String.serializer(), SavedSongMetadata.serializer())
    internal val copiesSerializer = MapSerializer(
        String.serializer(),
        kotlinx.serialization.builtins.ListSerializer(SavedCopy.serializer()),
    )
    internal val collectionSerializer = MapSerializer(String.serializer(), SavedCollection.serializer())

    internal val _active = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val active: StateFlow<Map<String, DownloadState>> = _active.asStateFlow()

    /**
     * Ids asked for as part of a release's own download tap, by the browseId
     * that was tapped.
     *
     * [active] is one flat map for the whole app — a track queued from one
     * release is still the same row if it happens to sit in another release
     * too, and correctly so. But that means a release page can't tell "one of
     * my tracks is queued" apart from "one of my tracks is queued *because I
     * was asked for*" just by scanning [active] for its own ids: two releases
     * that happen to share a track would both read as downloading the moment
     * either one is. This is what lets a release's header ask the narrower
     * question instead — never pruned explicitly, since a stale id here is
     * harmless once it drops out of [active].
     */
    internal val _requested = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val requested: StateFlow<Map<String, Set<String>>> = _requested.asStateFlow()

    /** Record that [videoIds] were asked for as [browseId]'s own release. */
    fun markRequested(browseId: String, videoIds: Collection<String>) {
        if (videoIds.isEmpty()) return
        _requested.update { it + (browseId to (it[browseId].orEmpty() + videoIds)) }
    }

    internal val pendingJobs = LinkedHashMap<String, PendingDownload>()

    internal val _saved = MutableStateFlow<Map<String, String>>(emptyMap())

    /** videoId to the primary uri of the file saved for it (derived view over [savedCopies]). */
    val saved: StateFlow<Map<String, String>> = _saved.asStateFlow()

    internal val _savedCopies = MutableStateFlow<Map<String, List<SavedCopy>>>(emptyMap())

    /** videoId to every saved copy (supporting per-folder/per-playlist copies). */
    val savedCopies: StateFlow<Map<String, List<SavedCopy>>> = _savedCopies.asStateFlow()

    internal val _savedMetadata = MutableStateFlow<Map<String, SavedSongMetadata>>(emptyMap())

    internal val _collections = MutableStateFlow<Map<String, SavedCollection>>(emptyMap())

    /**
     * The releases that were downloaded *as* releases, by the id they were asked
     * for under.
     *
     * Read by the Downloads page so a batch download reads back as the thing
     * that was tapped. Exposed rather than kept private because the page is a
     * snapshot and has to be retaken when this changes — see
     * [collectionsAmong], which is what turns it into something drawable.
     */
    val collections: StateFlow<Map<String, SavedCollection>> = _collections.asStateFlow()

    internal data class QueuedItem(val song: Song, val origin: DownloadOrigin? = null)

    /** Waiting, in the order asked for. Guarded by [lock]. */
    internal val pending = LinkedHashMap<String, QueuedItem>()
    internal val fromCache = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    internal val lock = Any()

    /**
     * The tracks taken off the queue and not yet finished, to the job fetching
     * each — null in the gap between a worker claiming a track and its job
     * existing.
     *
     * A map rather than the single slot this used to be, because several
     * downloads run at once now. That plurality is the only reason it is here:
     * [cancel] has to find *this* track's job among several, and a worker
     * claiming the next track must not be able to step on another worker's.
     * Guarded by [lock].
     */
    internal val running = LinkedHashMap<String, Job?>()

    /**
     * Where the decision to accept a download is made.
     *
     * Deliberately not the caller's thread, which is the UI thread for every
     * tap. Accepting a track asks the saved record whether the file is still
     * there, and that question is a `stat()` for a file URI or a MediaStore
     * round trip for a content URI — per track, in a loop of forty when an
     * album is downloaded. Doing that between the tap and the frame that
     * acknowledges it is what made a batch feel like a freeze.
     */
    internal val enqueueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Exposed so a regression test can prove enqueue never moves work back to Main. */
    internal val enqueueDispatcher: CoroutineDispatcher
        get() = enqueueScope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher

    internal enum class MigrationOutcome { USE_SQLITE, USE_PREFS, LOCK_WRITES }

    internal val startupGate = StartupGate()

    @Volatile
    internal var initializedCleanly = false

    internal fun markStartupScheduled() = startupGate.markScheduled()

    internal fun awaitStartupReady(): Boolean = startupGate.awaitReady()

    /** True only after [init] loaded the download store cleanly without write-locking. */
    internal fun canReclaimOrphans(): Boolean =
        startupGate.awaitReady() && initializedCleanly && !writesLocked

    internal fun resetStartupGateForTesting() {
        initializedCleanly = false
        startupGate.resetForTesting()
    }

    /** True if [videoId] is recorded as a saved download, awaiting cold-start init if in flight. */
    fun hasSavedId(videoId: String): Boolean {
        startupGate.awaitReady()
        return _saved.value.containsKey(videoId)
    }

    fun init(context: Context) {
        initializedCleanly = false
        try {
            initInternal(context)
        } finally {
            startupGate.markReady()
        }
    }

    private fun initInternal(context: Context) = initInternalImpl(context)

    internal fun hasPersistedJobs(): Boolean {
        startupGate.awaitReady()
        return synchronized(lock) { pendingJobs.isNotEmpty() }
    }

    /** Set by [DownloadService] for its lifetime. */
    @Volatile
    internal var serviceAlive = false

    /** When this process last asked for the service; 0 when that ask failed. */
    @Volatile
    internal var serviceStartRequestedAtMs = 0L

    /**
     * Whether this process is already draining the queue, or has just asked to.
     *
     * The recovery worker exists for a queue that outlived its process. Every
     * enqueue also schedules it (so a death right after a tap is recoverable),
     * and without this it would promote itself with its own notification and
     * start the service a second time on every ordinary download.
     */
    internal fun serviceDrainingHere(now: Long = SystemClock.elapsedRealtime()): Boolean =
        shouldSkipRecovery(serviceAlive, serviceStartRequestedAtMs, now)

    /** The service is going away: nothing in this process drains the queue now. */
    internal fun onServiceGone() {
        serviceAlive = false
        serviceStartRequestedAtMs = 0L
    }

    internal var appContext: Context? = null

    internal fun persistPendingLocked() = persistPendingLockedImpl()
    internal fun scheduleRecovery(context: Context) = scheduleRecoveryImpl(context)

    /**
     * Queue [song], and make sure something is draining the queue.
     *
     * A track already saved, queued or running is left alone rather than
     * doubled — the menu row shows which of those it is, but a second tap
     * before the sheet updates should still be a no-op.
     *
     * The Wi-Fi-only check is here rather than only at the tap because this is
     * the one door into the queue, and a setting that can be bypassed by a
     * caller that forgot about it is not a setting. Callers that can say
     * something better than a failed row — a single toast for a whole album, say
     * — check [AppSettings.downloadsAllowedNow] themselves first; this is what
     * catches the rest.
     *
     * @param from what release this track was asked for as part of, when it was
     *   one of many. Carried no further than [DownloadSession], which is the
     *   only thing that has to say *why* forty tracks are in the queue.
     */
    fun enqueueBatch(context: Context, songs: List<Song>, from: DownloadTarget?) {
        if (songs.isEmpty()) return
        val app = context.applicationContext
        val origin = from?.toOrigin()
        enqueueScope.launch { enqueueBatchNow(app, songs, from?.title, origin) }
        if (from != null) markRequested(from.id, songs.map { it.videoId })
    }

    fun enqueue(
        context: Context,
        song: Song,
        from: String? = null,
    ) {
        enqueue(context, song, from, origin = null)
    }

    fun enqueue(
        context: Context,
        song: Song,
        from: String?,
        origin: DownloadOrigin?,
    ) {
        val app = context.applicationContext
        enqueueScope.launch { enqueueNow(app, song, from, origin) }
    }

    /** Compute the expected destination subfolder for [song] and [origin]. */
    fun targetFolderFor(song: Song, origin: DownloadOrigin? = null): String =
        DownloadStore.pathFor(
            song = song,
            extension = "m4a",
            explicitAlbumArtist = song.localAlbumArtist,
            playlistTitle = origin?.takeIf { it.isPlaylist }?.title,
            trackNumber = song.trackNumber,
            isPlaylist = origin?.isPlaylist == true,
        ).relativeFolder

    /** Whether [uri] belongs to the requested storage mode / custom tree root. */
    internal fun matchesStorageLocation(
        uri: String,
        mode: com.music.bitchord.data.settings.DownloadSaveMode = AppSettings.downloadSaveMode.value,
        customTreeUri: String? = AppSettings.downloadFolderUri.value,
    ): Boolean = when (mode) {
        com.music.bitchord.data.settings.DownloadSaveMode.PRIVATE ->
            uri.startsWith("file:") && (uri.contains("/downloads/") || uri.contains("/offline-hls/"))
        com.music.bitchord.data.settings.DownloadSaveMode.MUSIC ->
            uri.startsWith("content://media/") ||
                (uri.startsWith("file:") && (uri.contains("/Music/ReChord") || uri.contains("/Music/BitChord")))
        com.music.bitchord.data.settings.DownloadSaveMode.CUSTOM -> {
            val treePrefix = customTreeUri?.trimEnd('/')
            if (treePrefix.isNullOrBlank() || !uri.startsWith("content://") || uri.startsWith("content://media/")) {
                false
            } else {
                uri == treePrefix || uri.startsWith("$treePrefix/")
            }
        }
    }

    /** Return an existing saved copy for [videoId] in [relativeFolder] under the active storage location, or null. */
    fun copyInFolder(
        videoId: String,
        relativeFolder: String,
        copies: Map<String, List<SavedCopy>> = _savedCopies.value,
        mode: com.music.bitchord.data.settings.DownloadSaveMode = AppSettings.downloadSaveMode.value,
        customTreeUri: String? = AppSettings.downloadFolderUri.value,
        exists: (String) -> Boolean = { true },
    ): SavedCopy? {
        val want = relativeFolder.trim('/').lowercase(java.util.Locale.ROOT)
        return copies[videoId].orEmpty().firstOrNull { copy ->
            copy.relativeFolder.trim('/').lowercase(java.util.Locale.ROOT) == want &&
                matchesStorageLocation(copy.uri, mode, customTreeUri) &&
                exists(copy.uri)
        }
    }

    internal data class ExistingCopyMatch(
        val copy: SavedCopy,
        val matchedVideoId: String,
        val sameVideoId: Boolean,
    )

    internal fun savedMetadataSnapshot(): Map<String, SavedSongMetadata> = _savedMetadata.value

    private val whitespaceCollapse = Regex("""\s+""")
    private const val RECORDING_DURATION_TOLERANCE_MS = 3_000L

    private fun normalizeRecordingField(raw: String?): String =
        raw.orEmpty().trim().replace(whitespaceCollapse, " ").lowercase(java.util.Locale.ROOT)

    private fun recordingDurationsMatch(a: String?, b: String?): Boolean {
        val msA = a.durationMillis()
        val msB = b.durationMillis()
        // Require both durations to be valid when deduplicating across different videoIds so
        // untimed "Intro"/"Outro"/remaster tracks never collide across albums.
        if (msA <= 0L || msB <= 0L) return false
        return kotlin.math.abs(msA - msB) <= RECORDING_DURATION_TOLERANCE_MS
    }

    /** Pre-indexes saved metadata by normalized `title|artist` for O(N+M) batch deduplication. */
    internal fun buildRecordingIndex(
        metadata: Map<String, SavedSongMetadata>,
    ): Map<String, List<String>> {
        if (metadata.isEmpty()) return emptyMap()
        val index = HashMap<String, MutableList<String>>(metadata.size)
        for ((id, meta) in metadata) {
            val t = normalizeRecordingField(meta.title)
            val a = normalizeRecordingField(meta.artist)
            if (t.isEmpty() || a.isEmpty()) continue
            index.getOrPut("$t|$a") { ArrayList(1) }.add(id)
        }
        return index
    }

    /**
     * Finds any already-downloaded copy of [song] across ALL folders under the active storage
     * location — first by exact `videoId` (preferring [preferredFolder] if present), then by
     * matching recording (normalized title + artist + duration within ±3 s) when the same song
     * appears under a different YouTube ID in another album or playlist.
     */
    internal fun existingCopy(
        song: Song,
        preferredFolder: String = "",
        copies: Map<String, List<SavedCopy>> = _savedCopies.value,
        metadata: Map<String, SavedSongMetadata> = _savedMetadata.value,
        recordingIndex: Map<String, List<String>>? = null,
        mode: com.music.bitchord.data.settings.DownloadSaveMode = AppSettings.downloadSaveMode.value,
        customTreeUri: String? = AppSettings.downloadFolderUri.value,
        exists: (String) -> Boolean = { true },
    ): ExistingCopyMatch? {
        val id = song.videoId
        val wantFolder = preferredFolder.trim('/').lowercase(java.util.Locale.ROOT)
        val sameIdCustomTagged = metadata[id]?.customTagged == true
        val sameIdCopies = copies[id].orEmpty().filter { copy ->
            matchesStorageLocation(copy.uri, mode, customTreeUri) &&
                exists(copy.uri) &&
                (sameIdCustomTagged || savedUriMatchesSong(
                    copy.uri,
                    song.title,
                    song.artist,
                    copy.displayName,
                    videoId = id,
                    relativeFolder = copy.relativeFolder,
                ))
        }
        if (sameIdCopies.isNotEmpty()) {
            val picked = sameIdCopies.firstOrNull {
                it.relativeFolder.trim('/').lowercase(java.util.Locale.ROOT) == wantFolder
            } ?: sameIdCopies.first()
            return ExistingCopyMatch(copy = picked, matchedVideoId = id, sameVideoId = true)
        }

        val wantTitle = normalizeRecordingField(song.title)
        val wantArtist = normalizeRecordingField(song.artist)
        if (wantTitle.isEmpty() || wantArtist.isEmpty()) return null
        if (song.durationText.durationMillis() <= 0L) return null

        val candidates: Iterable<String> = recordingIndex?.get("$wantTitle|$wantArtist") ?: metadata.keys
        for (otherId in candidates) {
            if (otherId == id) continue
            val meta = metadata[otherId] ?: continue
            if (recordingIndex == null) {
                if (normalizeRecordingField(meta.title) != wantTitle) continue
                if (normalizeRecordingField(meta.artist) != wantArtist) continue
            }
            if (!recordingDurationsMatch(song.durationText, meta.durationText)) continue
            if (song.isExplicit != null && meta.isExplicit != null && song.isExplicit != meta.isExplicit) continue
            val metaAsSong = Song(
                videoId = otherId,
                title = meta.title,
                artist = meta.artist,
                thumbnailUrl = null,
                durationText = meta.durationText,
                albumName = meta.albumName,
                isExplicit = meta.isExplicit,
            )
            if (!TrackMatcher.isExactTitleMatch(metaAsSong, TrackMatcher.targetOf(song)) ||
                !TrackMatcher.isExactTitleMatch(song, TrackMatcher.targetOf(metaAsSong))
            ) continue
            val otherCopy = copies[otherId].orEmpty().firstOrNull { copy ->
                matchesStorageLocation(copy.uri, mode, customTreeUri) &&
                    exists(copy.uri) &&
                    (meta.customTagged || savedUriMatchesSong(
                        copy.uri,
                        song.title,
                        song.artist,
                        copy.displayName,
                        videoId = otherId,
                        relativeFolder = copy.relativeFolder,
                    ))
            } ?: continue
            return ExistingCopyMatch(copy = otherCopy, matchedVideoId = otherId, sameVideoId = false)
        }
        return null
    }

    /**
     * Links [song] to an already-downloaded file matched by [existingCopy] without writing a
     * second copy to storage or using network data.
     */
    internal fun adoptExistingCopy(
        song: Song,
        match: ExistingCopyMatch,
        origin: DownloadOrigin? = null,
    ) {
        if (match.sameVideoId) return
        val matchedMeta = _savedMetadata.value[match.matchedVideoId]
        remember(
            asked = song,
            fetched = song,
            uri = match.copy.uri.toUri(),
            downloadFormat = matchedMeta?.downloadFormat,
            artworkUri = matchedMeta?.thumbnailUrl,
            relativeFolder = match.copy.relativeFolder,
            collectionId = origin?.collectionId,
            displayName = match.copy.displayName,
        )
    }

    /** Every saved file URI across all copies and legacy entries. */
    fun allSavedUris(): Set<String> {
        val uris = HashSet<String>(_saved.value.values)
        _savedCopies.value.values.forEach { list -> list.forEach { uris += it.uri } }
        return uris
    }

    /** Reverse lookup from any saved copy URI back to its videoId. */
    fun videoIdByUri(): Map<String, String> {
        val map = HashMap<String, String>()
        _saved.value.forEach { (id, uri) -> map[uri] = id }
        _savedCopies.value.forEach { (id, list) -> list.forEach { copy -> map[copy.uri] = id } }
        return map
    }

    private fun enqueueNow(app: Context, song: Song, from: String?, origin: DownloadOrigin?) =
        enqueueNowImpl(app, song, from, origin)

    internal fun enqueueBatchNow(
        app: Context,
        songs: List<Song>,
        from: String?,
        origin: DownloadOrigin?,
    ) = enqueueBatchNowImpl(app, songs, from, origin)

    /** Marks [videoIds] as wanted from the song cache; see [fromCache]. Call before [enqueue]. */
    fun preferCachedCopy(videoIds: Collection<String>) {
        fromCache += videoIds
    }

    /**
     * Whether [videoId] was asked for from the cache and the cache can serve
     * it whole — a download that needs no network at all. Reads the cache's
     * index and the first bytes of one file.
     */
    fun servableFromCache(videoId: String): Boolean =
        videoId in fromCache && AudioCache.completeCopyOf(videoId)?.let(::cachedRoute) != null

    fun cancel(videoId: String) = cancelImpl(videoId)

    internal suspend fun downloadNow(
        context: Context,
        songs: List<Song>,
        from: String?,
        origin: DownloadOrigin? = null,
        handledOut: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet(),
        stillAllowed: () -> Boolean = { AppSettings.downloadsAllowedNow },
    ): Set<String> = downloadNowImpl(context, songs, from, origin, handledOut, stillAllowed)

    suspend fun savedUri(context: Context, videoId: String): Uri? = savedUriImpl(context, videoId)

    fun isMissingLocalFile(uriString: String): Boolean = isMissingLocalFileImpl(uriString)

    /**
     * As [savedUri], but synchronous and without a [Context] parameter — for
     * [Song.toMediaItem], which builds a [MediaItem] on whatever thread that
     * happens to run on and has neither a suspend context nor a [Context] in
     * hand to reach [DownloadStore.exists] with.
     *
     * Without this, a record surviving the file it names — deleted by a file
     * manager, or a folder wiped out from under the app — sent the player a
     * `file://` uri to a path that is simply not there. Nothing downstream
     * checks that either: [AudioCache.playbackFactory] hands `file://` and
     * `content://` uris straight to [androidx.media3.datasource.FileDataSource],
     * which fails with `ERROR_CODE_IO_FILE_NOT_FOUND` — retried a handful of
     * times and then given up on, so the track just refuses to play, with
     * nothing to say why.
     *
     * Prunes the record on the way past, the same as [savedUri]: a claim that
     * has just been shown to be false is not worth keeping to be shown false
     * again on the next play.
     */
    internal data class CopiesUriIndex(
        val sourceCopies: Map<String, List<SavedCopy>>,
        val copiesByUri: Map<String, List<Pair<String, SavedCopy>>>,
    )

    @Volatile
    internal var cachedCopiesIndex: CopiesUriIndex? = null

    @Volatile
    internal var cachedSavedUriSet: Pair<Map<String, String>, Set<String>>? = null

    internal fun copiesIndexFor(allCopies: Map<String, List<SavedCopy>>): CopiesUriIndex =
        copiesIndexForImpl(allCopies)

    fun verifiedSavedUri(
        videoId: String,
        expectedTitle: String? = null,
        expectedArtist: String? = null,
    ): String? = verifiedSavedUriImpl(videoId, expectedTitle, expectedArtist)

    fun verifiedLocalUri(
        videoId: String,
        localUri: String,
        expectedTitle: String? = null,
        expectedArtist: String? = null,
    ): String? = verifiedLocalUriImpl(videoId, localUri, expectedTitle, expectedArtist)

    internal fun isCorruptedDownloadPointer(
        videoId: String,
        uriString: String,
        expectedTitle: String?,
        expectedArtist: String?,
        displayName: String?,
        relativeFolder: String?,
        customTagged: Boolean,
        allCopies: Map<String, List<SavedCopy>>,
        allMeta: Map<String, SavedSongMetadata>,
        sharedCopiesForUri: List<Pair<String, SavedCopy>>? = null,
    ): Boolean = isCorruptedDownloadPointerImpl(
        videoId, uriString, expectedTitle, expectedArtist, displayName, relativeFolder,
        customTagged, allCopies, allMeta, sharedCopiesForUri,
    )

    internal fun savedUriMatchesSong(
        uriString: String,
        expectedTitle: String?,
        expectedArtist: String? = null,
        displayName: String? = null,
        videoId: String? = null,
        relativeFolder: String? = null,
    ): Boolean = savedUriMatchesSongImpl(uriString, expectedTitle, expectedArtist, displayName, videoId, relativeFolder)

    internal fun isClearWrongFileMismatch(
        uriString: String,
        expectedTitle: String?,
        expectedArtist: String? = null,
        displayName: String? = null,
        videoId: String? = null,
        relativeFolder: String? = null,
        uriOwnedByAnotherId: Boolean = false,
    ): Boolean = isClearWrongFileMismatchImpl(
        uriString, expectedTitle, expectedArtist, displayName, videoId, relativeFolder, uriOwnedByAnotherId,
    )

    internal fun isClearWrongFileMismatch(
        uriString: String,
        expectedTitle: String?,
        expectedArtist: String? = null,
        displayName: String? = null,
        videoId: String? = null,
        relativeFolder: String? = null,
        uriOwnedByAnotherId: () -> Boolean,
    ): Boolean = isClearWrongFileMismatchImpl(
        uriString, expectedTitle, expectedArtist, displayName, videoId, relativeFolder, uriOwnedByAnotherId,
    )

    internal fun pruneMismatchedDownloadLinks(
        copies: Map<String, List<SavedCopy>>,
        metadata: Map<String, SavedSongMetadata>,
    ): Pair<Map<String, List<SavedCopy>>, Map<String, SavedSongMetadata>> =
        pruneMismatchedDownloadLinksImpl(copies, metadata)

    /** Whether any saved videoId outside [excludingIds] still references [uri]. */
    private fun isUriSharedOutside(
        excludingIds: Set<String>,
        uri: String,
        copies: Map<String, List<SavedCopy>> = _savedCopies.value,
        saved: Map<String, String> = _saved.value,
    ): Boolean {
        for ((otherId, list) in copies) {
            if (otherId !in excludingIds && list.any { it.uri == uri }) return true
        }
        for ((otherId, savedUri) in saved) {
            if (otherId !in excludingIds && savedUri == uri) return true
        }
        return false
    }

    /**
     * Deletes all saved copies for [videoIds] in one atomic persistence write and one
     * [LocalLibraryCoordinator.onDownloadsDeleted] cleanup call.
     */
    suspend fun deleteBatch(context: Context, videoIds: Collection<String>): Int = withContext(Dispatchers.IO) {
        if (!startupGate.awaitReady()) return@withContext 0
        val targets = videoIds.filter { it.isNotBlank() }.toSet()
        if (targets.isEmpty()) return@withContext 0
        val copiesSnap = _savedCopies.value
        val savedSnap = _saved.value
        val removedUris = LinkedHashSet<String>()
        val attemptedDeleteUris = HashSet<String>()
        val forgetIds = LinkedHashSet<String>()
        var deletedTracks = 0

        for (videoId in targets) {
            val copies = copiesSnap[videoId].orEmpty()
            val uris = if (copies.isNotEmpty()) {
                copies.map { it.uri }
            } else {
                listOfNotNull(savedSnap[videoId])
            }
            if (uris.isEmpty()) continue
            var trackDeleted = false
            for (uri in uris) {
                val shared = isUriSharedOutside(targets, uri, copiesSnap, savedSnap)
                if (shared) {
                    trackDeleted = true
                } else {
                    val alreadyDeleted = !attemptedDeleteUris.add(uri)
                    val deleted = if (alreadyDeleted) {
                        uri in removedUris
                    } else {
                        val resolvedPath = com.music.bitchord.data.local.LocalLibraryCoordinator
                            .resolveMediaStorePath(context, uri)
                        val ok = DownloadStore.delete(context, uri.toUri())
                        if (ok) {
                            removedUris.add(uri)
                            if (resolvedPath != null) removedUris.add(resolvedPath)
                        }
                        ok
                    }
                    if (deleted) trackDeleted = true
                }
            }
            forgetIds.add(videoId)
            if (trackDeleted) deletedTracks++
        }

        if (forgetIds.isNotEmpty()) {
            record(
                copies = { it - forgetIds },
                meta = { it - forgetIds },
            )
            pruneEmptyCollections(forgetIds)
        }
        if (removedUris.isNotEmpty()) {
            com.music.bitchord.data.local.LocalLibraryCoordinator.onDownloadsDeleted(context, removedUris)
        }
        deletedTracks
    }

    /** Delete all copies saved for [videoId]. */
    suspend fun delete(context: Context, videoId: String): Boolean =
        delete(context, videoId, uri = null)

    /** Whether any saved videoId other than [videoId] still references [uri]. */
    internal fun isUriSharedWithOtherVideoId(
        videoId: String,
        uri: String,
        copies: Map<String, List<SavedCopy>> = _savedCopies.value,
        saved: Map<String, String> = _saved.value,
    ): Boolean {
        for ((otherId, list) in copies) {
            if (otherId != videoId && list.any { it.uri == uri }) return true
        }
        for ((otherId, savedUri) in saved) {
            if (otherId != videoId && savedUri == uri) return true
        }
        return false
    }

    /** Delete one copy (when [uri] is given) or all copies saved for [videoId]. */
    suspend fun delete(context: Context, videoId: String, uri: String?): Boolean = withContext(Dispatchers.IO) {
        if (!startupGate.awaitReady()) return@withContext false
        if (uri != null) {
            val shared = isUriSharedWithOtherVideoId(videoId, uri)
            val resolvedPath = if (!shared) {
                com.music.bitchord.data.local.LocalLibraryCoordinator.resolveMediaStorePath(context, uri)
            } else null
            val deleted = if (shared) true else DownloadStore.delete(context, uri.toUri())
            forgetCopy(videoId, uri, removeAcrossAllIds = !shared)
            if (deleted && !shared) {
                com.music.bitchord.data.local.LocalLibraryCoordinator.onDownloadsDeleted(
                    context,
                    listOfNotNull(uri, resolvedPath),
                )
            }
            return@withContext deleted
        }
        val copies = _savedCopies.value[videoId].orEmpty()
        if (copies.isNotEmpty()) {
            var any = false
            val removedUris = ArrayList<String>(copies.size * 2)
            copies.forEach { copy ->
                val shared = isUriSharedWithOtherVideoId(videoId, copy.uri)
                if (shared) {
                    any = true
                } else {
                    val resolvedPath = com.music.bitchord.data.local.LocalLibraryCoordinator.resolveMediaStorePath(context, copy.uri)
                    if (DownloadStore.delete(context, copy.uri.toUri())) {
                        any = true
                        removedUris.add(copy.uri)
                        if (resolvedPath != null) removedUris.add(resolvedPath)
                    }
                }
            }
            forget(videoId)
            if (removedUris.isNotEmpty()) {
                com.music.bitchord.data.local.LocalLibraryCoordinator.onDownloadsDeleted(context, removedUris)
            }
            return@withContext any
        }
        val singleUriStr = _saved.value[videoId] ?: return@withContext false
        val shared = isUriSharedWithOtherVideoId(videoId, singleUriStr)
        val resolvedPath = if (!shared) {
            com.music.bitchord.data.local.LocalLibraryCoordinator.resolveMediaStorePath(context, singleUriStr)
        } else null
        val deleted = if (shared) true else DownloadStore.delete(context, singleUriStr.toUri())
        forget(videoId)
        if (deleted && !shared) {
            com.music.bitchord.data.local.LocalLibraryCoordinator.onDownloadsDeleted(
                context,
                listOfNotNull(singleUriStr, resolvedPath),
            )
        }
        deleted
    }

    /**
     * Forgets saved download copies whose physical files were permanently deleted from Local Music,
     * keeping Downloads state immediately consistent without waiting for a rescan.
     */
    internal fun forgetDeletedLocalUris(uris: Set<String>) {
        if (uris.isEmpty()) return
        fun matches(candidateUri: String): Boolean {
            if (candidateUri in uris) return true
            if (candidateUri.startsWith("file://")) {
                val parsed = runCatching { Uri.parse(candidateUri)?.path }.getOrNull()
                    ?: runCatching { java.net.URI(candidateUri).path }.getOrNull()
                    ?: candidateUri.removePrefix("file://")
                if (parsed in uris || "file://$parsed" in uris) return true
            }
            return false
        }
        val matched = LinkedHashSet<Pair<String, String>>()
        _savedCopies.value.forEach { (videoId, copies) ->
            copies.forEach { copy ->
                if (matches(copy.uri)) matched.add(videoId to copy.uri)
            }
        }
        _saved.value.forEach { (videoId, savedUri) ->
            if (matches(savedUri)) matched.add(videoId to savedUri)
        }
        if (matched.isEmpty()) return
        matched.forEach { (videoId, uri) ->
            forgetCopy(videoId, uri, removeAcrossAllIds = true)
        }
    }

    internal fun forget(videoId: String) {
        record(
            copies = { it - videoId },
            meta = { it - videoId },
        )
        pruneEmptyCollections(setOf(videoId))
    }

    internal fun forgetCopy(videoId: String, uri: String, removeAcrossAllIds: Boolean = false) {
        val touchedIds = LinkedHashSet<String>().apply { add(videoId) }
        if (removeAcrossAllIds) {
            _savedCopies.value.forEach { (id, list) ->
                if (list.any { it.uri == uri }) touchedIds.add(id)
            }
            _saved.value.forEach { (id, savedUri) ->
                if (savedUri == uri) touchedIds.add(id)
            }
        }
        record(
            copies = { current ->
                if (!removeAcrossAllIds) {
                    val list = current[videoId].orEmpty().filterNot { it.uri == uri }
                    if (list.isEmpty()) current - videoId else current + (videoId to list)
                } else {
                    val updated = LinkedHashMap<String, List<SavedCopy>>(current.size)
                    current.forEach { (id, list) ->
                        val filtered = list.filterNot { it.uri == uri }
                        if (filtered.isNotEmpty()) updated[id] = filtered
                    }
                    updated
                }
            },
            meta = { current ->
                val copiesAfter = _savedCopies.value
                if (!removeAcrossAllIds) {
                    val remaining = copiesAfter[videoId].orEmpty().filterNot { it.uri == uri }
                    val primary = remaining.firstOrNull()
                    if (primary == null) {
                        current - videoId
                    } else {
                        val existing = current[videoId]
                        if (existing != null && existing.uri == uri) {
                            current + (videoId to existing.copy(uri = primary.uri))
                        } else {
                            current
                        }
                    }
                } else {
                    val updated = LinkedHashMap<String, SavedSongMetadata>(current.size)
                    current.forEach { (id, entry) ->
                        val remaining = copiesAfter[id].orEmpty().filterNot { it.uri == uri }
                        val primary = remaining.firstOrNull()
                        when {
                            id == videoId && primary == null -> Unit
                            entry.uri == uri && primary == null -> Unit
                            entry.uri == uri && primary != null -> updated[id] = entry.copy(uri = primary.uri)
                            else -> updated[id] = entry
                        }
                    }
                    updated
                }
            },
        )
        pruneEmptyCollections(touchedIds)
    }

    fun forgetMissing(videoId: String) {
        forgetMissing(videoId, uri = null)
    }

    fun forgetMissing(videoId: String, uri: String?) {
        if (!startupGate.awaitReady()) return
        val target = uri ?: _saved.value[videoId] ?: return
        Log.d(TAG, "$videoId could not be opened ($target); forgetting that copy")
        forgetCopy(videoId, target)
    }

    // ---- Releases -----------------------------------------------------------

    /**
     * Remember that [songs] were asked for as one release rather than one at a
     * time.
     *
     * The reason this exists at all: a batch download used to be indistinguishable
     * from forty separate ones the moment it finished. What reached the Downloads
     * page was forty rows, and the only thing that could group them back up was
     * whatever album tag each row happened to carry — which an album page's rows
     * don't carry at all (the release is billed once, in the header) and a
     * playlist's rows *never* can, because a playlist is not an album and its
     * tracks are off forty different ones. So the thing the user tapped was the
     * one thing not written down anywhere.
     *
     * Recorded at the tap rather than on completion, and keyed by the id that
     * was tapped, so re-downloading the same release updates one entry instead
     * of accumulating near-duplicates. The order is the running order the page
     * had, which is what makes the entry read back as the release rather than as
     * a bag of tracks.
     *
     * Nothing here asserts the files exist. That is deliberate and matches
     * [saved]: this is a record of what was *asked* for, and which of those
     * tracks is actually on disk is answered where it is read — see
     * [collectionsAmong].
     */
    fun rememberCollection(target: DownloadTarget, songs: List<Song>) {
        if (songs.isEmpty()) return
        val ids = songs.map { it.videoId }.distinct()
        recordCollections { current ->
            val existing = current[target.id]
            val record = SavedCollection(
                id = target.id,
                title = target.title,
                subtitle = target.subtitle,
                // Once the remote cover has been cached, do not replace it with
                // the YouTube URL when the same collection is downloaded again.
                thumbnailUrl = existing?.thumbnailUrl?.takeIf(::isLocalArtwork)
                    ?: target.thumbnailUrl
                    ?: existing?.thumbnailUrl,
                playlist = target.playlist,
                // A release fetched in pages can be downloaded twice from two
                // different depths of the same page, so the two asks are merged
                // rather than the second replacing the first — but the new order
                // leads, since it is the one just seen on screen.
                videoIds = (ids + (existing?.videoIds ?: emptyList())).distinct(),
            )
            current + (target.id to record)
        }
    }

    /** Replace a collection's remote artwork URL with its durable local copy. */
    fun rememberCollectionArtwork(id: String, thumbnailUrl: String) {
        recordCollections { current ->
            val existing = current[id] ?: return@recordCollections current
            if (existing.thumbnailUrl == thumbnailUrl) current
            else current + (id to existing.copy(thumbnailUrl = thumbnailUrl))
        }
    }

    private fun isLocalArtwork(url: String): Boolean =
        url.startsWith("file:") || url.startsWith("content:")

    /** Drop a release from the record without touching the files under it. */
    fun forgetCollection(id: String) {
        if (id !in _collections.value) return
        recordCollections { it - id }
    }

    /**
     * Delete every file downloaded for release [id] and drop the record of it.
     *
     * The counterpart to [forgetCollection]: that one is for a record whose
     * files are already gone, this one is what actually takes them off the
     * device — the "delete download" a whole album or playlist card offers,
     * where a single track only ever offers [delete].
     *
     * A file another downloaded release also lists stays, since deleting it
     * would take it out of that release as well.
     */
    /**
     * Computes URIs that must stay on disk when deleting collection [collectionId]:
     * any URI still referenced by a `(videoId, uri)` pair NOT being removed by this collection delete.
     */
    internal fun urisKeptAfterCollectionDelete(
        collectionId: String,
        targetVideoIds: Set<String>,
        protectedUris: Set<String>,
        copiesSnap: Map<String, List<SavedCopy>>,
        savedSnap: Map<String, String>,
    ): Set<String> {
        val removable = HashSet<Pair<String, String>>()
        for (vid in targetVideoIds) {
            val copies = copiesSnap[vid].orEmpty()
            copies.filter { it.collectionId == collectionId && it.uri !in protectedUris }
                .forEach { removable.add(vid to it.uri) }
            if (copies.isEmpty()) {
                savedSnap[vid]?.takeIf { it !in protectedUris }?.let { removable.add(vid to it) }
            }
        }
        val keptUris = HashSet<String>()
        copiesSnap.forEach { (vid, list) ->
            list.forEach { if ((vid to it.uri) !in removable) keptUris.add(it.uri) }
        }
        savedSnap.forEach { (vid, uri) ->
            if ((vid to uri) !in removable) keptUris.add(uri)
        }
        return keptUris
    }

    suspend fun deleteCollection(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        if (!startupGate.awaitReady()) return@withContext false
        if (id == com.music.bitchord.data.YtMusicRepository.LIKED_MUSIC) AppSettings.setDownloadLikedSongs(false)
        val (collectionsSnap, copiesSnap, savedSnap) = synchronized(recordLock) {
            Triple(_collections.value, _savedCopies.value, _saved.value)
        }
        val record = collectionsSnap[id]
        val protectedUris = otherCollectionUris(id, collectionsSnap, savedSnap, copiesSnap)
        val targetVideoIds = record?.videoIds.orEmpty().toSet()
        val keptUris = urisKeptAfterCollectionDelete(id, targetVideoIds, protectedUris, copiesSnap, savedSnap)

        val unlinkPairs = LinkedHashSet<Pair<String, String>>()
        val detachCollectionPairs = LinkedHashSet<Pair<String, String>>()
        val removeAcrossAllUris = LinkedHashSet<String>()
        val forgetLegacyIds = LinkedHashSet<String>()
        val removedUris = LinkedHashSet<String>()
        val attemptedDeleteUris = HashSet<String>()
        var any = false

        for (videoId in targetVideoIds) {
            val allCopies = copiesSnap[videoId].orEmpty()
            val ownedCopies = allCopies.filter { it.collectionId == id }
            if (ownedCopies.isNotEmpty()) {
                for (copy in ownedCopies) {
                    if (copy.uri in protectedUris) {
                        // Another collection still references this deduplicated file: keep the file
                        // tracked under null collectionId (instead of dropping its copy/metadata)
                        // so the other collection keeps working and never loses its track.
                        detachCollectionPairs.add(videoId to copy.uri)
                    } else if (copy.uri in keptUris) {
                        unlinkPairs.add(videoId to copy.uri)
                        any = true
                    } else {
                        val alreadyAttempted = !attemptedDeleteUris.add(copy.uri)
                        val deleted = if (alreadyAttempted) {
                            copy.uri in removedUris
                        } else {
                            val resolvedPath = com.music.bitchord.data.local.LocalLibraryCoordinator
                                .resolveMediaStorePath(context, copy.uri)
                            val ok = DownloadStore.delete(context, copy.uri.toUri())
                            if (ok) {
                                removedUris.add(copy.uri)
                                if (resolvedPath != null) removedUris.add(resolvedPath)
                            }
                            ok
                        }
                        if (deleted) any = true
                        if (deleted || !DownloadStore.exists(context, copy.uri.toUri(), null)) {
                            unlinkPairs.add(videoId to copy.uri)
                            removeAcrossAllUris.add(copy.uri)
                        } else {
                            detachCollectionPairs.add(videoId to copy.uri)
                        }
                    }
                }
            } else if (allCopies.isEmpty()) {
                // Legacy pre-SavedCopy entry without per-collection metadata (never touch standalone collectionId=null SavedCopies).
                val primaryUri = savedSnap[videoId]
                if (primaryUri != null && primaryUri !in protectedUris) {
                    var shouldForget = false
                    if (primaryUri in keptUris) {
                        any = true
                        shouldForget = true
                    } else {
                        val alreadyAttempted = !attemptedDeleteUris.add(primaryUri)
                        val deleted = if (alreadyAttempted) {
                            primaryUri in removedUris
                        } else {
                            val resolvedPath = com.music.bitchord.data.local.LocalLibraryCoordinator
                                .resolveMediaStorePath(context, primaryUri)
                            val ok = DownloadStore.delete(context, primaryUri.toUri())
                            if (ok) {
                                removedUris.add(primaryUri)
                                if (resolvedPath != null) removedUris.add(resolvedPath)
                            }
                            ok
                        }
                        if (deleted) any = true
                        shouldForget = deleted || !DownloadStore.exists(context, primaryUri.toUri(), null)
                    }
                    if (shouldForget) forgetLegacyIds.add(videoId)
                }
            }
        }

        if (unlinkPairs.isNotEmpty() || detachCollectionPairs.isNotEmpty() ||
            removeAcrossAllUris.isNotEmpty() || forgetLegacyIds.isNotEmpty()
        ) {
            record(
                copies = { current ->
                    val updated = LinkedHashMap<String, List<SavedCopy>>(current.size)
                    current.forEach { (vid, list) ->
                        if (vid in forgetLegacyIds) return@forEach
                        val mapped = list.mapNotNull { copy ->
                            when {
                                copy.uri in removeAcrossAllUris || (vid to copy.uri) in unlinkPairs -> null
                                (vid to copy.uri) in detachCollectionPairs && copy.collectionId == id ->
                                    copy.copy(collectionId = null)
                                else -> copy
                            }
                        }
                        if (mapped.isNotEmpty()) updated[vid] = mapped
                    }
                    updated
                },
                meta = { current ->
                    val copiesAfter = _savedCopies.value
                    val updated = LinkedHashMap<String, SavedSongMetadata>(current.size)
                    current.forEach { (vid, entry) ->
                        if (vid in forgetLegacyIds) return@forEach
                        val remaining = copiesAfter[vid].orEmpty()
                        val primary = remaining.firstOrNull()
                        val entryRemoved = entry.uri in removeAcrossAllUris || (vid to entry.uri) in unlinkPairs
                        when {
                            entryRemoved && primary == null -> Unit
                            entryRemoved && primary != null -> updated[vid] = entry.copy(uri = primary.uri)
                            else -> updated[vid] = entry
                        }
                    }
                    updated
                },
            )
        }
        forgetCollection(id)
        if (targetVideoIds.isNotEmpty()) pruneEmptyCollections(targetVideoIds)
        if (removedUris.isNotEmpty()) {
            com.music.bitchord.data.local.LocalLibraryCoordinator.onDownloadsDeleted(context, removedUris)
        }
        any
    }

    /** Every file URI referenced by any downloaded collection other than [excludingId] (excluding copies owned solely by [excludingId]). */
    internal fun otherCollectionUris(
        excludingId: String,
        collections: Map<String, SavedCollection>,
        saved: Map<String, String>,
        copies: Map<String, List<SavedCopy>>,
    ): Set<String> {
        val otherIds = collections.values
            .filter { it.id != excludingId }
            .flatMapTo(HashSet()) { it.videoIds }
        val uris = HashSet<String>(otherIds.size)
        otherIds.forEach { vid ->
            val vidCopies = copies[vid].orEmpty()
            val nonExcludedCopies = vidCopies.filter { it.collectionId != excludingId }
            if (nonExcludedCopies.isNotEmpty()) {
                nonExcludedCopies.forEach { uris += it.uri }
            } else if (vidCopies.isNotEmpty()) {
                // Another collection shares a single deduplicated file originally tagged with excludingId.
                vidCopies.forEach { uris += it.uri }
            } else {
                saved[vid]?.let(uris::add)
            }
        }
        return uris
    }

    /**
     * The tracks of release [id] whose file no other release lists.
     *
     * Compared by file as well as by id, because one file answers to two ids
     * when a music video was swapped for its catalogue track — see [remember].
     */
    internal fun tracksOnlyIn(
        id: String,
        collections: Map<String, SavedCollection>,
        saved: Map<String, String>,
    ): List<String> {
        val record = collections[id] ?: return emptyList()
        val others = collections.values.filter { it.id != id }.flatMapTo(HashSet()) { it.videoIds }
        val otherFiles = others.mapNotNullTo(HashSet()) { saved[it] }
        return record.videoIds.filter { it !in others && saved[it] !in otherFiles }
    }

    /**
     * How one downloaded playlist is addressed as a page of its own.
     *
     * Under `local:` deliberately: that prefix is how the rest of the app asks
     * "is this already on the device?", and it is what keeps the download button
     * off such a page's header and out of its menu. What it must not be taken
     * for is one of the two device *folders* — `local:downloads` and `local:all`
     * open the tabbed Songs / Artists / Albums view, and this opens a plain
     * track listing — so it gets a segment of its own rather than an id in the
     * same namespace.
     *
     * Built for playlists, which is why the word is in the prefix: a playlist's
     * tracks are off forty different releases and no tag on any of them names
     * it, so it is the one that needs a page. A downloaded album opens through
     * it as well, from its card on the Library's On Device shelf — the record
     * is the same either way — though the Albums tab still groups one up on
     * its own.
     */
    const val PLAYLIST_PREFIX = "local:playlist:"

    /** The page id for the release recorded under [id]. */
    fun pageIdFor(id: String): String = PLAYLIST_PREFIX + id

    /** The release [pageIdFor] built [browseId] from, or null if it didn't. */
    fun recordIdOf(browseId: String): String? =
        browseId.removePrefix(PLAYLIST_PREFIX).takeIf { it != browseId && it.isNotEmpty() && !it.startsWith("sp_local_") }

    /**
     * The playlists and albums downloaded whole, in name order, without their
     * tracks.
     *
     * What the Library page's On Device shelf draws a card from. Unlike
     * [collectionsAmong] there is no track list here to prune against — that
     * page never reads the folder — so this prunes against [onDisk] instead,
     * which drops a playlist once the last file recorded for it has been deleted
     * *through this app* and keeps the rest. That is the same claim [saved] makes
     * everywhere else, and opening the card is what settles it either way.
     *
     * It is also what keeps a playlist off the shelf between the tap that queues
     * it and the first track landing: [rememberCollection] writes the record at
     * the tap, and a playlist with nothing downloaded yet is not on the device.
     *
     * [onDisk] is a parameter for the same reason [collectionsAmong] takes its
     * songs: the rule is worth stating on a known folder rather than only on
     * whatever this process happens to have recorded.
     */
    internal fun pruneEmptyCollectionsMap(
        collections: Map<String, SavedCollection>,
        touchedVideoIds: Set<String>,
        onDisk: Map<String, String>,
        activeCollectionIds: Set<String> = emptySet(),
    ): Map<String, SavedCollection> {
        if (collections.isEmpty() || touchedVideoIds.isEmpty()) return collections
        val toRemove = collections.values.filter { record ->
            record.id !in activeCollectionIds &&
                record.videoIds.any { it in touchedVideoIds } &&
                record.videoIds.none { it in onDisk }
        }.map { it.id }
        if (toRemove.isEmpty()) return collections
        return collections - toRemove.toSet()
    }

    internal fun pruneEmptyCollections(touchedVideoIds: Set<String>) {
        if (touchedVideoIds.isEmpty() || _collections.value.isEmpty()) return
        val onDisk = _saved.value
        val activeIds = _active.value.keys
        val activeCollections = if (activeIds.isEmpty()) {
            emptySet()
        } else {
            _requested.value.entries
                .filter { (_, ids) -> ids.any { it in activeIds } }
                .mapTo(HashSet()) { it.key }
        }
        recordCollections { current ->
            pruneEmptyCollectionsMap(current, touchedVideoIds, onDisk, activeCollections)
        }
    }

    fun savedReleases(onDisk: Map<String, String> = _saved.value): List<SavedCollection> {
        if (_collections.value.isEmpty()) return emptyList()
        return _collections.value.values
            .filter { record -> record.videoIds.any { it in onDisk } }
            .sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    /**
     * The releases at least one of [songs] belongs to, each with its own tracks
     * picked out of that list.
     *
     * Given the page's own songs rather than reading the disk itself, because
     * the page has already done that work — every row in it is a file that was
     * there when it was taken — and a release is only worth drawing for the
     * tracks that survived. A release whose files have all been deleted from a
     * file manager therefore disappears from the page without anything having to
     * notice it went.
     *
     * The lookup goes through [saved] as well as by id because one file answers
     * to two of them: a music video is swapped for its catalogue track on the
     * way down (see [remember]) and the page keeps whichever of the pair it
     * listed first, which is not necessarily the id the release named.
     */
    fun collectionsAmong(songs: List<Song>): List<DownloadedCollection> {
        if (songs.isEmpty() || _collections.value.isEmpty()) return emptyList()
        val byId = songs.associateBy { it.videoId }
        val byUri = songs.mapNotNull { song -> song.localUri?.let { it to song } }.toMap()
        val uris = _saved.value
        return _collections.value.values
            .mapNotNull { record ->
                val tracks = record.videoIds
                    .mapNotNull { id -> byId[id] ?: uris[id]?.let(byUri::get) }
                    .distinctBy { it.localUri ?: it.videoId }
                if (tracks.isEmpty()) {
                    null
                } else {
                    DownloadedCollection(
                        id = record.id,
                        title = record.title,
                        subtitle = record.subtitle,
                        thumbnailUrl = record.thumbnailUrl ?: tracks.firstNotNullOfOrNull { it.thumbnailUrl },
                        playlist = record.playlist,
                        songs = tracks,
                    )
                }
            }
            .sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    internal val collectionLock = Any()
    internal val recordLock = Any()

    internal fun recordCollections(update: (Map<String, SavedCollection>) -> Map<String, SavedCollection>) =
        recordCollectionsImpl(update)

    internal fun remember(
        asked: Song,
        fetched: Song,
        uri: Uri,
        downloadFormat: String? = null,
        artworkUri: String? = null,
        relativeFolder: String = "",
        collectionId: String? = null,
        displayName: String? = null,
    ) = rememberImpl(asked, fetched, uri, downloadFormat, artworkUri, relativeFolder, collectionId, displayName)

    internal fun record(
        copies: (Map<String, List<SavedCopy>>) -> Map<String, List<SavedCopy>>,
        meta: (Map<String, SavedSongMetadata>) -> Map<String, SavedSongMetadata> = { it },
    ) = recordImpl(copies, meta)

    internal fun updateSavedSongMetadata(updated: Song, includeArtwork: Boolean = false) =
        updateSavedSongMetadataImpl(updated, includeArtwork)

    internal fun updateSavedSongsMetadata(updatedSongs: Collection<Song>, includeArtwork: Boolean = false) =
        updateSavedSongsMetadataImpl(updatedSongs, includeArtwork)

    /**
     * Extracts `(sampleRateHz, bitsPerSample)` from a persisted [downloadFormat] badge
     * such as `"FLAC • 96 kHz • 24-bit"`, `"OPUS • 48 kHz"`, or `"AAC • 44.1 kHz"`.
     */
    internal fun parseDownloadFormatSpecs(downloadFormat: String?): Pair<Int?, Int?> {
        if (downloadFormat.isNullOrBlank()) return null to null
        val khzMatch = DOWNLOAD_KHZ_REGEX.find(downloadFormat)
        val sampleRateHz = khzMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            ?.let { Math.round(it * 1_000.0).toInt() }
            ?.takeIf { it in 8_000..11_289_600 }
        val bitsMatch = DOWNLOAD_BITS_REGEX.find(downloadFormat)
        val bitsPerSample = bitsMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in 1..64 }
        return sampleRateHz to bitsPerSample
    }

    private val DOWNLOAD_KHZ_REGEX = Regex("""(\d+(?:\.\d+)?)\s*kHz""", RegexOption.IGNORE_CASE)
    private val DOWNLOAD_BITS_REGEX = Regex("""(\d+)\s*-?\s*bit""", RegexOption.IGNORE_CASE)

    private fun buildIndexedLookup(): Pair<Map<String, Song>, Map<String, Song>> {
        val indexed = LocalLibraryIndex.songs.value
        if (indexed.isEmpty()) return emptyMap<String, Song>() to emptyMap()
        val byUri = HashMap<String, Song>(indexed.size)
        val byPath = HashMap<String, Song>(indexed.size)
        for (s in indexed) {
            s.localUri?.let { byUri.putIfAbsent(it, s) }
            s.localPath?.let { byPath.putIfAbsent(it, s) }
        }
        return byUri to byPath
    }

    private data class DownloadFileProbe(
        val displayName: String? = null,
        val dateModifiedSeconds: Long? = null,
        val fastTags: FastAudioTagReader.FastTags? = null,
    )

    private val downloadProbeCache = java.util.concurrent.ConcurrentHashMap<String, DownloadFileProbe>()

    private fun probeUnindexedDownload(
        context: Context,
        uriString: String,
        uri: Uri,
        knownDisplayName: String?,
        dateModifiedHintSec: Long?,
        preQueriedDisplayName: String? = null,
        preQueriedDateModifiedSec: Long? = null,
    ): DownloadFileProbe {
        val effectiveHintSec = dateModifiedHintSec ?: preQueriedDateModifiedSec
        val cacheKey = "$uriString|${effectiveHintSec ?: 0L}"
        downloadProbeCache[cacheKey]?.let { return it }
        var displayName = preQueriedDisplayName?.takeIf { it.isNotBlank() }
            ?: knownDisplayName?.takeIf { it.isNotBlank() }
        var dateModifiedSec: Long? = preQueriedDateModifiedSec?.takeIf { it > 0L }
        val file = uri.takeIf { it.scheme == "file" }?.path?.let(::File)?.takeIf { it.isFile && it.canRead() }
        if (file != null) {
            if (displayName == null) displayName = file.name
            dateModifiedSec = file.lastModified().takeIf { it > 0L }?.div(1_000L)
        } else if (uri.scheme == "content" && (displayName == null || dateModifiedSec == null)) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.MediaStore.MediaColumns.DATE_MODIFIED),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: displayName
                        }
                        val modIdx = cursor.getColumnIndex(android.provider.MediaStore.MediaColumns.DATE_MODIFIED)
                        if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                            dateModifiedSec = cursor.getLong(modIdx).takeIf { it > 0L }
                        }
                    }
                }
            }
        }
        val ext = com.music.bitchord.data.local.AudioFileFormats.extensionOf(file?.name ?: displayName)
        val fast = if (ext in com.music.bitchord.data.local.AudioFileFormats.FAST_HEADER_EXTENSIONS) {
            if (file != null) {
                FastAudioTagReader.readFile(file)
            } else {
                runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FastAudioTagReader.readParcelFileDescriptor(pfd, ext)
                    }
                }.getOrNull() ?: runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        FastAudioTagReader.readStream(stream, ext)
                    }
                }.getOrNull()
            }
        } else null
        val probed = DownloadFileProbe(
            displayName = displayName,
            dateModifiedSeconds = dateModifiedSec,
            fastTags = fast,
        )
        if (downloadProbeCache.size >= 4_096) downloadProbeCache.clear()
        downloadProbeCache[cacheKey] = probed
        return probed
    }

    private fun buildDownloadedSong(
        context: Context,
        videoId: String,
        meta: SavedSongMetadata,
        uriString: String,
        uri: Uri,
        downloadFormat: String?,
        dateAddedSeconds: Long?,
        dateModifiedSeconds: Long?,
        knownDisplayName: String?,
        indexedByUri: Map<String, Song>,
        indexedByPath: Map<String, Song>,
        mediaStoreInfo: DownloadStore.MediaStoreFileInfo? = null,
    ): Song {
        val filePath = uri.takeIf { it.scheme == "file" }?.path
        val indexed = indexedByUri[uriString] ?: filePath?.let { indexedByPath[it] }
        val probe = if (indexed == null) {
            probeUnindexedDownload(
                context = context,
                uriString = uriString,
                uri = uri,
                knownDisplayName = knownDisplayName,
                dateModifiedHintSec = dateModifiedSeconds,
                preQueriedDisplayName = mediaStoreInfo?.displayName,
                preQueriedDateModifiedSec = mediaStoreInfo?.dateModifiedSeconds,
            )
        } else null
        val fast = probe?.fastTags
        val (badgeSr, badgeBps) = parseDownloadFormatSpecs(downloadFormat)
        val sr = indexed?.localSampleRateHz ?: fast?.sampleRateHz ?: badgeSr
        val bps = indexed?.localBitsPerSample ?: fast?.bitsPerSample ?: badgeBps
        val rawExt = com.music.bitchord.data.local.AudioFileFormats.extensionOf(filePath ?: probe?.displayName ?: mediaStoreInfo?.displayName)
        val formatToken = indexed?.localFormat
            ?: com.music.bitchord.data.local.AudioFileFormats.displayFormat(rawExt, fast?.codec)
            ?: downloadFormat?.substringBefore('•')?.trim()?.takeIf { it.isNotEmpty() }
            ?: rawExt.takeIf { it.isNotBlank() }
        val isHiRes = indexed?.sourceHiRes == true ||
            FastAudioTagReader.isHiResAudio(rawExt.ifBlank { formatToken }, sr, bps, fast?.codec ?: formatToken, fast?.isLossless)
        val resolvedModifiedSec = dateModifiedSeconds
            ?: indexed?.localDateModifiedSeconds
            ?: probe?.dateModifiedSeconds
            ?: mediaStoreInfo?.dateModifiedSeconds
        // Only store full filesystem paths in `localPath` — never a bare display filename,
        // which would pollute folder grouping and directory watchers.
        val resolvedPath = filePath ?: indexed?.localPath
        return Song(
            videoId = videoId,
            title = meta.title,
            artist = meta.artist,
            thumbnailUrl = meta.thumbnailUrl,
            durationText = meta.durationText,
            albumName = meta.albumName,
            localUri = uriString,
            localPath = resolvedPath,
            downloadFormat = downloadFormat,
            localDateAddedSeconds = dateAddedSeconds,
            localDateModifiedSeconds = resolvedModifiedSec,
            trackNumber = indexed?.trackNumber ?: fast?.trackNumber,
            localDiscNumber = indexed?.localDiscNumber ?: fast?.discNumber,
            localAlbumArtist = indexed?.localAlbumArtist ?: fast?.albumArtist,
            localGenre = indexed?.localGenre ?: fast?.genre,
            localYear = indexed?.localYear ?: fast?.year?.takeIf { it in 1000..2999 },
            releaseDate = indexed?.releaseDate ?: fast?.releaseDate ?: (indexed?.localYear ?: fast?.year?.takeIf { it in 1000..2999 })?.toString(),
            localSampleRateHz = sr,
            localBitsPerSample = bps,
            localChannels = indexed?.localChannels ?: fast?.channels,
            localFormat = formatToken,
            localFileSizeBytes = indexed?.localFileSizeBytes
                ?: filePath?.let { java.io.File(it).length().takeIf { len -> len > 0L } }
                ?: mediaStoreInfo?.sizeBytes?.takeIf { it > 0L },
            localReplayGainTrackDb = indexed?.localReplayGainTrackDb ?: fast?.replayGainTrackDb,
            localReplayGainAlbumDb = indexed?.localReplayGainAlbumDb ?: fast?.replayGainAlbumDb,
            localReplayGainTrackPeak = indexed?.localReplayGainTrackPeak ?: fast?.replayGainTrackPeak,
            localReplayGainAlbumPeak = indexed?.localReplayGainAlbumPeak ?: fast?.replayGainAlbumPeak,
            sourceHiRes = isHiRes,
        ).also { com.music.bitchord.playback.audio.ReplayGainStore.register(it) }
    }

    /** Returns all downloaded songs whose files still exist on disk. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun getDownloadedSongs(context: Context): List<Song> = withContext(Dispatchers.IO) {
        startupGate.awaitReady()
        val metaMap = _savedMetadata.value
        val allCopies = _savedCopies.value
        val copiesIndex = copiesIndexFor(allCopies)
        val displayNamesByUri = displayNamesByUri(allCopies)
        val (indexedByUri, indexedByPath) = buildIndexedLookup()

        val corruptedUnlinks = LinkedHashSet<Pair<String, String>>()
        val candidates = ArrayList<SavedSongMetadata>(metaMap.size)
        val seenUris = HashSet<String>(metaMap.size)

        for ((_, meta) in metaMap) {
            val copyFolder = allCopies[meta.videoId]?.firstOrNull { it.uri == meta.uri }?.relativeFolder
            if (isCorruptedDownloadPointer(
                    videoId = meta.videoId,
                    uriString = meta.uri,
                    expectedTitle = meta.title,
                    expectedArtist = meta.artist,
                    displayName = displayNamesByUri[meta.uri],
                    relativeFolder = copyFolder,
                    customTagged = meta.customTagged,
                    allCopies = allCopies,
                    allMeta = metaMap,
                    sharedCopiesForUri = copiesIndex.copiesByUri[meta.uri].orEmpty(),
                )
            ) {
                Log.w(TAG, "${meta.videoId} downloaded uri ${meta.uri} mismatches '${meta.title}'; unlinking pointer only")
                corruptedUnlinks.add(meta.videoId to meta.uri)
                continue
            }
            // A downloaded music video and the catalogue track it resolved to
            // are deliberately recorded as two ids for one file. Verify and
            // materialise that file once, not once per alias.
            if (!seenUris.add(meta.uri)) continue
            candidates.add(meta)
        }

        val mediaStoreBatch = DownloadStore.batchQueryMediaStore(context, candidates.map { it.uri })
        val verified = ArrayList<Triple<SavedSongMetadata, Uri, DownloadStore.MediaStoreFileInfo?>>(candidates.size)
        val missingPairs = LinkedHashSet<Pair<String, String>>()
        for (meta in candidates) {
            val uri = meta.uri.toUri()
            val expectedDisplayName = displayNamesByUri[meta.uri]
            val batchInfo = mediaStoreBatch[meta.uri]
            val exists = DownloadStore.isBatchMediaStoreHitValid(batchInfo, expectedDisplayName) ||
                DownloadStore.exists(context, uri, expectedDisplayName)
            if (exists) {
                verified.add(Triple(meta, uri, batchInfo))
            } else {
                // Prune only the missing copy; if another copy of this song
                // survives in another folder, keep the song alive.
                metaMap.filterValues { it.uri == meta.uri }.keys.forEach { vid ->
                    missingPairs.add(vid to meta.uri)
                }
            }
        }

        val migratedAddedByUri = mutableMapOf<String, Long>()
        val migratedFormatByUri = mutableMapOf<String, String>()
        val probeSemaphore = Semaphore(4)
        val built = coroutineScope {
            verified.map { (meta, uri, batchInfo) ->
                async(Dispatchers.IO) {
                    probeSemaphore.withPermit {
                        val fileModifiedMillis = uri.takeIf { it.scheme == "file" }
                            ?.path
                            ?.let(::File)
                            ?.lastModified()
                            ?.takeIf { it > 0 }
                        val (dateAddedSeconds, dateModifiedSeconds) = resolvedDownloadDates(
                            persistedAddedSeconds = meta.dateAddedSeconds,
                            fileModifiedMillis = fileModifiedMillis,
                        )
                        val migratedAdded = if (meta.dateAddedSeconds == null) dateAddedSeconds else null
                        val migratedFormat = if (meta.downloadFormat == null) {
                            legacyYoutubeDownloadBadge(context, uri)
                        } else null
                        val downloadFormat = meta.downloadFormat ?: migratedFormat
                        val song = buildDownloadedSong(
                            context = context,
                            videoId = meta.videoId,
                            meta = meta,
                            uriString = meta.uri,
                            uri = uri,
                            downloadFormat = downloadFormat,
                            dateAddedSeconds = dateAddedSeconds,
                            dateModifiedSeconds = dateModifiedSeconds,
                            knownDisplayName = displayNamesByUri[meta.uri],
                            indexedByUri = indexedByUri,
                            indexedByPath = indexedByPath,
                            mediaStoreInfo = batchInfo,
                        )
                        Triple(song, meta.uri to migratedAdded, meta.uri to migratedFormat)
                    }
                }
            }.map { it.await() }
        }
        val result = ArrayList<Song>(built.size)
        for ((song, addedPair, formatPair) in built) {
            result.add(song)
            addedPair.second?.let { migratedAddedByUri[addedPair.first] = it }
            formatPair.second?.let { migratedFormatByUri[formatPair.first] = it }
        }
        val pairsToUnlink = if (corruptedUnlinks.isEmpty()) missingPairs else corruptedUnlinks + missingPairs
        if (pairsToUnlink.isNotEmpty() || migratedAddedByUri.isNotEmpty() || migratedFormatByUri.isNotEmpty()) {
            record(
                copies = { current ->
                    if (pairsToUnlink.isEmpty()) {
                        current
                    } else {
                        val updated = LinkedHashMap<String, List<SavedCopy>>(current.size)
                        current.forEach { (vid, list) ->
                            val filtered = list.filterNot { (vid to it.uri) in pairsToUnlink }
                            if (filtered.isNotEmpty()) updated[vid] = filtered
                        }
                        updated
                    }
                },
                meta = { current ->
                    val copiesAfter = _savedCopies.value
                    val updated = LinkedHashMap<String, SavedSongMetadata>(current.size)
                    current.forEach { (vid, saved) ->
                        if ((vid to saved.uri) in pairsToUnlink) {
                            val primary = copiesAfter[vid].orEmpty().firstOrNull()
                            if (primary != null) {
                                updated[vid] = saved.copy(
                                    uri = primary.uri,
                                    dateAddedSeconds = saved.dateAddedSeconds ?: migratedAddedByUri[primary.uri],
                                    downloadFormat = saved.downloadFormat ?: migratedFormatByUri[primary.uri],
                                )
                            }
                        } else {
                            updated[vid] = saved.copy(
                                dateAddedSeconds = saved.dateAddedSeconds ?: migratedAddedByUri[saved.uri],
                                downloadFormat = saved.downloadFormat ?: migratedFormatByUri[saved.uri],
                            )
                        }
                    }
                    updated
                },
            )
        }
        result
    }

    /**
     * Returns the available files for one downloaded collection, in its saved
     * running order.
     *
     * Opening one downloaded playlist used to call [getDownloadedSongs] and
     * then build every saved collection merely to discard all but this one.
     * That makes the cost of opening a ten-track playlist proportional to the
     * listener's entire Downloads folder, including a ContentResolver open for
     * every recorded id.  The collection record already says exactly which
     * files can belong here, so only those files need to be verified.
     */
    suspend fun getCollectionSongs(context: Context, collectionId: String): List<Song> =
        withContext(Dispatchers.IO) {
            startupGate.awaitReady()
            val record = _collections.value[collectionId] ?: return@withContext emptyList()
            val metadata = _savedMetadata.value
            val saved = _saved.value
            val allCopies = _savedCopies.value
            val copiesIndex = copiesIndexFor(allCopies)
            val displayNames = displayNamesByUri(allCopies)
            val (indexedByUri, indexedByPath) = buildIndexedLookup()
            val metadataByUri = metadata.values.associateBy { it.uri }
            val seenUris = HashSet<String>()
            val candidates = ArrayList<Triple<String, String, SavedSongMetadata>>(record.videoIds.size)

            for (videoId in record.videoIds) {
                val uriString = saved[videoId] ?: metadata[videoId]?.uri ?: continue
                val meta = metadata[videoId] ?: metadataByUri[uriString] ?: continue
                val copyFolder = allCopies[videoId]?.firstOrNull { it.uri == uriString }?.relativeFolder
                if (isCorruptedDownloadPointer(
                        videoId = videoId,
                        uriString = uriString,
                        expectedTitle = meta.title,
                        expectedArtist = meta.artist,
                        displayName = displayNames[uriString],
                        relativeFolder = copyFolder,
                        customTagged = meta.customTagged,
                        allCopies = allCopies,
                        allMeta = metadata,
                        sharedCopiesForUri = copiesIndex.copiesByUri[uriString].orEmpty(),
                    )
                ) {
                    Log.w(TAG, "$videoId collection uri $uriString mismatches '${meta.title}'; unlinking pointer only")
                    forgetCopy(videoId, uriString, removeAcrossAllIds = false)
                    continue
                }
                if (!seenUris.add(uriString)) continue
                candidates.add(Triple(videoId, uriString, meta))
            }

            val mediaStoreBatch = DownloadStore.batchQueryMediaStore(context, candidates.map { it.second })
            val verified = ArrayList<Pair<Triple<String, String, SavedSongMetadata>, DownloadStore.MediaStoreFileInfo?>>(candidates.size)
            for (candidate in candidates) {
                val (_, uriString, _) = candidate
                val uri = uriString.toUri()
                val expectedDisplayName = displayNames[uriString]
                val batchInfo = mediaStoreBatch[uriString]
                val exists = DownloadStore.isBatchMediaStoreHitValid(batchInfo, expectedDisplayName) ||
                    DownloadStore.exists(context, uri, expectedDisplayName)
                if (!exists) {
                    // Both a video id and its catalogue replacement can name
                    // this file. Prune every alias now that the one disk check
                    // has established that the shared file is gone.
                    saved.filterValues { it == uriString }.keys.forEach(::forget)
                    continue
                }
                verified.add(candidate to batchInfo)
            }

            val probeSemaphore = Semaphore(4)
            coroutineScope {
                verified.map { (candidate, batchInfo) ->
                    val (videoId, uriString, meta) = candidate
                    async(Dispatchers.IO) {
                        probeSemaphore.withPermit {
                            val uri = uriString.toUri()
                            val fileModifiedMillis = uri.takeIf { it.scheme == "file" }
                                ?.path
                                ?.let(::File)
                                ?.lastModified()
                                ?.takeIf { it > 0 }
                            val (dateAddedSeconds, dateModifiedSeconds) = resolvedDownloadDates(
                                persistedAddedSeconds = meta.dateAddedSeconds,
                                fileModifiedMillis = fileModifiedMillis,
                            )
                            buildDownloadedSong(
                                context = context,
                                videoId = videoId,
                                meta = meta,
                                uriString = uriString,
                                uri = uri,
                                downloadFormat = meta.downloadFormat ?: legacyYoutubeDownloadBadge(context, uri),
                                dateAddedSeconds = dateAddedSeconds,
                                dateModifiedSeconds = dateModifiedSeconds,
                                knownDisplayName = displayNames[uriString],
                                indexedByUri = indexedByUri,
                                indexedByPath = indexedByPath,
                                mediaStoreInfo = batchInfo,
                            )
                        }
                    }
                }.map { it.await() }
            }
        }

    internal fun referencedPackageNames(
        saved: Map<String, String> = _saved.value,
        copies: Map<String, List<SavedCopy>> = _savedCopies.value,
    ): Set<String> = referencedPackageNamesImpl(saved, copies)

    internal suspend fun reclaimOrphanedPackages(context: Context) = reclaimOrphanedPackagesImpl(context)

    internal fun referencedArtworkNames(
        metadata: Map<String, SavedSongMetadata> = _savedMetadata.value,
        collections: Map<String, SavedCollection> = _collections.value,
    ): Set<String> = referencedArtworkNamesImpl(metadata, collections)

    internal suspend fun reclaimOrphanedArtwork(context: Context) = reclaimOrphanedArtworkImpl(context)

    internal fun String.toUri(): Uri = Uri.parse(this)

    // ---- Driven by DownloadService -----------------------------------------

    internal fun takeNext(): QueuedItem? = takeNextImpl()

    internal fun onRunning(videoId: String, job: Job) = onRunningImpl(videoId, job)

    internal fun onIdle(videoId: String) = onIdleImpl(videoId)

    internal fun busy(): Boolean = busyImpl()

    internal fun onStopped(context: Context) = onStoppedImpl(context)

    internal suspend fun run(
        context: Context,
        song: Song,
        origin: DownloadOrigin? = null,
    ) = runImpl(context, song, origin)

    internal suspend fun prepare(
        context: Context,
        song: Song,
        origin: DownloadOrigin? = null,
    ): Prepared = prepareImpl(context, song, origin)

    /**
     * What [prepare] worked out, ready for a transfer to be run against it.
     *
     * [videoId] rides along so a look-ahead can be checked against the track
     * actually taken off the queue: the two diverge whenever something is
     * cancelled while its route is being resolved, and a plan applied to the
     * wrong track would write one song's bytes under another's name.
     */
    internal class Prepared(
        val videoId: String,
        /** The catalogue track behind the row, which may not be the row. */
        val track: Song,
        /** Null when [alreadyAt] answered the question instead. */
        val route: Route?,
        /** A file already in Music that is this download, if there is one. */
        val alreadyAt: Uri?,
        val alreadyFolder: String? = null,
        val alreadyFormat: String? = null,
        val alreadyArtwork: String? = null,
        val alreadySameVideoId: Boolean = false,
        val alreadyDisplayName: String? = null,
    )

    /**
     * Fetch the bytes [plan] points at and publish them.
     *
     * Owns the destination from end to end: every exit out of here either
     * commits or aborts, so a caller is free to call it a second time with a
     * freshly resolved plan without the first attempt leaving anything behind.
     */
    /**
     * How many bytes apart the mid-transfer storage check runs.
     *
     * Frequent enough that a doomed album fails after megabytes rather than
     * gigabytes, rare enough that a `StatFs` per write chunk is not the cost of
     * the download.
     */
    internal const val SPACE_RECHECK_BYTES = 8L * 1024 * 1024


    /**
     * One resolved download: what to call the file, what to tell the store it
     * is, and how to fill it.
     *
     * Exists so [run] has one linear body rather than two nearly-identical
     * ones. Everything after the bytes are chosen — the duplicate check, the
     * pending row, the commit, the tagging, the abort on failure — is the same
     * work whichever server the audio came from, and the two routes differ only
     * in these four answers.
     */
    internal class Route(
        val extension: String,
        val mimeType: String,
        /** For the log line, so a download's provenance is on the record. */
        val describe: String,
        /** Short premium-rendition badge shown only in BitChord's Downloads list. */
        val downloadFormat: String? = null,
        val taggable: Boolean = true,
        val offlineHls: Manifest? = null,
        val write: suspend (OutputStream, (written: Long, total: Long) -> Unit) -> Unit,
    )

    /**
     * A stream that arrived as an index rather than as audio, and which of the
     * two index formats it is. Both are saved into the same offline package —
     * see [OfflineDash] — so [dash] only decides who does the parsing.
     */
    internal class Manifest(
        val url: String,
        val headers: Map<String, String>,
        val dash: Boolean = false,
    )


    internal fun estimatedKbps(totalBytes: Long?, durationSec: Int?): Int? =
        estimatedKbpsImpl(totalBytes, durationSec)

    fun dismissFailure(videoId: String) = dismissFailureImpl(videoId)

    internal const val BATCH_WORKERS = 4
    internal const val KEY_SAVED = "downloaded_tracks"
}
