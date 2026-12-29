package com.music.bitchord.rust

import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import uniffi.rechord_core.FfiDirectoryScanResult
import uniffi.rechord_core.FfiDuplicateCandidate
import uniffi.rechord_core.FfiDuplicateGroup
import uniffi.rechord_core.FfiEditableTags
import uniffi.rechord_core.FfiFastTags
import uniffi.rechord_core.FfiFileRevision
import uniffi.rechord_core.FfiMigrationReport
import uniffi.rechord_core.FfiParsedPlaylist
import uniffi.rechord_core.StoreHandle
import uniffi.rechord_core.coreVersion
import uniffi.rechord_core.findDuplicateTracks
import uniffi.rechord_core.isHiResAudio
import uniffi.rechord_core.parsePlaylistContent
import uniffi.rechord_core.parseReleaseDate
import uniffi.rechord_core.parseYear
import uniffi.rechord_core.readAudioTags
import uniffi.rechord_core.repairSwappedUtf16Ascii
import uniffi.rechord_core.scanDirectoryAudioFiles
import uniffi.rechord_core.splitArtists
import uniffi.rechord_core.splitGenres
import uniffi.rechord_core.writeAudioTags

/**
 * Single entry point into ReChord's native Rust core (`librechord_core.so`).
 *
 * Lazily loads the native library so pure JVM unit tests without a host native library
 * fail closed safely instead of crashing class initialization.
 */
object ReChordNative {
    private val jniLoaded = AtomicBoolean(false)
    private val loadResult: Boolean by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        runCatching {
            System.loadLibrary("rechord_core")
            jniLoaded.set(true)
            coreVersion().startsWith("rechord-core/")
        }.getOrDefault(false)
    }

    private val storeLock = Any()
    @Volatile private var appStore: StoreHandle? = null
    @Volatile private var appStorePath: String? = null

    /** True once `librechord_core` has loaded cleanly for both UniFFI and raw JNI. */
    val isAvailable: Boolean
        get() = loadResult

    fun ensureLoaded(): Boolean = loadResult

    fun versionOrNull(): String? =
        if (isAvailable) runCatching { coreVersion() }.getOrNull() else null

    /**
     * Opens (or returns the already-open) unified SQLite store at [dbFile].
     * Never blocks callers if the native library is unavailable in isolated JVM tests.
     */
    fun openStore(dbFile: File): StoreHandle? {
        if (!isAvailable) return null
        val path = dbFile.absolutePath
        appStore?.let { existing ->
            if (appStorePath == path) return existing
        }
        return synchronized(storeLock) {
            appStore?.let { existing ->
                if (appStorePath == path) return@synchronized existing
            }
            val opened = runCatching { StoreHandle.open(path) }.getOrNull() ?: return@synchronized null
            appStore = opened
            appStorePath = path
            opened
        }
    }

    fun currentStoreOrNull(): StoreHandle? = appStore

    /** Runs non-destructive one-time legacy JSON -> SQLite migration. */
    fun migrateLegacyJson(
        dbFile: File,
        filesDir: File,
        cacheDir: File? = null,
    ): FfiMigrationReport? {
        val store = openStore(dbFile) ?: return null
        return runCatching {
            store.migrateLegacyJson(filesDir.absolutePath, cacheDir?.absolutePath)
        }.getOrNull()
    }

    /** Shrinks SQLite page cache and performs a passive WAL checkpoint when loaded. */
    fun trimMemory() {
        val store = appStore ?: return
        runCatching { store.trimMemory() }
    }

    fun readTags(path: String): FfiFastTags? =
        if (isAvailable) runCatching { readAudioTags(path) }.getOrNull() else null

    fun writeTags(
        path: String,
        tags: FfiEditableTags,
        coverBytes: ByteArray? = null,
        coverMime: String? = null,
        replaceCover: Boolean = false,
    ): Boolean =
        if (isAvailable) {
            runCatching {
                writeAudioTags(path, tags, coverBytes, coverMime, replaceCover)
                true
            }.getOrDefault(false)
        } else {
            false
        }

    fun parsePlaylist(content: String, fileName: String? = null): FfiParsedPlaylist? =
        if (isAvailable) runCatching { parsePlaylistContent(content, fileName) }.getOrNull() else null

    fun repairUtf16Ascii(text: String): String =
        if (isAvailable) runCatching { repairSwappedUtf16Ascii(text) }.getOrDefault(text) else text

    fun isHiRes(
        ext: String?,
        sampleRateHz: Int?,
        bitsPerSample: Int?,
        codec: String? = null,
        isLossless: Boolean? = null,
    ): Boolean? =
        if (isAvailable) {
            runCatching { isHiResAudio(ext, sampleRateHz, bitsPerSample, codec, isLossless) }.getOrNull()
        } else {
            null
        }

    fun parseDate(raw: String?): String? =
        if (isAvailable) runCatching { parseReleaseDate(raw) }.getOrNull() else null

    fun parseYearValue(raw: String?): Int? =
        if (isAvailable) runCatching { parseYear(raw) }.getOrNull() else null

    fun splitArtistsList(raw: String, libraryProtected: List<String> = emptyList()): List<String>? =
        if (isAvailable) runCatching { splitArtists(raw, libraryProtected) }.getOrNull() else null

    fun splitGenresList(raw: String): List<String>? =
        if (isAvailable) runCatching { splitGenres(raw) }.getOrNull() else null

    fun findDuplicates(
        candidates: List<FfiDuplicateCandidate>,
        dismissedSignatures: List<String> = emptyList(),
    ): List<FfiDuplicateGroup>? =
        if (isAvailable) {
            runCatching { findDuplicateTracks(candidates, dismissedSignatures) }.getOrNull()
        } else {
            null
        }

    fun scanDirectories(
        roots: List<String>,
        excludedRoots: List<String>,
        existingRevisions: List<FfiFileRevision> = emptyList(),
    ): FfiDirectoryScanResult? =
        if (isAvailable) {
            runCatching { scanDirectoryAudioFiles(roots, excludedRoots, existingRevisions) }.getOrNull()
        } else {
            null
        }

    /** Zero-copy Float32 direct `ByteBuffer` JNI smoke method (Phase 2 DSP bridge pattern). */
    fun applyGainDirectBuffer(buffer: ByteBuffer, sampleCount: Int, gain: Float): Boolean {
        if (!isAvailable || !jniLoaded.get() || !buffer.isDirect || buffer.isReadOnly) return false
        return directBufferGainInPlace(buffer, sampleCount, gain)
    }

    @JvmStatic
    private external fun directBufferGainInPlace(
        buffer: ByteBuffer,
        sampleCount: Int,
        gain: Float,
    ): Boolean
}
