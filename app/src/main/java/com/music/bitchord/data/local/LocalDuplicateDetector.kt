package com.music.bitchord.data.local

import androidx.compose.runtime.Immutable
import com.music.bitchord.data.model.Song
import com.music.bitchord.rust.ReChordNative
import uniffi.rechord_core.FfiDuplicateCandidate

/**
 * Duplicate audio file detector for Local Music scans, backed solely by Rust
 * (`rechord-library::duplicate`).
 *
 * Groups physical local files by normalized `(title, artist)` and runtime proximity (`±2s`),
 * ranks copies from highest to lowest audio fidelity, and recommends keeping the top copy
 * while pre-selecting lower-quality copies for user review.
 */
internal object LocalDuplicateDetector {

    @Immutable
    data class DuplicateGroup(
        val signature: String,
        val title: String,
        val artist: String,
        val recommendedKeep: Song,
        val duplicates: List<Song>,
    ) {
        val allCopies: List<Song> get() = listOf(recommendedKeep) + duplicates
        val reclaimableBytes: Long
            get() = duplicates.sumOf { it.normalizedFileSizeBytes() ?: 0L }
    }

    data class DeletionPlan(
        val songsToDelete: List<Song>,
        val survivorReplacements: List<Pair<Song, Song>>,
    )

    private fun Song.toFfiCandidate(
        stableKey: String = LocalLibraryIndex.songStableKey(this),
    ): FfiDuplicateCandidate = FfiDuplicateCandidate(
        stableKey = stableKey,
        videoId = videoId,
        title = title,
        artist = artist,
        album = albumName,
        localPath = localPath,
        localUri = localUri,
        localFormat = localFormat,
        durationSec = parseDurationSeconds(durationText)?.takeIf { it > 0 },
        sizeBytes = normalizedFileSizeBytes(),
        sampleRateHz = normalizedSampleRateHz(),
        bitsPerSample = normalizedBitsPerSample(),
        dateAddedSec = normalizedDateAddedSeconds(),
        isCueClip = clipStartMs != null || clipEndMs != null,
    )

    /**
     * Finds duplicate groups among [songs], excluding split `.cue` virtual tracks,
     * self-duplicate URIs/paths, and any group whose exact [DuplicateGroup.signature]
     * is present in [dismissedSignatures].
     */
    fun findDuplicates(
        songs: List<Song>,
        dismissedSignatures: Set<String> = emptySet(),
    ): List<DuplicateGroup> {
        if (songs.size < 2) return emptyList()

        val songByKey = HashMap<String, Song>(songs.size)
        val candidates = ArrayList<FfiDuplicateCandidate>(songs.size)
        for (song in songs) {
            val key = LocalLibraryIndex.songStableKey(song)
            songByKey.putIfAbsent(key, song)
            candidates.add(song.toFfiCandidate(key))
        }
        return ReChordNative.findDuplicates(candidates, dismissedSignatures.toList())
            .mapNotNull { g ->
                val keep = songByKey[g.recommendedKeepKey] ?: return@mapNotNull null
                val dups = g.duplicateKeys.mapNotNull { songByKey[it] }
                if (dups.isEmpty()) return@mapNotNull null
                DuplicateGroup(
                    signature = g.signature,
                    title = keep.title.trim().ifEmpty { keep.normalizedFilename() },
                    artist = keep.artist.trim(),
                    recommendedKeep = keep,
                    duplicates = dups,
                )
            }
    }

    /**
     * Filters [groups] against currently indexed [liveLibrarySongs] so copies removed externally
     * while the dialog is open are dropped immediately, and any group left with < 2 live copies
     * is omitted.
     */
    fun filterLiveGroups(
        groups: List<DuplicateGroup>,
        liveLibrarySongs: List<Song>,
    ): List<DuplicateGroup> {
        if (groups.isEmpty() || liveLibrarySongs.isEmpty()) return emptyList()
        val liveByKey = liveLibrarySongs.associateBy { LocalLibraryIndex.songStableKey(it) }
        val out = ArrayList<DuplicateGroup>(groups.size)
        for (g in groups) {
            val surviving = g.allCopies.mapNotNull { liveByKey[LocalLibraryIndex.songStableKey(it)] }
            if (surviving.size < 2) continue
            val rankedKeys = ReChordNative.rankDuplicates(surviving.map { it.toFfiCandidate() })
            val rankedCopies = rankedKeys.mapNotNull { liveByKey[it] }
            if (rankedCopies.size >= 2) {
                out.add(
                    DuplicateGroup(
                        signature = signatureOf(rankedCopies),
                        title = g.title,
                        artist = g.artist,
                        recommendedKeep = rankedCopies.first(),
                        duplicates = rankedCopies.drop(1),
                    ),
                )
            }
        }
        return out
    }

    /**
     * Reconciles checked song keys when [groups] updates, keeping any file the user explicitly
     * unchecked (`userUncheckedKeys`) or previously saw as kept (`previouslySeenKeys`) unchecked,
     * and pre-checking only newly discovered non-best copies.
     */
    fun reconcileCheckedKeys(
        groups: List<DuplicateGroup>,
        previousCheckedKeys: Set<String>,
        userUncheckedKeys: Set<String>,
        hadPriorState: Boolean,
        previouslySeenKeys: Set<String> = emptySet(),
    ): List<String> {
        val result = ArrayList<String>()
        for (g in groups) {
            val keepKey = LocalLibraryIndex.songStableKey(g.recommendedKeep)
            val groupKeys = g.allCopies.map { LocalLibraryIndex.songStableKey(it) }
            val checked = groupKeys.filter { key ->
                if (!hadPriorState) {
                    key != keepKey
                } else {
                    key in previousCheckedKeys ||
                        (key !in previouslySeenKeys && key !in userUncheckedKeys && key != keepKey)
                }
            }
            // Never allow reconciliation after an external removal to silently leave 0 survivors.
            val safeChecked = if (checked.size == groupKeys.size) {
                checked.filterNot { it == keepKey }
            } else {
                checked
            }
            result.addAll(safeChecked)
        }
        return result
    }

    /**
     * Builds the validated deletion list and `(deleted -> survivor)` playlist migration pairs
     * for [groups] and [checkedKeys]. Copies are ranked highest-quality first, so the first
     * unchecked copy in a group becomes the playlist survivor.
     */
    fun planDeletion(
        groups: List<DuplicateGroup>,
        checkedKeys: Set<String>,
    ): DeletionPlan {
        val toDelete = ArrayList<Song>()
        val replacements = ArrayList<Pair<Song, Song>>()
        for (g in groups) {
            val rankedCopies = g.allCopies
            val survivor = rankedCopies.firstOrNull { LocalLibraryIndex.songStableKey(it) !in checkedKeys }
            for (copy in rankedCopies) {
                if (LocalLibraryIndex.songStableKey(copy) in checkedKeys) {
                    toDelete.add(copy)
                    if (survivor != null) {
                        replacements.add(copy to survivor)
                    }
                }
            }
        }
        return DeletionPlan(songsToDelete = toDelete, survivorReplacements = replacements)
    }

    internal fun signatureOf(songs: Collection<Song>): String =
        songs.map { LocalLibraryIndex.songStableKey(it) }
            .sorted()
            .joinToString("\n")

    /** Formats a concise audio-quality summary line (e.g. `FLAC · 24-bit / 96 kHz` or `MP3 · 320 kbps`). */
    fun formatSpecsLabel(song: Song): String =
        ReChordNative.formatDuplicateSpecs(song.toFfiCandidate())
}
