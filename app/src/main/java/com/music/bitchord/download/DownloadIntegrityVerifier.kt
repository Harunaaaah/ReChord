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


/**
 * The file saved for [videoId], or null — pruning the record if the file
 * has been deleted from under it.
 *
 * Touches the filesystem, so call it off the main thread.
 */
internal suspend fun Downloads.savedUriImpl(context: Context, videoId: String): Uri? = withContext(Dispatchers.IO) {
    startupGate.awaitReady()
    val copies = _savedCopies.value[videoId].orEmpty()
    if (copies.isNotEmpty()) {
        for (copy in copies) {
            val uri = copy.uri.toUri()
            if (DownloadStore.exists(context, uri, copy.displayName)) return@withContext uri
            Log.d(TAG, "$videoId copy ${copy.uri} is gone; pruning it")
            forgetCopy(videoId, copy.uri)
        }
        return@withContext null
    }
    val recorded = _saved.value[videoId] ?: return@withContext null
    val uri = recorded.toUri()
    if (DownloadStore.exists(context, uri)) return@withContext uri
    Log.d(TAG, "$videoId was downloaded but the file is gone; forgetting it")
    forget(videoId)
    null
}

/**
 * True when [uriString] names a `file://` path that is not there.
 *
 * Deliberately answers only for `file://`, and deliberately cheaply: this is
 * called from [Song.toMediaItem], which runs on the main thread once per
 * item for a whole queue. A `stat` is a few microseconds and safe at that
 * rate; the `openFileDescriptor` a `content://` uri would need is a binder
 * round trip, and three hundred of those while building a queue is a frame
 * budget gone. Stale `content://` records are left to
 * [PlaybackService.recoverFrom], which catches every scheme at the moment a
 * read actually fails and costs nothing until then.
 *
 * False for anything unparseable, which keeps "I could not tell" out of the
 * "the file is missing" answer — the caller drops a uri on a true here.
 */
internal fun Downloads.isMissingLocalFileImpl(uriString: String): Boolean {
    if (!uriString.startsWith("file://")) return false
    val path = runCatching { uriString.toUri().path }.getOrNull() ?: return false
    return !File(path).exists()
}


internal fun Downloads.copiesIndexForImpl(allCopies: Map<String, List<SavedCopy>>): Downloads.CopiesUriIndex {
    val existing = cachedCopiesIndex
    if (existing != null && existing.sourceCopies === allCopies) return existing
    val byUri = HashMap<String, MutableList<Pair<String, SavedCopy>>>(allCopies.size)
    for ((id, list) in allCopies) {
        for (copy in list) {
            byUri.getOrPut(copy.uri) { mutableListOf() }.add(id to copy)
        }
    }
    return Downloads.CopiesUriIndex(allCopies, byUri).also { cachedCopiesIndex = it }
}

internal fun Downloads.savedUriSetFor(saved: Map<String, String>): Set<String> {
    val existing = cachedSavedUriSet
    if (existing != null && existing.first === saved) return existing.second
    val uris = HashSet<String>(saved.size).apply { addAll(saved.values) }
    cachedSavedUriSet = saved to uris
    return uris
}

internal fun Downloads.verifiedSavedUriImpl(
    videoId: String,
    expectedTitle: String? = null,
    expectedArtist: String? = null,
): String? {
    startupGate.awaitReady()
    val meta = _savedMetadata.value[videoId]
    val skipIdentityCheck = meta?.customTagged == true
    val titleToCheck = expectedTitle?.takeIf { it.isNotBlank() } ?: meta?.title
    val artistToCheck = expectedArtist?.takeIf { it.isNotBlank() } ?: meta?.artist
    val allCopies = _savedCopies.value
    val allMeta = _savedMetadata.value
    val copiesIndex = copiesIndexFor(allCopies)
    val copies = allCopies[videoId].orEmpty()
    if (copies.isNotEmpty()) {
        for (copy in copies) {
            if (isMissingLocalFile(copy.uri)) {
                Log.d(TAG, "$videoId copy ${copy.uri} is gone; pruning it")
                forgetCopy(videoId, copy.uri)
                continue
            }
            if (isCorruptedDownloadPointer(
                    videoId = videoId,
                    uriString = copy.uri,
                    expectedTitle = titleToCheck,
                    expectedArtist = artistToCheck,
                    displayName = copy.displayName,
                    relativeFolder = copy.relativeFolder,
                    customTagged = skipIdentityCheck,
                    allCopies = allCopies,
                    allMeta = allMeta,
                    sharedCopiesForUri = copiesIndex.copiesByUri[copy.uri].orEmpty(),
                )
            ) {
                Log.w(TAG, "$videoId copy ${copy.uri} mismatches '$titleToCheck'; unlinking pointer only")
                forgetCopy(videoId, copy.uri, removeAcrossAllIds = false)
                continue
            }
            return copy.uri
        }
        return null
    }
    val recorded = _saved.value[videoId] ?: return null
    if (isMissingLocalFile(recorded)) {
        Log.d(TAG, "$videoId was downloaded but the file is gone; forgetting it")
        forget(videoId)
        return null
    }
    if (isCorruptedDownloadPointer(
            videoId = videoId,
            uriString = recorded,
            expectedTitle = titleToCheck,
            expectedArtist = artistToCheck,
            displayName = null,
            relativeFolder = null,
            customTagged = skipIdentityCheck,
            allCopies = allCopies,
            allMeta = allMeta,
            sharedCopiesForUri = copiesIndex.copiesByUri[recorded].orEmpty(),
        )
    ) {
        Log.w(TAG, "$videoId saved uri $recorded mismatches '$titleToCheck'; unlinking pointer only")
        forgetCopy(videoId, recorded, removeAcrossAllIds = false)
        return null
    }
    return recorded
}

/**
 * Verifies a [Song.localUri] carried on a row before playback binds it.
 * Local-folder tracks not tracked in Downloads pass through once file existence
 * is verified; downloaded tracks undergo full identity verification so a
 * cross-linked download pointer cannot bypass [verifiedSavedUri].
 */
internal fun Downloads.verifiedLocalUriImpl(
    videoId: String,
    localUri: String,
    expectedTitle: String? = null,
    expectedArtist: String? = null,
): String? {
    if (isMissingLocalFile(localUri)) return null
    startupGate.awaitReady()
    val savedMap = _saved.value
    val allCopies = _savedCopies.value
    val allMeta = _savedMetadata.value
    val copiesIndex = copiesIndexFor(allCopies)
    val isTrackedDownload = videoId in savedMap ||
        videoId in allCopies ||
        videoId in allMeta ||
        localUri in copiesIndex.copiesByUri ||
        localUri in savedUriSetFor(savedMap) ||
        extractOfflinePackageDir(decodePercentSafe(localUri.substringBefore('?').substringBefore('#'))) != null ||
        localUri.contains("/files/downloads/", ignoreCase = true)
    if (!isTrackedDownload) return localUri
    val meta = allMeta[videoId]
    val skipIdentityCheck = meta?.customTagged == true
    val titleToCheck = expectedTitle?.takeIf { it.isNotBlank() } ?: meta?.title
    val artistToCheck = expectedArtist?.takeIf { it.isNotBlank() } ?: meta?.artist
    val copy = allCopies[videoId]?.firstOrNull { it.uri == localUri }
    if (isCorruptedDownloadPointer(
            videoId = videoId,
            uriString = localUri,
            expectedTitle = titleToCheck,
            expectedArtist = artistToCheck,
            displayName = copy?.displayName,
            relativeFolder = copy?.relativeFolder,
            customTagged = skipIdentityCheck,
            allCopies = allCopies,
            allMeta = allMeta,
            sharedCopiesForUri = copiesIndex.copiesByUri[localUri].orEmpty(),
        )
    ) {
        Log.w(TAG, "$videoId localUri $localUri mismatches '$titleToCheck'; unlinking pointer only")
        forgetCopy(videoId, localUri, removeAcrossAllIds = false)
        return null
    }
    return localUri
}

/**
 * Decides whether a tracked download pointer is corrupted and safe to unlink.
 * Always checks [savedUriMatchesSong] first so legitimate video+catalogue aliases
 * sharing one URI never unlink each other; only when the URI does NOT match this
 * song's identity does it inspect [anotherIdMatchesUri] (even for customTagged rows)
 * and artist-in-path mismatch checks.
 */
internal fun Downloads.isCorruptedDownloadPointerImpl(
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
): Boolean {
    if (savedUriMatchesSong(
            uriString = uriString,
            expectedTitle = expectedTitle,
            expectedArtist = expectedArtist,
            displayName = displayName,
            videoId = videoId,
            relativeFolder = relativeFolder,
        )
    ) {
        return false
    }
    if (anotherIdMatchesUri(
            videoId = videoId,
            uri = uriString,
            copies = allCopies,
            metadata = allMeta,
            expectedTitle = expectedTitle,
            expectedArtist = expectedArtist,
            sharedCopiesForUri = sharedCopiesForUri,
        )
    ) {
        return true
    }
    if (customTagged) return false
    val fileName = extractFilenameForIdentity(uriString, displayName)
    if (fileName.equals("playlist.m3u8", ignoreCase = true)) {
        // An aliased video/catalogue pair can share an offline-hls/dash package
        // named by the sibling id's hash; without a different-song owner above, keep it.
        return false
    }
    return isClearWrongFileMismatch(
        uriString = uriString,
        expectedTitle = expectedTitle,
        expectedArtist = expectedArtist,
        displayName = displayName,
        videoId = videoId,
        relativeFolder = relativeFolder,
        uriOwnedByAnotherId = { false },
    )
}

internal fun Downloads.extractOfflinePackageDir(decodedUri: String): String? {
    for (marker in listOf("/offline-hls/", "/offline-dash/")) {
        val idx = decodedUri.indexOf(marker, ignoreCase = true)
        if (idx >= 0) {
            val dir = decodedUri.substring(idx + marker.length).substringBefore('/')
            if (dir.isNotBlank()) return dir
        }
    }
    return null
}

/**
 * Checks whether a saved download's filename (or [displayName]) plausibly belongs to
 * [expectedTitle]. Fails open on opaque URIs (unlabelled `content://`, raw `videoId`
 * filenames, or blank titles) so legitimate downloads are never rejected, while
 * catching cross-linked wrong-song pointers like GitHub issue #80 and mismatched
 * offline-hls/offline-dash package directories.
 */
internal fun Downloads.savedUriMatchesSongImpl(
    uriString: String,
    expectedTitle: String?,
    expectedArtist: String? = null,
    displayName: String? = null,
    videoId: String? = null,
    relativeFolder: String? = null,
): Boolean {
    val title = expectedTitle?.trim().orEmpty()
    if (title.isEmpty()) return true
    val fileName = extractFilenameForIdentity(uriString, displayName) ?: return true
    if (fileName.equals("playlist.m3u8", ignoreCase = true)) {
        val decoded = decodePercentSafe(uriString.substringBefore('?').substringBefore('#'))
        val dirName = extractOfflinePackageDir(decoded)
        if (dirName != null && !videoId.isNullOrBlank()) {
            return dirName.equals(offlinePackageDirName(videoId), ignoreCase = true)
        }
        return true
    }

    val rawStem = stripAudioExtension(fileName).trim()
    if (rawStem.isEmpty()) return true
    if (!videoId.isNullOrBlank() && rawStem.equals(videoId, ignoreCase = true)) return true

    val cleanedStem = rawStem
        .replace(LEADING_TRACK_PREFIX_REGEX, "")
        .replace(COLLISION_SUFFIX_REGEX, "")
        .trim()
    if (cleanedStem.isEmpty()) return true

    val titleCoreRaw = stripTitlePackaging(title)
    val compactCore = compactIdentity(titleCoreRaw)
    val compactFull = compactIdentity(title)
    val compactStem = compactIdentity(cleanedStem)
    if (compactCore.isEmpty() || compactStem.isEmpty()) return true

    if (compactStem.contains(compactCore)) return true
    if (compactFull.isNotEmpty() && compactStem.contains(compactFull)) return true
    if (compactStem.length >= 4 &&
        compactStem.length * 4 >= compactCore.length * 3 &&
        compactCore.contains(compactStem)
    ) return true

    // Handle UTF-8 filename truncation (either whole stem or the title segment after " - ").
    if (compactCore.length >= 6) {
        if (compactStem.length >= 6 && compactCore.startsWith(compactStem)) return true
        for (segment in cleanedStem.split(" - ")) {
            val segCompact = compactIdentity(segment)
            if (segCompact.length >= 6 && compactCore.startsWith(segCompact)) return true
        }
    }

    // Use ONLY core title tokens (excluding bracketed packaging like "(Official Audio)")
    // and require a strict majority (> 50%) so single shared words like "Bad" in
    // "Bad Guy" vs "Bad Habits" cannot pass.
    val coreTokens = identityTokens(titleCoreRaw)
    val significantTitleTokens = coreTokens.filterNot { it in IDENTITY_STOPWORDS }
    val effectiveTitleTokens = significantTitleTokens.ifEmpty { coreTokens }.distinct()
    if (effectiveTitleTokens.isEmpty()) return true

    val stemTokens = identityTokens(cleanedStem).toSet()
    if (significantTitleTokens.isNotEmpty()) {
        val matched = effectiveTitleTokens.count { it in stemTokens }
        if (matched * 2 > effectiveTitleTokens.size) return true
    }
    // Cross-script localized titles (e.g. file saved as "01 - LiSA - 紅蓮華.flac" or
    // "{albumartist}/{album}/{title}" -> "LiSA/LEO-NiNE/紅蓮華.flac" while YouTube later
    // returns romanized "Gurenge" by "LiSA"): if the artist matches the filename stem OR
    // parent folder path AND the title & stem carry different scripts, accept safely.
    val artistSearchScope = artistContextCompact(cleanedStem, relativeFolder, uriString)
    if (!expectedArtist.isNullOrBlank() &&
        artistAppearsInStem(expectedArtist, artistSearchScope) &&
        hasDifferentScript(titleCoreRaw, cleanedStem, expectedArtist)
    ) {
        return true
    }
    return false
}

/**
 * Decides whether a saved copy is unmistakably a cross-linked wrong-song file (safe to
 * unlink automatically) vs. a legacy pre-update download whose title was edited by the user
 * in the tag editor before [SavedSongMetadata.customTagged] existed.
 *
 * Returns true ONLY when the filename mismatches [expectedTitle] AND either:
 *  - another saved `videoId` sharing this exact URI matches the filename, OR
 *  - neither the filename stem nor its parent folder path names [expectedArtist]
 *    (supporting `{albumartist}/{album}/{title}` templates as well as `Artist - Title`).
 */
internal fun Downloads.isClearWrongFileMismatchImpl(
    uriString: String,
    expectedTitle: String?,
    expectedArtist: String? = null,
    displayName: String? = null,
    videoId: String? = null,
    relativeFolder: String? = null,
    uriOwnedByAnotherId: Boolean = false,
): Boolean = isClearWrongFileMismatch(
    uriString = uriString,
    expectedTitle = expectedTitle,
    expectedArtist = expectedArtist,
    displayName = displayName,
    videoId = videoId,
    relativeFolder = relativeFolder,
    uriOwnedByAnotherId = { uriOwnedByAnotherId },
)

internal fun Downloads.isClearWrongFileMismatchImpl(
    uriString: String,
    expectedTitle: String?,
    expectedArtist: String? = null,
    displayName: String? = null,
    videoId: String? = null,
    relativeFolder: String? = null,
    uriOwnedByAnotherId: () -> Boolean,
): Boolean {
    if (savedUriMatchesSong(uriString, expectedTitle, expectedArtist, displayName, videoId, relativeFolder)) {
        return false
    }
    if (uriOwnedByAnotherId()) return true
    val artist = expectedArtist?.trim().orEmpty()
    if (artist.isEmpty()) return false
    val fileName = extractFilenameForIdentity(uriString, displayName) ?: return false
    val cleanedStem = stripAudioExtension(fileName)
        .replace(LEADING_TRACK_PREFIX_REGEX, "")
        .replace(COLLISION_SUFFIX_REGEX, "")
        .trim()
    // If the filename or parent folder path still names the same artist and no other
    // videoId owns the URI, treat it as a legacy user-retitled file rather than unlinking.
    val artistSearchScope = artistContextCompact(cleanedStem, relativeFolder, uriString)
    return !artistAppearsInStem(artist, artistSearchScope)
}

internal fun Downloads.artistContextCompact(cleanedStem: String, relativeFolder: String?, uriString: String): String {
    val parts = StringBuilder(cleanedStem)
    if (!relativeFolder.isNullOrBlank()) {
        parts.append(' ').append(relativeFolder)
    }
    if (uriString.startsWith("file://", ignoreCase = true) || uriString.startsWith("/")) {
        val decoded = decodePercentSafe(uriString.substringBefore('?').substringBefore('#'))
        val parent = decoded.substringBeforeLast('/', missingDelimiterValue = "")
        val parentSegments = parent.split('/').filter { it.isNotBlank() }.takeLast(2)
        for (seg in parentSegments) {
            parts.append(' ').append(seg)
        }
    }
    return compactIdentity(parts.toString())
}

internal fun Downloads.anotherIdMatchesUri(
    videoId: String,
    uri: String,
    copies: Map<String, List<SavedCopy>>,
    metadata: Map<String, SavedSongMetadata>,
    expectedTitle: String? = null,
    expectedArtist: String? = null,
    sharedCopiesForUri: List<Pair<String, SavedCopy>>? = null,
): Boolean {
    val wantTitleRaw = expectedTitle?.trim().orEmpty()
    val wantArtistRaw = expectedArtist?.trim().orEmpty()
    val wantTarget = if (wantTitleRaw.isNotEmpty()) {
        TrackMatcher.Target(title = wantTitleRaw, artist = wantArtistRaw)
    } else null
    val candidates: Sequence<Pair<String, SavedCopy>> = if (sharedCopiesForUri != null) {
        sharedCopiesForUri.asSequence()
    } else {
        copies.asSequence().mapNotNull { (otherId, list) ->
            list.firstOrNull { it.uri == uri }?.let { otherId to it }
        }
    }
    for ((otherId, otherCopy) in candidates) {
        if (otherId == videoId) continue
        val otherMeta = metadata[otherId] ?: continue
        // A legitimate video+catalogue alias shares the same parsed recording title
        // (handling "Artist - Song (Official Video)" <-> "Song") AND compatible artist
        // credits (allowing channel names like "HanumankindVEVO" <-> "Hanumankind, Kalmi").
        if (wantTarget != null && otherMeta.title.isNotBlank()) {
            val stripChannel: (String) -> String = { raw ->
                raw.replace(Regex("""(?i)(?:\s*-\s*topic|\s*official|\s*vevo)$"""), "").trim()
            }
            val combinedArtist = listOf(
                otherMeta.artist,
                stripChannel(otherMeta.artist),
                wantArtistRaw,
                stripChannel(wantArtistRaw),
            ).filter(String::isNotBlank).distinct().joinToString(", ")
            val normalizedWantTarget = wantTarget.copy(artist = combinedArtist)
            val otherSong = Song(
                videoId = otherId,
                title = otherMeta.title,
                artist = combinedArtist,
                thumbnailUrl = null,
                albumName = otherMeta.albumName,
            )
            val exactTitle = TrackMatcher.isExactTitleMatch(otherSong, normalizedWantTarget)
            val artistsCompatible = !TrackMatcher.hasKnownArtist(wantArtistRaw) ||
                !TrackMatcher.hasKnownArtist(otherMeta.artist) ||
                TrackMatcher.sharesArtist(wantArtistRaw, otherMeta.artist) ||
                artistAppearsInStem(wantArtistRaw, compactIdentity(otherMeta.artist)) ||
                artistAppearsInStem(otherMeta.artist, compactIdentity(wantArtistRaw))
            if (exactTitle && artistsCompatible) {
                continue
            }
        }
        if (otherMeta.title.isNotBlank() &&
            savedUriMatchesSong(
                otherCopy.uri,
                otherMeta.title,
                otherMeta.artist,
                otherCopy.displayName,
                videoId = otherId,
                relativeFolder = otherCopy.relativeFolder,
            )
        ) {
            return true
        }
    }
    return false
}

internal fun Downloads.artistAppearsInStem(expectedArtist: String, compactStem: String): Boolean {
    val full = compactIdentity(expectedArtist)
    if (full.length >= 2 && compactStem.contains(full)) return true
    return expectedArtist.split(IDENTITY_ARTIST_SPLIT_REGEX)
        .map(::compactIdentity)
        .any { part -> part.length >= 2 && compactStem.contains(part) }
}

internal fun Downloads.hasDifferentScript(title: String, stem: String, artist: String): Boolean {
    val titleScript = dominantLetterScript(title) ?: return false
    // Compare against the title portion of the stem (excluding the artist prefix when present)
    val stemWithoutArtist = stem.split(" - ")
        .filterNot { seg ->
            val compact = compactIdentity(seg)
            compact.isNotEmpty() && artistAppearsInStem(artist, compact) && compact.length <= compactIdentity(artist).length + 4
        }
        .joinToString(" ")
        .ifBlank { stem }
    val stemScript = dominantLetterScript(stemWithoutArtist) ?: return false
    return titleScript != stemScript
}

internal fun Downloads.dominantLetterScript(raw: String): Character.UnicodeScript? {
    val counts = HashMap<Character.UnicodeScript, Int>()
    raw.codePoints().forEach { cp ->
        if (Character.isLetter(cp)) {
            val script = when (val s = Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HIRAGANA -> Character.UnicodeScript.KATAKANA
                else -> s
            }
            if (script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED) {
                counts[script] = (counts[script] ?: 0) + 1
            }
        }
    }
    return counts.maxByOrNull { it.value }?.key
}

/**
 * Non-destructively unlinks any `videoId -> SavedCopy` whose stored metadata clearly
 * mismatches its filename (and either disagrees on artist too or belongs to another
 * `videoId` sharing the URI), leaving files on disk, custom-tagged / legacy-retitled
 * songs, and valid entries untouched.
 */
internal fun Downloads.pruneMismatchedDownloadLinksImpl(
    copies: Map<String, List<SavedCopy>>,
    metadata: Map<String, SavedSongMetadata>,
): Pair<Map<String, List<SavedCopy>>, Map<String, SavedSongMetadata>> {
    if (copies.isEmpty()) return copies to metadata
    // Pre-index shared URIs once in O(N) so cold-start pruning never runs O(N^2) scans.
    val copiesByUri = HashMap<String, MutableList<Pair<String, SavedCopy>>>(copies.size)
    for ((id, list) in copies) {
        for (copy in list) {
            copiesByUri.getOrPut(copy.uri) { ArrayList(1) }.add(id to copy)
        }
    }
    var changed = false
    val nextCopies = LinkedHashMap<String, List<SavedCopy>>(copies.size)
    val nextMetadata = LinkedHashMap<String, SavedSongMetadata>(metadata)

    for ((id, list) in copies) {
        val meta = metadata[id]
        if (meta == null || meta.title.isBlank()) {
            nextCopies[id] = list
            continue
        }
        val kept = list.filterNot { copy ->
            isCorruptedDownloadPointer(
                videoId = id,
                uriString = copy.uri,
                expectedTitle = meta.title,
                expectedArtist = meta.artist,
                displayName = copy.displayName,
                relativeFolder = copy.relativeFolder,
                customTagged = meta.customTagged,
                allCopies = copies,
                allMeta = metadata,
                sharedCopiesForUri = copiesByUri[copy.uri],
            )
        }
        if (kept.size == list.size) {
            nextCopies[id] = list
            continue
        }
        changed = true
        if (kept.isEmpty()) {
            nextMetadata.remove(id)
        } else {
            nextCopies[id] = kept
            if (kept.none { it.uri == meta.uri }) {
                nextMetadata[id] = meta.copy(uri = kept.first().uri)
            }
        }
    }
    return if (changed) nextCopies to nextMetadata else copies to metadata
}

internal fun Downloads.extractFilenameForIdentity(uriString: String, displayName: String?): String? {
    if (!displayName.isNullOrBlank()) return displayName.trim()
    val withoutQuery = uriString.substringBefore('?').substringBefore('#')
    val decoded = decodePercentSafe(withoutQuery)
    return when {
        uriString.startsWith("file://", ignoreCase = true) || uriString.startsWith("/") -> {
            decoded.substringAfterLast('/').trim().takeIf { it.isNotBlank() }
        }
        uriString.startsWith("content://", ignoreCase = true) -> {
            val candidate = decoded.substringAfterLast('/').substringAfterLast(':').trim()
            candidate.takeIf { it.isNotBlank() && IDENTITY_AUDIO_EXT_REGEX.containsMatchIn(it) }
        }
        else -> null
    }
}

internal fun Downloads.stripAudioExtension(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    if (dot <= 0) return fileName
    val ext = fileName.substring(dot + 1)
    return if (ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) fileName.substring(0, dot) else fileName
}

internal fun Downloads.stripTitlePackaging(title: String): String {
    val noBrackets = title.replace(IDENTITY_BRACKET_REGEX, " ")
    val head = noBrackets.substringBefore(" - ").trim()
    return head.ifBlank { noBrackets.trim() }
}

internal fun Downloads.compactIdentity(raw: String): String {
    val folded = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKD)
    val sb = StringBuilder(folded.length)
    for (ch in folded) {
        if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
        if (Character.isLetterOrDigit(ch)) sb.append(ch.lowercaseChar())
    }
    return sb.toString()
}

internal fun Downloads.identityTokens(raw: String): List<String> {
    val folded = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKD)
        .replace(IDENTITY_COMBINING_MARKS_REGEX, "")
        .lowercase(java.util.Locale.ROOT)
    return folded.split(IDENTITY_TOKEN_SPLIT_REGEX)
        .filter { token -> token.length >= 2 || token.any { it.code > 127 && Character.isLetter(it) } }
}

internal fun Downloads.decodePercentSafe(raw: String): String {
    if (!raw.contains('%')) return raw
    val out = java.io.ByteArrayOutputStream(raw.length)
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '%' && i + 2 < raw.length) {
            val hi = Character.digit(raw[i + 1], 16)
            val lo = Character.digit(raw[i + 2], 16)
            if (hi >= 0 && lo >= 0) {
                out.write((hi shl 4) or lo)
                i += 3
                continue
            }
        }
        out.write(c.toString().toByteArray(Charsets.UTF_8))
        i++
    }
    return out.toString(Charsets.UTF_8.name())
}

private val IDENTITY_AUDIO_EXT_REGEX = Regex("""\.(webm|opus|m4a|mp4|mp3|flac|ogg|wav|aac|alac|wma|aiff|m3u8)$""", RegexOption.IGNORE_CASE)
private val LEADING_TRACK_PREFIX_REGEX = Regex("""^\d{1,4}\s*[-._)]\s*""")
private val COLLISION_SUFFIX_REGEX = Regex("""\s*\(\d+\)\s*$""")
private val IDENTITY_BRACKET_REGEX = Regex("""\s*[\(\[][^\)\]]*[\)\]]""")
private val IDENTITY_COMBINING_MARKS_REGEX = Regex("""\p{Mn}+""")
private val IDENTITY_TOKEN_SPLIT_REGEX = Regex("""[^\p{L}\p{N}]+""")
private val IDENTITY_ARTIST_SPLIT_REGEX = Regex("""\s*(?:,|;|/|、|・)\s*|\s+(?:&|and|x|with|feat\.?|ft\.?|featuring)\s+""", RegexOption.IGNORE_CASE)
private val IDENTITY_STOPWORDS = setOf(
    "the", "and", "for", "of", "in", "on", "to", "at", "by", "my", "me", "is", "it",
    "la", "le", "el", "de", "da", "do", "du", "un", "en", "et", "feat", "ft",
)


/**
 * The offline package directories the records point at.
 *
 * A saved uri for an HLS or DASH download is `…/offline-hls/<name>/playlist.m3u8`,
 * and its `<name>` is what must survive reclamation. Extracted from the
 * record rather than from the manifests, because the record is the only
 * thing that says a package is still wanted.
 */
internal fun Downloads.referencedPackageNamesImpl(
    saved: Map<String, String> = _saved.value,
    copies: Map<String, List<SavedCopy>> = _savedCopies.value,
): Set<String> {
    val names = HashSet<String>()
    val allUris = HashSet<String>(saved.values)
    copies.values.forEach { list -> list.forEach { allUris += it.uri } }
    for (uri in allUris) {
        if (!uri.endsWith("/playlist.m3u8")) continue
        val name = uri.substringBeforeLast('/').substringAfterLast('/')
        if (name.isNotEmpty()) names += name
    }
    return names
}

/**
 * Delete packages nothing points at; see [DownloadStore.orphanedPackages].
 *
 * Touches the filesystem, so it is called from a background thread at
 * startup rather than from [init], which runs on the main thread.
 */
internal suspend fun Downloads.reclaimOrphanedPackagesImpl(context: Context) = withContext(Dispatchers.IO) {
    if (!canReclaimOrphans()) return@withContext
    runCatching { DownloadStore.reclaimOrphanedPackages(context, referencedPackageNames()) }
        .onFailure { Log.w(TAG, "could not reclaim orphaned download packages: ${it.message}") }
    runCatching { DownloadStore.reclaimStaleSafStaging(context) }
        .onFailure { Log.w(TAG, "could not reclaim stale SAF download staging: ${it.message}") }
    Unit
}

/** Artwork sidecars the track and collection records still name. */
internal fun Downloads.referencedArtworkNamesImpl(
    metadata: Map<String, SavedSongMetadata> = _savedMetadata.value,
    collections: Map<String, SavedCollection> = _collections.value,
): Set<String> = (metadata.values.mapNotNull { it.thumbnailUrl } +
    collections.values.mapNotNull { it.thumbnailUrl })
    .asSequence()
    .filter { it.startsWith("file:") }
    .map { it.substringAfterLast('/') }
    .filter { it.isNotBlank() }
    .toSet()

internal suspend fun Downloads.reclaimOrphanedArtworkImpl(context: Context) = withContext(Dispatchers.IO) {
    if (!canReclaimOrphans()) return@withContext
    runCatching { MediaTagger.reclaimOrphanedArtwork(context, referencedArtworkNames()) }
        .onFailure { Log.w(TAG, "could not reclaim orphaned artwork: ${it.message}") }
    Unit
}

