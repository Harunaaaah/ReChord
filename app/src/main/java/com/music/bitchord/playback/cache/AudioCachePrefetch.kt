@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.music.bitchord.playback.cache

import com.music.bitchord.data.model.isYouTubeVideoId

import android.content.Context
import android.media.MediaDataSource
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import com.music.bitchord.R
import com.music.bitchord.data.StartupGate
import com.music.bitchord.data.TrackLog
import com.music.bitchord.playback.smart.AutomixAnalysisSource
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import java.io.IOException
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.DeviceCodecs
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import com.music.bitchord.playback.OriginalVersion
import com.music.bitchord.playback.crossfade.held
import com.music.bitchord.playback.mediaIdIn
import com.music.bitchord.playback.resolve.DirectSourceGate
import com.music.bitchord.playback.resolve.StreamChoice
import com.music.bitchord.playback.resolve.StreamContainer

/**
 * On-disk cache of the audio itself, and the read-ahead that fills it.
 *
 * Two problems, one cache:
 *
 *  - **Seeking.** Everything played is written to disk on the way through, so
 *    seeking back is always a file read. Seeking *forward* past what the
 *    player has buffered is the gap, and it closes once a track is on disk in
 *    full — which is why read-ahead fetches whole tracks rather than openings.
 *  - **Track changes.** The next track needs a stream URL resolved (an
 *    Innertube round trip, plus running YouTube's player JavaScript to
 *    de-obfuscate the `n` parameter) before its first byte can even be asked
 *    for. Fetching its opening ahead of time moves all of that off the gap
 *    between songs.
 *
 * The cache is keyed by videoId, not by URL: googlevideo URLs are single-use,
 * expire within hours, and differ between resolves of the same track, so
 * keying on them would cache every track afresh on every play. Because
 * [CacheDataSource] sits *outside* the resolving data source it sees the
 * original `bitchord://watch?v=<id>` request, and a cache hit never resolves a
 * URL at all.
 */

/**
 * Gets the queue ahead of the one playing warmed up, in play order.
 *
 * The first id gets the full treatment: its opening onto disk first, so
 * it can start the moment it's reached, then the rest of it, so that
 * seeking around it is a disk read from the first second it plays. Only
 * that one track — never the one playing, and never bytes for anything
 * further out. Media3 locks a cache entry to a single writer and the
 * player holds that lock for as long as it is streaming the track — a
 * fetch aimed at the same entry is quietly served from the network and
 * written nowhere, spending the listener's data to cache precisely
 * nothing. Caching a track before it is reached gets the same result
 * without the contention. And full-track bytes for tracks that may never
 * be reached would spend real mobile data on nothing.
 *
 * The next [QUEUE_LOOKAHEAD] ids past that one get a lighter treatment:
 * just their stream URL resolved and held in [StreamResolver]'s own
 * cache, not their bytes. That's the gap a fast run of skips actually
 * falls into — the queue moving faster than a single-track read-ahead can
 * follow it — and a resolve is cheap enough that warming several at once
 * costs nothing worth guarding.
 *
 * Called freely; a call naming the same queue as the one already running
 * is left alone, and a different one replaces it outright, since on a run
 * of skips only wherever the listener actually lands is worth chasing.
 */
internal fun AudioCache.prefetchQueueImpl(upcoming: List<AudioCache.Upcoming>) {
    if (isOffline()) {
        cancel()
        return
    }
    val mediaIds = upcoming.map { it.mediaId }
    if (mediaIds == pendingQueue) return
    android.util.Log.d("BCFetchDebug", "prefetchQueue: head ${pendingQueue.firstOrNull()} -> ${mediaIds.firstOrNull()}")
    pendingQueue = mediaIds
    // Both halves of the read-ahead below go through [StreamResolver],
    // which speaks YouTube ids and nothing else. A source-backed track
    // handed to it resolves to a failure, so filtering here saves a dead
    // round trip per queued track rather than changing any outcome —
    // read-ahead for those is a separate job, and their servers are
    // typically a good deal closer than googlevideo anyway.
    //
    val videoIds = mediaIds.filter { SourceRegistry.parseTrackKey(it) == null && it.isYouTubeVideoId() }
        // A track already on disk needs no reading ahead, and read-ahead
        // speaks only to googlevideo: warming one would spend mobile data
        // fetching a second copy of a file the listener deliberately saved,
        // then cache it under a key playback is never going to ask for —
        // it plays the download instead. See [Song.toMediaItem].
        .filter { !Downloads.hasSavedId(it) }
    // With substitution possible, only the *bytes* half drops out. Read-
    // ahead builds its own spec below from an id alone and carries none of
    // the title and artist a substitution is matched on — so it resolves
    // to YouTube and would write Opus bytes into the very entry playback
    // is about to fill from a higher-ranked source, under the same key, at
    // whatever offset each of them happened to reach. Reading ahead for a
    // track and then corrupting it is worse than not reading ahead at all.
    //
    // The URL half is a different matter and was thrown out with it, at
    // real cost. Warming [StreamResolver]'s own cache writes nothing to
    // disk and cannot corrupt anything, and it is the difference between
    // the fallback starting instantly and starting with a full client walk
    // — measured at 7.9s. Since the fallback now races the module lookup
    // rather than waiting behind it, that walk is what a track waits on
    // whenever the modules are slow, and warming it here is what makes the
    // race worth running at all.
    val substitutable = SourceResolver.canSubstituteForYouTube()
    // Edits further down the queue must not restart the work already
    // running for the next track to read ahead for.
    val sameHead = videoIds.firstOrNull() != null &&
        videoIds.firstOrNull() == pendingHead
    pendingHead = videoIds.firstOrNull()
    if (!sameHead) job?.cancel()
    if (!sameHead) job = videoIds.firstOrNull()?.let { next ->
        val target = upcoming.firstOrNull { it.mediaId == next }?.target
        // A track the listener reverted plays from its own `#original`
        // rendition — see [OriginalVersion] — while read-ahead builds its
        // spec from an id alone and so writes under the plain key. Every
        // byte of that would land in an entry playback is never going to
        // read, and pinning a substitute for it would pin a source it is
        // never going to use. The URL half below is still worth having: a
        // reverted track resolves through YouTube, which is what it warms.
        val pinnedToYouTube = OriginalVersion.isPinned(next)
        scope.launch {
            // With substitution on, the *bytes* half above used to be
            // switched off outright, and the paragraph explaining why is
            // still correct as far as it goes: read-ahead resolving to
            // YouTube on its own would write Opus into the entry a
            // higher-ranked source is about to fill.
            //
            // What it treated as impossible was knowing the answer in
            // advance. A quick source can be asked *here* — see
            // [SourceResolver.prefetchSubstitute] — and once its stream is
            // recorded in [StreamChoice], the question stops being open:
            // every later resolve for this track, read-ahead's own included,
            // is held to that one stream. Both writers then agree on the
            // file and on the `#alt` key it lands under, which is exactly
            // the condition the byte half was missing.
            //
            // A source that is disabled, doesn't have the track, or fails
            // leaves nothing pinned, and this falls through to the same
            // URL-only warm-up it did before — YouTube resolves the track at
            // playback time as usual.
            // Not over an entry YouTube's own bytes already fill, from an
            // earlier play: the player reads that head straight off disk,
            // and the pin would then stream the substitute after it. That
            // track's way up is the second look — see [heldByYouTube].
            val youTubeFilled = heldByYouTube(cacheKeyOf(Uri.parse("bitchord://watch?v=$next")))
            val fallbackWarm = if (substitutable && !pinnedToYouTube && !youTubeFilled) {
                launch(TrackLog.about(next)) {
                    delay(PREFETCH_DELAY_MS)
                    runCatching { StreamResolver.resolve(next) }
                }
            } else null
            // Already pinned by the look-ahead below, when this track was
            // still further down the queue: use it, so its bytes are read.
            val pinnedAhead = StreamChoice.of(next)?.takeIf {
                substitutable && StreamChoice.isSubstitute(next) && !StreamChoice.substitutesRefused(next) &&
                    SourceRegistry.permitsForPlayback(it.sourceConfigId)
            }?.also {
                // Pinned some tracks ago: start its clock again from here.
                StreamChoice.remember(next, it, substituted = true)
            }
            val warmed = if (pinnedAhead != null && !pinnedToYouTube && !youTubeFilled) {
                pinnedAhead
            } else if (substitutable && target != null && !pinnedToYouTube && !youTubeFilled) {
                val candidate = try {
                    SourceResolver.prefetchSubstitute(target)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    TrackLog.d(TAG, "warm-up substitute failed for $next: ${error.message}", about = next)
                    null
                }
                ensureActive()
                candidate?.takeIf {
                    pendingHead == next && !OriginalVersion.isPinned(next) &&
                        StreamChoice.of(next) == null &&
                        SourceRegistry.permitsForPlayback(it.sourceConfigId) &&
                        !heldByYouTube(cacheKeyOf(Uri.parse("bitchord://watch?v=$next")))
                }?.also { StreamChoice.remember(next, it, substituted = true) }
            } else {
                null
            }
            // Safe to fill for the same reason in both cases: either nothing
            // outranks YouTube and read-ahead is the only writer, or a
            // source has been pinned and every writer now resolves to it.
            val manifestStream = StreamChoice.of(next)?.let { StreamContainer.isManifest(it.url) } == true
            val cacheBytes = (!substitutable || warmed != null) && !pinnedToYouTube && !manifestStream
            if (warmed != null) fallbackWarm?.cancel()
            if (cacheBytes) {
                launch(TrackLog.about(next)) {
                    delay(PREFETCH_DELAY_MS)
                    fetch(next, 0, PRELOAD_BYTES)
                    fetchWhole(next)
                }
            }
            launch {
                delay(PREFETCH_DELAY_MS)
                for (id in videoIds.take(QUEUE_LOOKAHEAD + 1).let { if (cacheBytes) it.drop(1) else it }) {
                    // A track already pinned to another source has no use
                    // for a YouTube URL: nothing will ask for one, and
                    // minting it spends a client walk to fill a cache entry
                    // that is never read.
                    if (id == next && (warmed != null || fallbackWarm != null)) continue
                    runCatching { StreamResolver.resolve(id) }
                        .onFailure { TrackLog.d(TAG, "queue warm-up skipped $id: ${it.message}", about = id) }
                    delay(QUEUE_RESOLVE_STAGGER_MS)
                }
            }
        }
    }
    lookUpAhead(upcoming, videoIds, substitutable)
}


/**
 * Finds and pins the lossless source for the tracks after the next one, one
 * at a time, so each is already decided when the queue reaches it. Nothing
 * is read: a pinned source holds every later resolve for the track to that
 * one stream, see [StreamChoice].
 */
private fun AudioCache.lookUpAhead(upcoming: List<AudioCache.Upcoming>, videoIds: List<String>, substitutable: Boolean) {
    tailJob?.cancel()
    tailJob = null
    if (!substitutable) return
    val ids = videoIds.drop(1).filter { it != videoIds.first() }.distinct().take(SUBSTITUTE_LOOKAHEAD - 1)
    if (ids.isEmpty()) return
    tailJob = scope.launch {
        delay(PREFETCH_DELAY_MS)
        for (id in ids) {
            val target = upcoming.firstOrNull { it.mediaId == id }?.target ?: continue
            val watchKey = cacheKeyOf(Uri.parse("bitchord://watch?v=$id"))
            if (StreamChoice.of(id) != null || StreamChoice.substitutesRefused(id) ||
                OriginalVersion.isPinned(id) || heldByYouTube(watchKey)
            ) continue
            val candidate = try {
                SourceResolver.prefetchSubstitute(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                TrackLog.d(TAG, "look-ahead substitute failed for $id: ${error.message}", about = id)
                null
            }
            ensureActive()
            candidate?.takeIf {
                id in pendingQueue && StreamChoice.of(id) == null && !OriginalVersion.isPinned(id) &&
                    SourceRegistry.permitsForPlayback(it.sourceConfigId) && !heldByYouTube(watchKey)
            }?.also { StreamChoice.remember(id, it, substituted = true) }
            delay(QUEUE_RESOLVE_STAGGER_MS)
        }
    }
}


/**
 * Direct Source Stream's read-ahead: one track, the next, started once the
 * playing one is inside [DirectSourceGate.WINDOW_MS] of its transition.
 *
 * Resolves the track the way playback will — the addon first, YouTube when
 * no addon has it — pins the answer in [StreamChoice] so the player's own
 * open lands on the same stream, and caches the opening prefix chosen by
 * [directPreloadBytes] (4 MB on unmetered AutoMix, 1 MB otherwise). Only the
 * head: the player reads the rest itself a few seconds later, so fetching
 * more here would only download it twice.
 *
 * The pin is skipped when something is already pinned. The player may
 * have got there first and settled on YouTube after the addon timed out,
 * and an addon answer arriving late must not be written over that half-
 * filled entry — see [StreamChoice]. It reaches the track as an upgrade
 * instead, see [DirectSourceGate.startedOnYouTube].
 */
internal fun AudioCache.prefetchDirectImpl(upcoming: AudioCache.Upcoming) {
    if (isOffline()) {
        cancelDirect()
        return
    }
    directJob?.cancel()
    val id = upcoming.mediaId
    // A source-backed row resolves through its own source when opened, and
    // a downloaded or reverted track never reads this entry at all.
    if (SourceRegistry.parseTrackKey(id) != null ||
        !id.isYouTubeVideoId() ||
        Downloads.hasSavedId(id) || OriginalVersion.isPinned(id) ||
        StreamChoice.substitutesRefused(id)) {
        directJob = null
        directMediaId = null
        return
    }
    directMediaId = id
    directJob = scope.launch(TrackLog.about(id)) {
        val previous = StreamChoice.of(id)
        if (previous == null || StreamChoice.isYouTube(id)) {
            val addon = runCatching { DirectSourceGate.lookup(id, upcoming.target) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull()
            val stream = addon ?: runCatching {
                val url = StreamResolver.resolve(id)
                SourceStream(url, headers = StreamResolver.mediaHeadersFor(url))
            }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    TrackLog.d(TAG, "direct read-ahead could not resolve $id: ${it.message}", about = id)
                }
                .getOrNull()
                ?: return@launch
            if (StreamChoice.of(id) === previous) {
                // An addon pinned over YouTube's Opus from an earlier play
                // would have its head read straight off that Opus and its
                // rest streamed after it — see [settleDirectEntry]. The
                // Opus goes first, or the addon is not pinned at all and
                // playback's own open settles it.
                val key = cacheKeyOf(Uri.parse("bitchord://watch?v=$id"))
                if (addon != null && heldByYouTube(key)) dropYouTubeEntry(key, id)
                if (addon != null && heldByYouTube(key)) return@launch
                StreamChoice.remember(id, stream, substituted = addon != null)
                if (addon == null) DirectSourceGate.startedOnYouTube(id, upcoming.target)
            }
        }
        if (StreamChoice.of(id)?.let { StreamContainer.isManifest(it.url) } == true) return@launch
        val preloadBytes = directPreloadBytes(
            automixEnabled = AppSettings.smartFadeEnabled.value,
            metered = AppSettings.meteredConnection.value,
        )
        fetch(id, 0, preloadBytes)
    }
}

/** Drops [prefetchDirect]'s work for a track the queue has moved away from. */
internal fun AudioCache.cancelDirectImpl() {
    directJob?.cancel()
    directJob = null
    directMediaId = null
}


/**
 * Nothing to read ahead for once playback stops. The queue is cleared with
 * the job, so resuming starts the fetch again rather than being mistaken
 * for one already in hand.
 */
internal fun AudioCache.cancelImpl() {
    pendingQueue = emptyList()
    pendingHead = null
    job?.cancel()
    job = null
    tailJob?.cancel()
    tailJob = null
}

/**
 * Gets the whole of [videoId] onto disk, a range at a time.
 *
 * Progress is measured rather than assumed: a pass that caches nothing
 * means the entry is held by another writer — the listener has skipped
 * ahead and the player now owns this track — so there is no point hammering
 * it. A few spaced retries cover the hand-over, and then it is left alone.
 */
private suspend fun AudioCache.fetchWhole(videoId: String) {
    repeat(MAX_ATTEMPTS) {
        // The race this retry loop exists to cover is the *queue's own*:
        // cancelling [job] tells a blocking network read to stop, but that
        // takes until its next checkpoint, not instantly — so the walk
        // that lost the entry to the player can still be a retry or two
        // into asking for it again by the time [prefetchQueue] has moved
        // this track's job on to a different one. Re-checking here is
        // what makes that overlap cost one interrupted read instead of
        // up to four full ones: once this videoId is no longer the track
        // [pendingQueue] actually wants read ahead, every further attempt
        // is spent on a track something else now owns, and asking again
        // in five seconds would only be wrong for longer.
        if (pendingQueue.firstOrNull() != videoId) {
            TrackLog.d(TAG, "$videoId is no longer the read-ahead target; stopping", about = videoId)
            return
        }
        if (cacheWholeOnce(videoId)) return
        delay(RETRY_DELAY_MS)
    }
    TrackLog.d(TAG, "stopped short of caching $videoId in full", about = videoId)
}

/** @return true once every range of [videoId] is on disk. */
private suspend fun AudioCache.cacheWholeOnce(videoId: String): Boolean {
    val total = runCatching { StreamResolver.contentLength(videoId) }.getOrNull()
        ?: return false

    var position = 0L
    while (position < total) {
        // Checked per chunk, not just once per pass: a track long enough
        // to need several chunks can lose the race partway through one,
        // and a queue change mid-pass is exactly the "the player has it
        // now" case the guard in [fetchWhole] exists for.
        if (pendingQueue.firstOrNull() != videoId) return false
        val length = minOf(CHUNK_BYTES, total - position)
        if (cache.getCachedBytes(videoId, position, length) < length) {
            fetch(videoId, position, length)
            // Written nowhere means the entry is held elsewhere; the rest
            // of this pass would be just as wasted. See [fetch] for why
            // this can be true even though the fetch just above returned
            // without error.
            if (cache.getCachedBytes(videoId, position, length) < length) return false
        }
        position += length
    }
    return true
}

/**
 * Pulls [length] bytes of whatever [uri] names into the cache, under [uri]'s
 * own key rather than the plain videoId.
 *
 * For the opening of a rendition that is about to be swapped in — see
 * [PlaybackService][com.music.bitchord.playback.PlaybackService]'s audition.
 * A player preparing a progressive source has to parse the container from
 * byte zero before it can seek anywhere, and for a FLAC that is not a few
 * bytes: STREAMINFO, the seek table, the tags and an embedded cover can run
 * to hundreds of kilobytes. Measured here, the audition itself cached only
 * `[0, 8192)` before seeking away to the playing position, so the real
 * player's very first read after the swap — the one nothing can start
 * without — was a cache miss and a round trip to the CDN, in silence.
 *
 * Call it *before* the audition rather than alongside: Media3 locks a cache
 * entry to one writer, and two writers on the same rendition means one of
 * them spends the listener's data caching nothing.
 */
/**
 * What is actually on disk for [uri]'s rendition, as a log line.
 *
 * Here because "the audition cached it" is an assumption that has already
 * been wrong once, and the only place it can be checked is against the
 * cache itself: a swap that lands on bytes the audition was supposed to
 * have fetched looks, from the player's side, exactly like one that lands
 * on bytes it never reached.
 */
internal fun AudioCache.cachedSummaryImpl(uri: Uri): String {
    val key = keyFactory.buildCacheKey(DataSpec(uri))
    val spans = cache.getCachedSpans(key).filter { it.isCached }
    if (spans.isEmpty()) return "$key holds nothing"
    val total = spans.sumOf { it.length }
    val ranges = spans.sortedBy { it.position }
        .joinToString(" ") { "[${it.position},${it.position + it.length})" }
    return "$key holds ${total / 1024}kB in ${spans.size} spans: $ranges"
}

internal suspend fun AudioCache.warmRangeImpl(uri: Uri, position: Long, length: Long) {
    val key = keyFactory.buildCacheKey(DataSpec(uri))
    fetch(key, uri, position, length)
}



/**
 * Pulls [uri]'s recording onto disk under the plain YouTube key, so Smart
 * Fade has something to measure; sized by [analysisHeadSize].
 *
 * ## Why the analyzer has to ask for this
 *
 * Nothing else fetches a track's opening early enough. The analyzer can only
 * read bytes some other part of the app happened to write, at the offsets it
 * happened to need, and neither of the two writers produces a head in time:
 *
 *  - Read-ahead's *byte* half is switched off outright whenever source
 *    substitution is on — see [prefetchQueue] — so a track that has never
 *    been played holds nothing at all until it starts playing. Measured, the
 *    next track's analysis then lands eleven to forty seconds late, which is
 *    after the transition it was meant to inform and sometimes after the
 *    track has started.
 *  - A quality upgrade fetches its rendition from the swap point onward, so
 *    the upgraded copy's first seconds are a region nothing downloads on its
 *    own, and the copy it replaced is discarded. A track that plays lossless
 *    from the start is therefore permanently unmeasurable however long it
 *    sits in the cache.
 *
 * ## Why this one is safe when [prefetchQueue]'s bytes are not
 *
 * The hazard read-ahead was disabled over is a key that disagrees with its
 * contents. [keyFactory] decides between `videoId` and `videoId#alt` from
 * the *global* substitution setting rather than from what a request actually
 * resolved to, so a fetch built from an id alone — which always resolves to
 * YouTube, carrying none of the title and artist a substitution is matched
 * on — wrote Opus bytes into the entry playback was filling from another
 * source. That is what produced `No valid varint length mask found` at the
 * seam.
 *
 * Here the key is pinned to the plain videoId rather than derived, so the
 * bytes and the entry they land in are both unambiguously YouTube's, and the
 * `#alt` and `#<rendition>` entries are untouched. The analyzer reaches this
 * copy through [renditionsOf] and cross-checks its container duration before
 * borrowing a beat grid across renditions, so a substituted source that
 * turns out to be a different cut is caught there.
 *
 * ## Why it fetches once, at full size
 *
 * An earlier version started at a megabyte and grew the request on each
 * later call, so that a track whose first attempt did not decode was not
 * stuck forever. That cured the dead end and caused a worse fault: every
 * round resolves the stream again, and the second round skips what is
 * already cached and writes the *remainder of a different rendition* into the
 * same entry. See [analysisHeadSize].
 *
 * The dead end it was solving is now answered from the other side. A copy
 * that cannot be decoded is deleted rather than remembered — see
 * [discardBadRendition] — which both frees the entry and re-arms this, so the
 * retry is a clean pull instead of a larger read of the same bad bytes.
 *
 * A no-op for anything that isn't a YouTube-backed track.
 */
/**
 * Enough of a YouTube Opus head to decode the opening window
 * [com.music.bitchord.playback.smart.VersionAudioAligner] measures.
 */

/**
 * How many passes [awaitAnalysisHead] may start at a head. One is the
 * normal case; the rest exist for a round that ends part-written, which is
 * the failure worth spending a fetch on again.
 */
private const val MAX_ALIGNMENT_HEAD_ROUNDS = 3

/**
 * Gap kept before a retry claims the track again. Claiming and registering
 * the claim are two statements in [requestAnalysisHead]; without a gap, a
 * wait that looked between them could take the claim away and set off a
 * second fetch alongside the one it was trying to join.
 */
private const val HEAD_ROUND_SETTLE_MS = 500L

/**
 * Pulls the analysis head for [uri] if needed and waits until enough of
 * the opening is on disk to align two versions of a track.
 *
 * "Enough" is the whole opening a round asked for, or
 * [MIN_ALIGNMENT_PREFIX_BYTES] for a head that was grown elsewhere. What it
 * deliberately does *not* accept is part of a round that gave up halfway —
 * a head that decodes for a handful of seconds caps how far the two cuts
 * may be slid against each other, so a thirty-second difference comes back
 * as an eight-second search reporting whatever noise it found. Handing
 * that over as a measurement is how a swap ends up landing near the wrong
 * second while looking like it worked, so the wait pulls again instead.
 *
 * @return whether the opening is fully on disk, `false` once no further
 *   round can improve on it — the deadline passed, or
 *   [MAX_ALIGNMENT_HEAD_ROUNDS] rounds all came up short.
 */
internal suspend fun AudioCache.awaitAnalysisHeadImpl(uri: Uri, timeoutMs: Long = 20_000L): Boolean {
    if (!isCacheInitialized()) return false
    val videoId = uri.getQueryParameter("v") ?: return false
    if (alignmentHeadComplete(videoId)) return true
    val opus = Uri.parse(AutomixAnalysisSource.opusUri(videoId))
    // A previous round that wrote nothing would otherwise block retries
    // for the rest of the session.
    if (videoId !in analysisHeadsInFlight) {
        analysisHeads.remove(videoId)
    }
    requestAnalysisHead(opus)
    var rounds = 1
    var askedAt = SystemClock.elapsedRealtime()
    val deadline = askedAt + timeoutMs
    while (SystemClock.elapsedRealtime() < deadline) {
        if (alignmentHeadComplete(videoId)) return true
        if (videoId !in analysisHeadsInFlight) {
            if (rounds >= MAX_ALIGNMENT_HEAD_ROUNDS) return alignmentHeadComplete(videoId)
            val now = SystemClock.elapsedRealtime()
            if (now - askedAt >= HEAD_ROUND_SETTLE_MS) {
                // A round that got as far as its lock probe — the few
                // dozen kilobytes written before the stream underneath
                // them was refused — used to count as bytes on disk and
                // block every later attempt, so the wait sat out the
                // whole deadline against a head that was never going to
                // grow and the switch went ahead unaligned. Below
                // [MIN_ALIGNMENT_PREFIX_BYTES] there is nothing here a
                // measurement can act on, so the round may try again, and
                // each retry runs [clearPartialHead] first — which is what
                // keeps a part-written entry from splicing two encodings.
                // [MAX_ALIGNMENT_HEAD_ROUNDS] still bounds how often.
                if (alignmentPrefixBytes(videoId) < MIN_ALIGNMENT_PREFIX_BYTES) {
                    analysisHeads.remove(videoId)
                    requestAnalysisHead(opus)
                    rounds++
                }
                askedAt = now
            }
        }
        delay(40)
    }
    return alignmentHeadComplete(videoId)
}

/**
 * Whether [videoId]'s opening is as complete as it is ever going to be:
 * past [MIN_ALIGNMENT_PREFIX_BYTES], or as much as the round asked for once
 * that round has stopped writing.
 *
 * [analysisHeadWant] is what was actually asked for, recorded when it was
 * asked, because the wait cannot otherwise tell "finished" from "stopped
 * early" — both look like bytes on disk.
 */
internal fun AudioCache.alignmentHeadCompleteImpl(videoId: String): Boolean {
    val held = alignmentPrefixBytes(videoId)
    if (held >= MIN_ALIGNMENT_PREFIX_BYTES) return true
    val want = analysisHeadWant[videoId] ?: return false
    if (videoId in analysisHeadsInFlight) return false
    return held >= want
}

/**
 * The figure [VersionAudioAligner] opens by: the largest same-source
 * (non-`#alt`) copy when it is big enough to measure, and the largest copy
 * of any kind otherwise. A substitute can be a different cut of the same
 * song, so it is only worth waiting on when nothing else is on disk — and
 * asking the same question here as there is what makes "ready" mean
 * "openable with exactly these bytes".
 */
internal fun AudioCache.alignmentPrefixBytesImpl(videoId: String): Long {
    val watch = Uri.parse("bitchord://watch?v=$videoId")
    val opus = Uri.parse(AutomixAnalysisSource.opusUri(videoId))
    val renditions = renditionsOf(watch)
    val sameSource = renditions
        .filter { !it.key.endsWith("#alt") }
        .maxOfOrNull { it.cachedPrefix } ?: 0L
    if (sameSource >= MIN_ALIGNMENT_PREFIX_BYTES) return sameSource
    return maxOf(
        cachedPrefixBytes(opus),
        cachedPrefixBytes(watch),
        renditions.maxOfOrNull { it.cachedPrefix } ?: 0L,
    )
}

/**
 * Whether the copy the analyzer reads arrived. [alignmentHeadComplete] is no answer to that:
 * it also accepts another source's copy, which alignment can use and the analyzer cannot.
 */
private fun AudioCache.analysisHeadHeld(videoId: String): Boolean {
    val needed = analysisHeadNeeded(videoId, analysisHeadWant[videoId] ?: return false)
    return cache.getCachedLength(videoId, 0, needed) >= needed
}

/** [want] was sized without knowing the length when the stream would not say; a file is never longer than itself. */
private fun AudioCache.analysisHeadNeeded(videoId: String, want: Long): Long {
    val length = ContentMetadata.getContentLength(cache.getContentMetadata(videoId))
    return if (length > 0) minOf(want, length) else want
}

internal fun AudioCache.requestAnalysisHeadImpl(uri: Uri) {
    // Each of these gates used to stop a head dead with nothing in the
    // log to show for it: an unwired cache or upstream looked from the
    // outside exactly like a network that refuses everything.
    if (!isCacheInitialized()) {
        TrackLog.w(TAG, "analysis head for $uri not started: cache is not initialised")
        return
    }
    if (upstreamFactory == null) {
        TrackLog.w(TAG, "analysis head for $uri not started: no upstream yet")
        return
    }
    val videoId = uri.getQueryParameter("v") ?: return
    // A retry is never spent on a track whose round is still running.
    if (videoId in analysisHeadsInFlight) return
    // One round per track per session, and it is sized correctly up front
    // rather than grown into. See [analysisHeadSize] for why growing it was
    // the wrong shape. Only a round that failed is run again, a few times.
    if (analysisHeads.putIfAbsent(videoId, true) != null &&
        !headRetry.takeDue(videoId, SystemClock.elapsedRealtime()) { !isOffline() }
    ) return
    // Checked before the round is claimed, so the playback thread pays a set
    // lookup per tick rather than queueing coroutines four times a second on
    // top of a fetch that is still running.
    if (!analysisHeadsInFlight.add(videoId)) return
    scope.launch {
        try {
            val total = runCatching { StreamResolver.contentLength(videoId) }
                .onFailure {
                    TrackLog.w(TAG, "contentLength failed for $videoId: ${it.message}", videoId)
                }
                .getOrNull() ?: 0L
            val want = analysisHeadSize(total)
            analysisHeadWant[videoId] = want
            TrackLog.w(
                TAG,
                "analysis head round for $videoId: total=$total want=$want " +
                    "held=${alignmentPrefixBytes(videoId)}",
                videoId,
            )
            if (!clearPartialHead(videoId, want)) {
                TrackLog.w(TAG, "analysis head round for $videoId skipped: partial is held elsewhere", videoId)
                return@launch
            }
            fetch(
                cacheKey = videoId,
                // Do not inherit a JioSaavn/lossless StreamChoice from
                // playback. The base key is reserved for the lightweight
                // YouTube Opus copy used by Automix analysis.
                uri = Uri.parse(AutomixAnalysisSource.opusUri(videoId)),
                position = 0,
                length = want,
                pinKey = true,
            )
            if (alignmentPrefixBytes(videoId) < MIN_ALIGNMENT_PREFIX_BYTES) {
                // The plain Opus copy would not come: on the networks where
                // its googlevideo resolve fails it never does, while
                // playback of the very same track is unbothered because it
                // reads whichever source the substitution chose — which is
                // also exactly what the direction that *works* measures
                // against. So when the pinned copy comes up short, pull
                // that copy instead: alignment opens the fullest copy on
                // disk anyway, and a failed head here otherwise costs the
                // whole switch its smart align while the swap goes ahead
                // regardless.
                pull(
                    videoId,
                    Uri.parse("bitchord://watch?v=$videoId"),
                    0,
                    want,
                    /* pinKey = */ false,
                )
            }
            if (total > 0) recordContentLength(videoId, total)
            val held = alignmentPrefixBytes(videoId)
            if (held < MIN_ALIGNMENT_PREFIX_BYTES) {
                // The one line that says *this* fetch failed, as opposed to
                // the read-ahead chatter around it: every cause below
                // already logs its own message at debug, but nothing said
                // where a round ended or what it had to work with.
                TrackLog.w(
                    TAG,
                    "analysis head for $videoId came up short: " +
                        "held=$held want=$want total=$total " +
                        "(cause in the read-ahead lines around this one)",
                    videoId,
                )
            }
        } finally {
            analysisHeadsInFlight.remove(videoId)
            if (analysisHeadHeld(videoId)) {
                headRetry.forget(videoId)
            } else {
                headRetry.failed(videoId, SystemClock.elapsedRealtime(), offline = isOffline())
            }
        }
    }
}

/**
 * How much of a track to pull for the analyzer, decided once from its real
 * size.
 *
 * This used to start at a megabyte and grow by [HEAD_ESCALATION] on each
 * later call, which was the wrong shape for a reason this file documents
 * elsewhere — see [discardRendition]. Each round resolves the stream again,
 * and YouTube does not promise the same rendition twice. Round one wrote a
 * megabyte of one encoding; round two skipped what was already cached and
 * wrote the *remainder of a different one* into the same entry. The result is
 * a contiguous, correctly sized, complete-looking file that decodes for a few
 * seconds and then stops at the seam — which is exactly what two tracks were
 * observed doing, one decoding 14.4s of a 153s container and another 35.5s of
 * 211.5s, both while the cache called them complete.
 *
 * One resolve, one range, one encoding. [StreamResolver] has the length
 * already, from resolving the stream, so asking first costs nothing.
 */
private fun AudioCache.analysisHeadSize(total: Long): Long =
    if (total > 0) minOf(total, MAX_ANALYSIS_TRACK_BYTES) else MAX_ANALYSIS_HEAD_BYTES

/**
 * Makes sure [videoId]'s entry is either empty or already covers [want]
 * before anything writes to it.
 *
 * A part-filled entry is the seam hazard in [analysisHeadSize] waiting to
 * happen: whatever is there came from an earlier resolve — a fetch this
 * session cancelled, or a round from a build that still escalated — and
 * filling the gap would splice a second encoding onto it. Cheaper to throw
 * the prefix away and pull one clean copy.
 *
 * @return false when the caller should not fetch: either the entry is
 *   already complete enough, or it is held by a live reader and cannot be
 *   cleared, in which case writing would create the very seam this avoids.
 */
private fun AudioCache.clearPartialHead(videoId: String, want: Long): Boolean {
    val held = cache.getCachedBytes(videoId, 0, want)
    if (held <= 0L) return true
    if (held >= analysisHeadNeeded(videoId, want)) return false
    return runCatching { cache.removeResource(videoId) }
        .onSuccess {
            TrackLog.d(TAG, "cleared partial analysis head for $videoId ($held of $want)", about = videoId)
        }
        .onFailure {
            TrackLog.d(TAG, "partial head for $videoId is in use: ${it.message}", about = videoId)
        }
        .isSuccess
}

/**
 * Writes [videoId]'s real size into its cache metadata, which a bounded
 * fetch does not.
 *
 * Media3 records a resource's length from a response that describes the
 * whole resource. [requestAnalysisHead] asks for a megabyte, so the response
 * describes a megabyte, and the entry is left with no length at all — which
 * is not a cosmetic gap. Everything downstream divides by it: the analyzer
 * ranks renditions by how much *audio* each holds, so a length of zero makes
 * a freshly fetched head score zero seconds and lose to any sibling holding
 * a sliver of an unusable one. That is how a track whose opening had just
 * been downloaded went on reading as having nothing.
 *
 * Cheap because [StreamResolver] has the number already: it was read to
 * resolve the stream this fetch just pulled from.
 */
private fun AudioCache.recordContentLength(videoId: String, total: Long) {
    if (ContentMetadata.getContentLength(cache.getContentMetadata(videoId)) > 0) return
    if (total <= 0) return
    runCatching {
        cache.applyContentMetadataMutations(
            videoId,
            ContentMetadataMutations().apply { ContentMetadataMutations.setContentLength(this, total) },
        )
    }.onFailure { TrackLog.d(TAG, "could not record length for $videoId: ${it.message}", about = videoId) }
}


/**
 * Pulls [length] bytes of [videoId] from [position] into the cache.
 * [CacheWriter] fetches only the gaps, so a range already partly on disk —
 * from a track played earlier, or skipped back to — costs only the rest.
 */
private suspend fun AudioCache.fetch(videoId: String, position: Long, length: Long) =
    fetch(videoId, Uri.parse("bitchord://watch?v=$videoId"), position, length)

/**
 * [pinKey] forces the write to land under [cacheKey] instead of wherever
 * [keyFactory] would put it.
 *
 * Worth spelling out because the two are not otherwise the same thing:
 * [cacheKey] is only consulted for the "is this already here" check below,
 * while the entry actually written is chosen by [keyFactory] from the spec —
 * and [keyFactory] answers partly from the global substitution setting, not
 * from what this request resolves to. A caller that knows exactly what it is
 * fetching, as [requestAnalysisHead] does, is better off saying so than
 * letting a global decide on its behalf.
 */
private suspend fun AudioCache.fetch(
    cacheKey: String,
    uri: Uri,
    position: Long,
    length: Long,
    pinKey: Boolean = false,
) {
    if (upstreamFactory == null) return
    if (cache.getCachedBytes(cacheKey, position, length) >= length) return

    // A cheap first knock rather than the whole range on the door.
    // Losing this entry to another writer isn't something
    // [CacheDataSource] surfaces as a failure — it quietly falls through
    // to the network and hands the bytes to nobody, which looks exactly
    // like a real fetch until the write is checked afterwards, because
    // that check has always been the only way to tell "nobody's home"
    // from "got it". Measured without this: a read-ahead fetch that had
    // lost that race read a full [CHUNK_BYTES] from the network, found
    // nothing had landed, and paid that again on every one of
    // [MAX_ATTEMPTS] retries — nine megabytes for a track that was never
    // going to cache, because whoever held the entry held it the whole
    // time. A small probe reaches the same verdict for a fraction of
    // the cost, and only a probe that actually lands is worth following
    // with the rest of the range.
    if (length > LOCK_PROBE_BYTES) {
        pull(cacheKey, uri, position, LOCK_PROBE_BYTES, pinKey)
        if (cache.getCachedBytes(cacheKey, position, LOCK_PROBE_BYTES) < LOCK_PROBE_BYTES) return
    }
    pull(cacheKey, uri, position, length, pinKey)
}

/** The actual network pull behind [fetch], unconditional and unchecked. */
private suspend fun AudioCache.pull(cacheKey: String, uri: Uri, position: Long, length: Long, pinKey: Boolean) {
    val upstream = upstreamFactory ?: return

    // Whose track this is, taken off the URI rather than off [cacheKey]:
    // the key splits a track's renditions apart on purpose, and reading
    // ahead is the clearest case there is of work logged nowhere near the
    // track it is for. See [TrackLog.about].
    val about = mediaIdIn(uri)
    // Read-ahead is the app's largest consumer of bandwidth and, until this
    // line existed, its most invisible: whole tracks were pulled down while
    // a listener waited on a resolve for the track in front of them, and
    // nothing in the log said so. Bracketing it is what makes the overlap
    // between "reading ahead" and "waiting for sound" readable at all.
    val fetchStart = SystemClock.elapsedRealtime()
    TrackLog.d(TAG, "read-ahead fetching $cacheKey [$position, ${position + length})", about = about)

    val source = readAheadCacheFactory(upstream)
        .apply { if (pinKey) setCacheKeyFactory { cacheKey } }
        .createDataSource()
    val spec = DataSpec.Builder()
        .setUri(uri)
        .setPosition(position)
        .setLength(length)
        .build()
    val writer = CacheWriter(source, spec, /* temporaryBuffer = */ null, /* listener = */ null)

    runCatching {
        withContext(Dispatchers.IO) {
            // CacheWriter blocks in a read loop and checks this flag between
            // reads; cancelling the coroutine alone would leave it running.
            val handle = coroutineContext.job.invokeOnCompletion { writer.cancel() }
            try {
                writer.cache()
            } finally {
                handle.dispose()
            }
        }
    }.onFailure {
        // Expected on a skip, and never worth failing playback over — see
        // [readAheadCacheFactory] for why this is now also the ordinary
        // shape of losing the race to the player.
        TrackLog.d(TAG, "read-ahead stopped for $cacheKey: ${it.message}", about = about)
    }.onSuccess {
        TrackLog.d(
            TAG,
            "read-ahead fetched $cacheKey [$position, ${position + length}) in " +
                "${SystemClock.elapsedRealtime() - fetchStart}ms",
            about = about,
        )
    }
}
