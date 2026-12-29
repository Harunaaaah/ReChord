package com.music.bitchord.data.local

import android.os.ParcelFileDescriptor
import com.music.bitchord.rust.ReChordNative
import uniffi.rechord_core.FfiFastTags
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale

/**
 * Thin Kotlin facade over ReChord's native Rust binary tag engine (`rechord-tags`).
 *
 * All container header/tag parsing (FLAC, MP3/ID3v2.2–2.4, MP4/M4A/ALAC/M4B, WAV, AIFF,
 * DSF, DFF, APEv2/WavPack, Ogg Vorbis/Opus, Matroska/WebM/MKA) runs natively in Rust with
 * O(1) seeking on files/FDs and bounded header reads on sequential streams.
 */
object FastAudioTagReader {

    /**
     * Single parser schema version shared by every persistent tag cache
     * (`LocalLibraryIndex` and `SmbTagCache`). Bump whenever header parsing
     * gains new formats, tags, or audio-spec extraction so cached libraries
     * automatically refresh without wiping user data.
     */
    const val SCHEMA_VERSION: Int = 10

    private const val MAX_HEADER_BYTES = 512 * 1024

    data class FastTags(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val titleSort: String? = null,
        val artistSort: String? = null,
        val albumSort: String? = null,
        val albumArtistSort: String? = null,
        val durationMs: Long? = null,
        val trackNumber: Int? = null,
        val discNumber: Int? = null,
        val sampleRateHz: Int? = null,
        val bitsPerSample: Int? = null,
        val channels: Int? = null,
        val genre: String? = null,
        val year: Int? = null,
        /** Canonical ISO release date (`YYYY-MM-DD`, `YYYY-MM`, or `YYYY`) when present in tags. */
        val releaseDate: String? = null,
        val replayGainTrackDb: Float? = null,
        val replayGainAlbumDb: Float? = null,
        val replayGainTrackPeak: Float? = null,
        val replayGainAlbumPeak: Float? = null,
        /** True when a real container metadata block (VORBIS_COMMENT, ID3v2, MP4 ilst, APEv2, etc.) was read. */
        val hasMetadataBlock: Boolean = false,
        /** Uppercase detected inner audio codec (e.g. `"ALAC"`, `"FLAC"`, `"PCM"`, `"AAC"`, `"OPUS"`). */
        val codec: String? = null,
        /** Explicit lossless flag when determined from container codec (e.g. ALAC/FLAC inside M4A/MKA). */
        val isLossless: Boolean? = null,
        /** Non-null when container track headers were inspected (`true` if any video track exists). */
        val hasVideoTrack: Boolean? = null,
        /** True when FLAC Vorbis comments identify an MQA-encoded stream (`MQAENCODER` / `MQAEncode`). */
        val isMqa: Boolean = false,
        /** Original studio sample rate in Hz reported by `ORIGINALSAMPLERATE` when [isMqa] is true. */
        val mqaOriginalSampleRateHz: Int? = null,
    )

    private fun FfiFastTags.toFastTags(): FastTags = FastTags(
        title = title,
        artist = artist,
        album = album,
        albumArtist = albumArtist,
        titleSort = titleSort,
        artistSort = artistSort,
        albumSort = albumSort,
        albumArtistSort = albumArtistSort,
        durationMs = durationMs,
        trackNumber = trackNumber,
        discNumber = discNumber,
        sampleRateHz = sampleRateHz,
        bitsPerSample = bitsPerSample,
        channels = channels,
        genre = genre,
        year = year,
        releaseDate = releaseDate,
        replayGainTrackDb = replayGainTrackDb,
        replayGainAlbumDb = replayGainAlbumDb,
        replayGainTrackPeak = replayGainTrackPeak,
        replayGainAlbumPeak = replayGainAlbumPeak,
        hasMetadataBlock = hasMetadataBlock,
        codec = codec,
        isLossless = isLossless,
        hasVideoTrack = hasVideoTrack,
        isMqa = isMqa,
        mqaOriginalSampleRateHz = mqaOriginalSampleRateHz,
    )

    /** Parses MQA identity and original sample rate from uppercase Vorbis comment tags. */
    internal fun parseMqaInfo(comments: Map<String, String>): Pair<Boolean, Int?> {
        val info = ReChordNative.parseMqa(comments)
        return info.isMqa to info.originalSampleRateHz
    }

    /**
     * Hi-Res rule: lossless format/codec AND (bit depth > 16-bit OR sample rate > 44.1 kHz).
     * DSD (`dsf`/`dff`) is always Hi-Res. Lossy formats never get the badge.
     */
    fun isHiResAudio(
        extension: String?,
        sampleRateHz: Int?,
        bitsPerSample: Int?,
        codec: String? = null,
        isLossless: Boolean? = null,
    ): Boolean = ReChordNative.isHiRes(extension, sampleRateHz, bitsPerSample, codec, isLossless)

    fun readFile(file: File): FastTags? =
        runCatching { ReChordNative.readTags(file.absolutePath)?.toFastTags() }.getOrNull()

    /**
     * Seekable [ParcelFileDescriptor] reader for Android SAF/MediaStore `content://` URIs:
     * passes the raw POSIX fd directly to Rust so MP4 trailing `moov`, FLAC past large
     * `PICTURE`, and WAV/AIFF/DSF trailing ID3v2 seek in O(1) with zero reflection.
     */
    fun readParcelFileDescriptor(
        pfd: ParcelFileDescriptor,
        extension: String,
        fileSize: Long = -1L,
    ): FastTags? = runCatching {
        ReChordNative.readTagsFromFd(pfd.fd, extension.lowercase(Locale.ROOT), fileSize)?.toFastTags()
    }.getOrNull()

    fun readFileDescriptor(fd: FileDescriptor, extension: String, fileSize: Long = -1L): FastTags? =
        runCatching {
            FileInputStream(fd).use { fis ->
                readStream(fis, extension, fileSize)
            }
        }.getOrNull()

    fun readStream(stream: InputStream, extension: String, fileSize: Long = -1L): FastTags? {
        val ext = extension.lowercase(Locale.ROOT)
        val bytes = readUpTo(stream, MAX_HEADER_BYTES)
        if (bytes.isEmpty()) return null
        return ReChordNative.readTagsFromBytes(bytes, ext, fileSize)?.toFastTags()
    }

    fun readEmbeddedPictureFile(file: File, maxBytes: Int = 16 * 1024 * 1024): ByteArray? {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext != "flac" && ext != "mp3") return null
        return runCatching { ReChordNative.readEmbeddedPicture(file.absolutePath, maxBytes) }.getOrNull()
    }

    fun readEmbeddedPictureStream(
        stream: InputStream,
        extension: String,
        maxBytes: Int = 16 * 1024 * 1024,
    ): ByteArray? {
        val ext = extension.lowercase(Locale.ROOT)
        if (ext != "flac" && ext != "mp3") return null
        val limit = (maxBytes.toLong() + 2L * 1024L * 1024L).coerceAtMost(32L * 1024L * 1024L).toInt()
        val bytes = readUpTo(stream, limit)
        if (bytes.isEmpty()) return null
        return ReChordNative.readEmbeddedPictureBytes(bytes, ext, maxBytes)
    }

    // ── Internal Delegates for Existing Callers & Unit Tests ──────────────

    internal fun readFlac(stream: InputStream): FastTags? = readStream(stream, "flac")

    internal fun readFlacFile(file: File): FastTags? = readFile(file)

    internal fun readMp3File(file: File): FastTags? = readFile(file)

    internal fun readMp3Stream(stream: InputStream): FastTags? = readStream(stream, "mp3")

    internal fun readMp4File(file: File): FastTags? = readFile(file)

    internal fun readMp4(stream: InputStream): FastTags? = readStream(stream, "m4a")

    internal fun readWav(stream: InputStream): FastTags? = readStream(stream, "wav")

    internal fun readAiff(stream: InputStream): FastTags? = readStream(stream, "aiff")

    internal fun readOgg(stream: InputStream): FastTags? = readStream(stream, "ogg")

    internal fun readDsf(stream: InputStream, fileSize: Long = -1L): FastTags? =
        readStream(stream, "dsf", fileSize)

    internal fun readId3v2(stream: InputStream, maxBytes: Int = MAX_HEADER_BYTES): FastTags? {
        val bytes = readUpTo(stream, maxBytes.coerceAtMost(MAX_HEADER_BYTES) + 10)
        if (bytes.isEmpty()) return null
        return ReChordNative.readId3v2FromBytes(bytes, maxBytes)?.toFastTags()
    }

    internal fun joinUniqueTagValue(existing: String?, addition: String): String =
        ReChordNative.joinUniqueTags(existing, addition)

    internal fun parseVorbisComment(data: ByteArray): Map<String, String> =
        ReChordNative.parseVorbisComment(data)

    internal fun parseVorbisYear(comments: Map<String, String>): Int? =
        ReChordNative.parseVorbisYear(comments)

    internal fun parseVorbisReleaseDate(comments: Map<String, String>): String? =
        ReChordNative.parseVorbisReleaseDate(comments)

    internal fun parseYear(raw: String?): Int? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ReChordNative.parseYearValue(text)
    }

    internal fun parseReleaseDate(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return ReChordNative.parseDate(text)
    }

    internal fun resolveId3ReleaseDate(
        year: Int?,
        primaryDate: String?,
        fallbackDate: String?,
        tdatRaw: String?,
    ): String? = ReChordNative.resolveId3ReleaseDate(year, primaryDate, fallbackDate, tdatRaw)

    internal fun cleanId3Genre(raw: String?, allowBareNumeric: Boolean = true): String? =
        ReChordNative.cleanId3Genre(raw, allowBareNumeric)

    internal fun id3v1GenreName(index: Int): String? =
        ReChordNative.id3v1GenreName(index)

    internal fun parseReplayGainDb(raw: String?): Float? =
        ReChordNative.parseReplayGainDb(raw)

    internal fun parseReplayGainPeak(raw: String?): Float? =
        ReChordNative.parseReplayGainPeak(raw)

    internal fun decodeId3Rva2(data: ByteArray, offset: Int, length: Int): Triple<String, Float, Float?>? {
        if (offset < 0 || length < 5 || offset + length > data.size) return null
        val slice = if (offset == 0 && length == data.size) data else data.copyOfRange(offset, offset + length)
        val res = ReChordNative.decodeId3Rva2(slice) ?: return null
        return Triple(res.ident, res.gainDb, res.peak)
    }

    internal fun repairByteSwappedUtf16Ascii(text: String): String {
        if (text.length < 3) return text
        return ReChordNative.repairUtf16Ascii(text)
    }

    internal fun parseExtended80(data: ByteArray, offset: Int): Double {
        if (offset < 0 || offset + 10 > data.size) return 0.0
        val slice = if (offset == 0 && data.size == 10) data else data.copyOfRange(offset, offset + 10)
        return ReChordNative.parseExtended80(slice)
    }

    internal fun parseNumber(raw: String?): Int? =
        ReChordNative.parseNumber(raw)

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val chunk = ByteArray(8 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
            val n = stream.read(chunk, 0, minOf(chunk.size, remaining))
            if (n <= 0) break
            out.write(chunk, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }
}
