package com.music.bitchord.data.tags

import android.content.IntentSender
import com.music.bitchord.data.model.Song
import uniffi.rechord_core.FfiCoverArtSpec
import uniffi.rechord_core.FfiEditableTags
import uniffi.rechord_core.FfiExtraTagPayload

/** Editable metadata fields supported uniformly across all taggable audio formats. */
data class EditableTags(
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNumber: Int?,
    val discNumber: Int?,
    val genre: String,
    val year: String,
)

/** Encoded cover image bytes for streaming container tag rewrites. */
data class CoverArtSpec(
    val bytes: ByteArray,
    val mimeType: String = "image/jpeg",
    val isPng: Boolean = mimeType.equals("image/png", ignoreCase = true),
    val width: Int = 0,
    val height: Int = 0,
)

/**
 * Optional streaming metadata payload beyond basic [EditableTags] (lyrics, cover art,
 * and fragmented MP4 seek index generation) so downloads, tag edits, and artwork edits
 * share one Rust streaming codec path.
 */
data class ExtraTagPayload(
    val plainLyrics: String? = null,
    val wordLyrics: String? = null,
    val coverArt: CoverArtSpec? = null,
    val replaceCover: Boolean = false,
    val ensureSidx: Boolean = false,
    /** When true, only non-blank/non-null fields in [EditableTags] replace existing atoms (preserves upstream provider tags). */
    val preserveBlankTags: Boolean = false,
)

enum class TagWriteFailureReason {
    PERMISSION_DENIED,
    READ_ONLY_STORAGE,
    UNSUPPORTED_LAYOUT,
    IO_ERROR,
}

sealed class TagSaveResult {
    data class SavedToFile(val updatedSong: Song) : TagSaveResult()
    data class SavedAppOnly(val updatedSong: Song, val reason: TagWriteFailureReason? = null) : TagSaveResult()
    data class NeedsWritePermission(val intentSender: IntentSender) : TagSaveResult()
    data class Error(
        val message: String,
        val reason: TagWriteFailureReason,
        val canOfferAllFilesSettings: Boolean = false,
        val canOfferAppOnlyFallback: Boolean = true,
    ) : TagSaveResult()
}

internal object TagCodecLimits {
    /** Ceiling for metadata regions read into memory (e.g. FLAC blocks, ID3v2, MP4 moov, Ogg comments). */
    const val MAX_METADATA_BYTES: Int = 24 * 1024 * 1024
    const val COPY_BUFFER_BYTES: Int = 64 * 1024
}

internal fun EditableTags.toFfi(): FfiEditableTags = FfiEditableTags(
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    genre = genre,
    year = year,
)

internal fun CoverArtSpec.toFfi(): FfiCoverArtSpec = FfiCoverArtSpec(
    bytes = bytes,
    mimeType = mimeType,
    isPng = isPng,
    width = width,
    height = height,
)

internal fun ExtraTagPayload.toFfi(): FfiExtraTagPayload = FfiExtraTagPayload(
    plainLyrics = plainLyrics,
    wordLyrics = wordLyrics,
    coverArt = coverArt?.toFfi(),
    replaceCover = replaceCover,
    ensureSidx = ensureSidx,
    preserveBlankTags = preserveBlankTags,
)
