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
import uniffi.rechord_core.formatDuplicateSpecsLabel
import uniffi.rechord_core.isHiResAudio
import uniffi.rechord_core.parsePlaylistContent
import uniffi.rechord_core.parseReleaseDate
import uniffi.rechord_core.parseYear
import uniffi.rechord_core.rankDuplicateCandidates
import uniffi.rechord_core.readAudioTags
import uniffi.rechord_core.repairSwappedUtf16Ascii
import uniffi.rechord_core.scanDirectoryAudioFiles
import uniffi.rechord_core.splitArtists
import uniffi.rechord_core.splitGenres
import uniffi.rechord_core.writeAudioTags

/**
 * Single entry point into ReChord's native Rust core (`librechord_core.so`).
 *
 * Rust is the sole source of truth across Android 8.0+ (API 26..36, arm64-v8a,
 * armeabi-v7a, x86_64) and host JVM tests — no duplicate Kotlin fallbacks.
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

    private fun requireLoaded() {
        check(loadResult) { "ReChord native Rust core (librechord_core) failed to load" }
    }

    fun versionOrNull(): String? =
        if (isAvailable) runCatching { coreVersion() }.getOrNull() else null

    /** Opens (or returns the already-open) unified SQLite store at [dbFile]. */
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

    /** Opens an isolated SQLite store at [dbFile] without mutating the singleton app store. */
    fun openIsolatedStore(dbFile: File): StoreHandle {
        requireLoaded()
        return StoreHandle.open(dbFile.absolutePath)
    }

    /** Opens an isolated in-memory SQLite store for unit tests. */
    fun openInMemoryStore(): StoreHandle {
        requireLoaded()
        return StoreHandle.openInMemory()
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
    ): Boolean {
        requireLoaded()
        return runCatching {
            writeAudioTags(path, tags, coverBytes, coverMime, replaceCover)
            true
        }.getOrDefault(false)
    }

    fun parsePlaylist(content: String, fileName: String? = null): FfiParsedPlaylist {
        requireLoaded()
        return parsePlaylistContent(content, fileName)
    }

    fun repairUtf16Ascii(text: String): String {
        requireLoaded()
        return repairSwappedUtf16Ascii(text)
    }

    fun isHiRes(
        ext: String?,
        sampleRateHz: Int?,
        bitsPerSample: Int?,
        codec: String? = null,
        isLossless: Boolean? = null,
    ): Boolean {
        requireLoaded()
        return isHiResAudio(ext, sampleRateHz, bitsPerSample, codec, isLossless)
    }

    fun parseDate(raw: String?): String? {
        requireLoaded()
        return parseReleaseDate(raw)
    }

    fun parseYearValue(raw: String?): Int? {
        requireLoaded()
        return parseYear(raw)
    }

    fun splitArtistsList(
        raw: String,
        libraryProtected: List<String> = emptyList(),
        knownSoloArtists: List<String> = emptyList(),
    ): List<String> {
        requireLoaded()
        return splitArtists(raw, libraryProtected, knownSoloArtists)
    }

    fun splitGenresList(raw: String): List<String> {
        requireLoaded()
        return splitGenres(raw)
    }

    fun findDuplicates(
        candidates: List<FfiDuplicateCandidate>,
        dismissedSignatures: List<String> = emptyList(),
    ): List<FfiDuplicateGroup> {
        requireLoaded()
        return findDuplicateTracks(candidates, dismissedSignatures)
    }

    fun rankDuplicates(candidates: List<FfiDuplicateCandidate>): List<String> {
        requireLoaded()
        return rankDuplicateCandidates(candidates)
    }

    fun formatDuplicateSpecs(candidate: FfiDuplicateCandidate): String {
        requireLoaded()
        return formatDuplicateSpecsLabel(candidate)
    }

    fun scanDirectories(
        roots: List<String>,
        excludedRoots: List<String>,
        existingRevisions: List<FfiFileRevision> = emptyList(),
    ): FfiDirectoryScanResult {
        requireLoaded()
        return scanDirectoryAudioFiles(roots, excludedRoots, existingRevisions)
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
