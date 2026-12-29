package com.music.bitchord.download

import com.music.bitchord.rust.ReChordNative
import uniffi.rechord_core.FfiMp4Box

/**
 * Read-only, bounds-checked MP4 box walking and `moof`/`trun` sample table
 * reading backed by Rust (`rechord-download::mp4_boxes`) as sole source of truth.
 */
internal object Mp4Boxes {

    class Box(val offset: Int, val headerLen: Int, val size: Int, val type: String) {
        val content get() = offset + headerLen
        val end get() = offset + size
    }

    fun boxes(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): List<Box> =
        ReChordNative.mp4BoxesParse(bytes, start, end).map {
            Box(it.offset, it.headerLen, it.size, it.btype)
        }

    fun child(bytes: ByteArray, parent: Box, type: String): Box? =
        boxes(bytes, parent.content, parent.end).firstOrNull { it.type == type }

    /** Follows [path] down from the top level, one child type per step. */
    fun find(bytes: ByteArray, vararg path: String): Box? {
        var box = boxes(bytes).firstOrNull { it.type == path.first() } ?: return null
        for (type in path.drop(1)) box = child(bytes, box, type) ?: return null
        return box
    }

    /** The 24-bit flags of a FullBox. */
    fun flags(b: ByteArray, box: Box): Int = readU32(b, box.content).toInt() and 0xFFFFFF

    fun readU32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    fun readU64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    fun writeU32(b: ByteArray, off: Int, value: Long) {
        for (i in 0 until 4) b[off + i] = ((value shr (8 * (3 - i))) and 0xFF).toByte()
    }

    fun writeU64(b: ByteArray, off: Int, value: Long) {
        for (i in 0 until 8) b[off + i] = ((value shr (8 * (7 - i))) and 0xFF).toByte()
    }

    /** One track's samples within a `moof`. */
    class Sample(val offset: Int, val size: Int, val duration: Long)

    fun samples(
        bytes: ByteArray,
        moof: Box,
        trackId: Long,
        trexDuration: Long,
        trexSize: Long,
    ): List<Sample>? = ReChordNative.mp4BoxesSamples(
        bytes = bytes,
        moof = FfiMp4Box(moof.offset, moof.headerLen, moof.size, moof.type),
        trackId = trackId,
        trexDuration = trexDuration,
        trexSize = trexSize,
    )?.map { Sample(it.offset, it.size, it.duration) }

    /** Sums a single `moof`'s sample durations for [trackId] without reading `mdat` bytes. */
    fun fragmentDuration(
        bytes: ByteArray,
        moof: Box,
        trackId: Long,
        trexDuration: Long,
        trexSize: Long,
    ): Long? = ReChordNative.mp4BoxesFragmentDuration(
        bytes = bytes,
        moof = FfiMp4Box(moof.offset, moof.headerLen, moof.size, moof.type),
        trackId = trackId,
        trexDuration = trexDuration,
        trexSize = trexSize,
    )
}
