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
import com.music.bitchord.playback.upgrade.QualityUpgrade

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

internal fun AudioCache.phoneKeyImpl(spec: androidx.media3.datasource.DataSpec): String =
    spec.uri.getQueryParameter("v")
        // A YouTube id can name several different recordings on disk: the
        // Opus rendition YouTube serves, whatever a source ranked above it
        // hands over instead — see [SourceResolver.substituteForYouTube] —
        // and the better copy that replaces *that* mid-track when one
        // turns up, see [QualityUpgrade]. Sharing one entry between them
        // survives neither a reorder nor a half-cached track: the next
        // play would serve a FLAC prefix and then stream Opus into the
        // middle of it. Each gets its own entry, and the duplication costs
        // a re-download rather than a corrupt file.
        //
        // Written as a `when` rather than a chain of `?.let`: the previous
        // form ended `cacheTag(...)?.let { return@let "$videoId#$it" }`,
        // where `return@let` binds to the *inner* lambda, not the outer
        // one it was meant for. The upgraded key was built, discarded as
        // an unused expression, and every upgraded track fell through to
        // the `#alt` entry belonging to the stream it had just replaced —
        // so a 320kbps AAC was written into the middle of a half-cached
        // WebM, which is the exact corruption the paragraph above exists
        // to prevent. It cost `IllegalStateException: No valid varint
        // length mask found` at the seam, and eight-second stalls before
        // that, when the swap blocked on a cache lock the outgoing reader
        // still held.
        ?.let { videoId ->
            val rendition = QualityUpgrade.cacheTag(spec.uri)
            val isVideoRow = spec.uri.getQueryParameter("m") == "1"
            when {
                rendition != null -> "$videoId#$rendition"
                isVideoRow -> videoId
                SourceResolver.canSubstituteForYouTube() ->
                    "$videoId#alt${atmosKeySuffix()}".let { completeSiblingImpl(videoId, it) ?: it }
                else -> completeSiblingImpl(videoId, videoId) ?: videoId
            }
        }
        // A source-backed track keys on the source and its track id alone.
        // The full URI would work but carries the title and artist used
        // for cross-source matching, and the same track queued from a row
        // that spelled either of them differently would then occupy a
        // second copy of itself on disk.
        ?: spec.uri.takeIf { it.authority == "source" }?.let { uri ->
            val source = uri.getQueryParameter("s")
            val track = uri.getQueryParameter("t")
            if (source != null && track != null) {
                // A stereo row picked by hand gets an entry of its own: the
                // shared one may hold the Atmos mix the addon used to send
                // for it — see [SourceResolver.MIX_PARAM].
                val stereo = uri.getQueryParameter(SourceResolver.MIX_PARAM) == SourceResolver.MIX_STEREO
                val base = if (stereo) "$source|$track#stereo" else "$source|$track"
                QualityUpgrade.cacheTag(uri)?.let { "$base#$it" } ?: base
            } else {
                null
            }
        }
        ?: spec.key
        ?: spec.uri.toString()

/**
 * The complete copy of [videoId] the cache holds under a sibling key, when
 * [preferred] — the key the current settings name — holds nothing at all.
 *
 * Which key a track lands under depends on settings that can change after
 * it was cached: ranking a source above YouTube, or turning Dolby Atmos
 * off, moves it from `videoId` to `videoId#alt` or `#alt-noatmos`, and
 * un-ranking it moves it back. Offline that made a track the Cached songs
 * folder lists — fully on disk — fail to play at all, because the player
 * asked for an empty entry and the network to fill it was not there.
 *
 * Only for a copy that is complete: a complete entry is never written to
 * again, so reading it cannot start the mixed-file seam [phoneKey] keeps
 * renditions apart to prevent.
 *
 * Online it depends on the direction. With a source ranked above YouTube
 * the preferred `#alt` key keeps its own rendition — falling back to the
 * plain entry would hand back a YouTube Opus copy in place of the better
 * one a source would resolve, and `#alt` against `#alt-noatmos` is the
 * Atmos setting itself. With nothing ranked above YouTube, the plain key
 * would only ever resolve the same YouTube stream, so a kept YouTube or
 * JioSaavn copy under `#alt` is taken online too. Measured: East Side Flow
 * cached under `#alt` while a source was ranked first, the source then
 * dropped — every online play re-resolved through InnerTubeX and wrote a
 * second, byte-identical 3.8 MB itag 251 file under the plain key, while
 * offline plays came straight off disk.
 */
internal fun AudioCache.completeSiblingImpl(videoId: String, preferred: String): String? {
    if (!isCacheInitialized()) return null
    // Ahead of the connectivity check, which is a binder call: nearly every
    // open is of an entry that already holds something.
    if (cache.getCachedSpans(preferred).isNotEmpty()) return null
    val siblings = listOf(videoId, "$videoId$ALT_SUFFIX", "$videoId$ALT_SUFFIX-noatmos")
        .filter { it != preferred }
    if (isOfflineImpl()) {
        val jioEnabled = isJioSaavnEnabled()
        val qobuzEnabled = isQobuzEnabled()
        val addonEnabled = hasEnabledAddon()
        return siblings.firstOrNull { key ->
            isCompleteImpl(key) && isAllowedCachedOriginImpl(
                origin = cachedOriginOf(key),
                jioSaavnEnabled = jioEnabled,
                allowOther = addonEnabled,
                qobuzEnabled = qobuzEnabled,
            )
        }
    }
    if (preferred != videoId) return null
    return siblings.firstOrNull { key -> isCompleteImpl(key) && isKeptOrigin(key) }
}

internal fun AudioCache.isAllowedCachedOriginImpl(
    origin: AudioCache.Origin?,
    jioSaavnEnabled: Boolean,
    allowOther: Boolean,
    qobuzEnabled: Boolean = false,
): Boolean = when (origin) {
    AudioCache.Origin.JIOSAAVN -> jioSaavnEnabled
    AudioCache.Origin.QOBUZ -> qobuzEnabled
    AudioCache.Origin.OTHER -> allowOther
    AudioCache.Origin.YOUTUBE, null -> true
}

internal fun AudioCache.isJioSaavnEnabled(): Boolean =
    SourceRegistry.currentConfigs().any { it.kind == SourceKind.JIOSAAVN && it.enabled }

private fun AudioCache.isQobuzEnabled(): Boolean =
    SourceRegistry.currentConfigs().any { it.kind == SourceKind.QOBUZ && it.enabled && it.isComplete }

private fun AudioCache.hasEnabledAddon(): Boolean =
    SourceRegistry.currentConfigs().any { it.kind == SourceKind.ADDON && it.enabled }

internal fun AudioCache.cachedOriginOf(key: String): AudioCache.Origin? = runCatching {
    cache.getContentMetadata(key).get(META_ORIGIN, null as String?)
}.getOrNull()?.let { name -> AudioCache.Origin.values().firstOrNull { it.name == name } }

/**
 * Whether [key]'s bytes came from YouTube or JioSaavn — see [Origin]. An
 * addon's file can sit under `#alt` too, as an Atmos or lossless rendition
 * kept from an earlier play, and is not taken here: with nothing ranked
 * above YouTube any more, the addon that served it is no longer one the
 * listener has asked to hear.
 */
private fun AudioCache.isKeptOrigin(key: String): Boolean = runCatching {
    val origin = cache.getContentMetadata(key).get(META_ORIGIN, null as String?)
    origin == AudioCache.Origin.YOUTUBE.name
}.getOrDefault(false)

/**
 * Who filled the entry the player reads [uri] from, as [recordServed]
 * tagged it — null when nothing is cached for it, or the tag is missing.
 *
 * The one record of a track's provenance that outlives the process.
 * [StreamChoice] answers the same question only for a track resolved in
 * this one, and a track replayed from disk after a restart is never
 * resolved at all.
 */
internal fun AudioCache.originOfImpl(uri: Uri): AudioCache.Origin? {
    if (!isCacheInitialized() || uri.scheme != "bitchord") return null
    val key = keyFactory.buildCacheKey(DataSpec(uri))
    return runCatching { cache.getContentMetadata(key).get(META_ORIGIN, null as String?) }
        .getOrNull()
        ?.let { name -> AudioCache.Origin.values().firstOrNull { it.name == name } }
}

/**
 * Whether [key] already holds bytes of YouTube's own stream.
 *
 * Such an entry may only be finished by YouTube. [CacheDataSource] serves
 * what is on disk without a resolve and calls the resolver only where the
 * bytes run out, so any other source answering that call is a different
 * file streamed into the middle of a WebM — the corruption [StreamChoice]
 * exists to prevent, reachable whenever [StreamChoice] has nothing to say:
 * after a restart, or once its choice has expired.
 */
internal fun AudioCache.heldByYouTubeImpl(key: String?): Boolean {
    if (key == null || !isCacheInitialized()) return false
    return runCatching {
        cache.getCachedSpans(key).isNotEmpty() &&
            cache.getContentMetadata(key).get(META_ORIGIN, null as String?) == AudioCache.Origin.YOUTUBE.name
    }.getOrDefault(false)
}

/** Whether every byte of the entry [key] is on disk. */
internal fun AudioCache.isCompleteImpl(key: String): Boolean = runCatching {
    val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
    length > 0 && cache.isCached(key, 0, length)
}.getOrDefault(false)

/**
 * Whether the device has no usable connection right now. Asked by the
 * places that must behave differently offline — choosing a cache entry,
 * and deciding whether a failed read means the bytes on disk are bad.
 */
internal fun AudioCache.isOfflineImpl(): Boolean {
    if (!isAppContextInitialized()) return false
    val connectivity = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
    val capabilities = runCatching { connectivity.getNetworkCapabilities(connectivity.activeNetwork) }
        .getOrNull()
    return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
}

/**
 * Splits the `#alt` bucket in two along whatever this process currently
 * believes about Dolby Atmos, so a listener who turns the setting off
 * cannot be handed an Atmos file back out of the cache.
 *
 * Without this, `#alt` names one entry regardless of which rendition of
 * "not YouTube" ended up in it, and [CacheDataSource] answers from that
 * entry without ever calling the resolver — see the class doc. A track
 * first played with Atmos on writes an Atmos file under `#alt`; turning
 * the setting off changes nothing about that file, so the very next play
 * of the same track reads it straight off disk, atmosAllowed check and
 * all, because the check lives in [ModuleSource.unplayable] and that code
 * never runs. The suffix means "atmos off" resolves and caches under a
 * key the "atmos on" file was never written to, so the setting actually
 * takes effect on replay; flipping back on reads the original file again
 * rather than re-fetching it.
 */
private fun AudioCache.atmosKeySuffix(): String =
    if (DeviceCodecs.atmosWanted) "" else "-noatmos"
