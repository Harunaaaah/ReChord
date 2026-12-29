package com.music.bitchord.data.remote

import com.music.bitchord.rust.ReChordNative
import uniffi.rechord_core.FfiExtractedPicture
import uniffi.rechord_core.FfiRangeReader
import uniffi.rechord_core.ReChordFfiException

/**
 * Cover pictures embedded in audio files, read through bounded ranged
 * access in Rust (`rechord-tags::art`) instead of downloading whole tracks.
 *
 * Covers all 10 containers: ID3v2 (MP3), FLAC, MP4/M4A/ALAC, Ogg Vorbis/Opus,
 * DSF, DFF/DSDIFF, WAV, AIFF/AIFC, WavPack/APE (APEv2), and Matroska/WebM.
 * Rust is the sole source of truth — zero Kotlin container parsers remain.
 */
object EmbeddedArt {

    data class Picture(val bytes: ByteArray, val mime: String)

    /**
     * Random access into the file. Backends serve HTTP ranges, SMB offsets,
     * or Android content descriptors; all are just (offset, length) reads here.
     */
    interface Reader {
        val size: Long
        fun read(offset: Long, length: Int): ByteArray
        fun close() {}
    }

    /** Largest single picture kept — phone screens don't need more. */
    const val MAX_PICTURE_BYTES = 8 * 1024 * 1024

    fun extract(reader: Reader): Picture? = runCatching {
        ReChordNative.extractEmbeddedArt(reader.toFfiRangeReader())?.toPicture()
    }.getOrNull()

    /**
     * Direct local filesystem path extraction (zero JNI callback overhead).
     * Throws on open/read I/O error so callers can distinguish unreadable media
     * from confirmed-absent artwork.
     */
    internal fun extractFromPathOrThrow(path: String): Picture? =
        ReChordNative.extractEmbeddedArtFromPath(path)?.toPicture()

    internal fun extractFromBytes(bytes: ByteArray): Picture? =
        ReChordNative.extractEmbeddedArtFromBytes(bytes)?.toPicture()

    internal fun Reader.toFfiRangeReader(): FfiRangeReader = object : FfiRangeReader {
        override fun size(): Long = runCatching { this@toFfiRangeReader.size }.getOrDefault(0L)

        override fun readAt(offset: Long, length: Int): ByteArray = try {
            this@toFfiRangeReader.read(offset, length)
        } catch (t: Throwable) {
            throw ReChordFfiException.Io(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun FfiExtractedPicture.toPicture(): Picture = Picture(bytes = bytes, mime = mime)
}
