package com.music.bitchord.rust

import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import uniffi.rechord_core.CmafFlacSession
import uniffi.rechord_core.FfiBreadcrumb
import uniffi.rechord_core.FfiCoverArtSpec
import uniffi.rechord_core.FfiDashPlan
import uniffi.rechord_core.FfiDirectoryScanResult
import uniffi.rechord_core.FfiDuplicateCandidate
import uniffi.rechord_core.FfiDuplicateGroup
import uniffi.rechord_core.FfiEditableTags
import uniffi.rechord_core.FfiExtraTagPayload
import uniffi.rechord_core.FfiExtractedPicture
import uniffi.rechord_core.FfiFastTags
import uniffi.rechord_core.FfiFileRevision
import uniffi.rechord_core.FfiHlsPlaylist
import uniffi.rechord_core.FfiMigrationReport
import uniffi.rechord_core.FfiMp4Box
import uniffi.rechord_core.FfiMp4Sample
import uniffi.rechord_core.FfiMqaInfo
import uniffi.rechord_core.FfiParsedPlaylist
import uniffi.rechord_core.FfiRangeReader
import uniffi.rechord_core.FfiRenderedPath
import uniffi.rechord_core.FfiRva2Result
import uniffi.rechord_core.FfiTemplateMetadata
import uniffi.rechord_core.FfiTemplateValidationResult
import uniffi.rechord_core.ReChordFfiException
import uniffi.rechord_core.StoreHandle
import uniffi.rechord_core.buildDashHlsPlaylist
import uniffi.rechord_core.cleanId3GenreValue
import uniffi.rechord_core.cmafStripM4aSegment
import uniffi.rechord_core.computeOggCrc32
import uniffi.rechord_core.coreVersion
import uniffi.rechord_core.decodeId3Rva2Bytes
import uniffi.rechord_core.effectiveDownloadTemplate
import uniffi.rechord_core.ensureMp4SidxBytes
import uniffi.rechord_core.extractAlbumArtistSubtitle
import uniffi.rechord_core.extractEmbeddedArtBytes
import uniffi.rechord_core.extractEmbeddedArtPath
import uniffi.rechord_core.extractEmbeddedArtReader
import uniffi.rechord_core.extractEmbeddedLyricsBytes
import uniffi.rechord_core.extractEmbeddedLyricsPath
import uniffi.rechord_core.extractEmbeddedLyricsReader
import uniffi.rechord_core.findDuplicateTracks
import uniffi.rechord_core.formatDuplicateSpecsLabel
import uniffi.rechord_core.formatNumberedDownloadName
import uniffi.rechord_core.id3v1GenreNameValue
import uniffi.rechord_core.isHiResAudio
import uniffi.rechord_core.joinUniqueTagValues
import uniffi.rechord_core.mp4BoxesFragmentDuration
import uniffi.rechord_core.mp4BoxesParse
import uniffi.rechord_core.mp4BoxesSamples
import uniffi.rechord_core.parseDashManifest
import uniffi.rechord_core.parseExtended80Bytes
import uniffi.rechord_core.parseHlsPlaylist
import uniffi.rechord_core.parseMqaTags
import uniffi.rechord_core.parsePlaylistContent
import uniffi.rechord_core.parseReleaseDate
import uniffi.rechord_core.parseReplayGainDbValue
import uniffi.rechord_core.parseReplayGainPeakValue
import uniffi.rechord_core.parseTagNumber
import uniffi.rechord_core.parseVorbisCommentBytes
import uniffi.rechord_core.parseVorbisReleaseDateMap
import uniffi.rechord_core.parseVorbisYearMap
import uniffi.rechord_core.parseYear
import uniffi.rechord_core.rankDuplicateCandidates
import uniffi.rechord_core.readAudioTags
import uniffi.rechord_core.readAudioTagsFromBytes
import uniffi.rechord_core.readAudioTagsFromFd
import uniffi.rechord_core.readEmbeddedPictureFromBytes
import uniffi.rechord_core.readEmbeddedPictureFromPath
import uniffi.rechord_core.readId3v2TagsFromBytes
import uniffi.rechord_core.renderDownloadTemplate
import uniffi.rechord_core.replayPrimaryArtist
import uniffi.rechord_core.repairSwappedUtf16Ascii
import uniffi.rechord_core.resolveId3ReleaseDateValue
import uniffi.rechord_core.rewriteAudioTagsBytes
import uniffi.rechord_core.rewriteAudioTagsStreaming
import uniffi.rechord_core.rewriteHlsPlaylistLocal
import uniffi.rechord_core.sanitiseDownloadSegment
import uniffi.rechord_core.scanDirectoryAudioFiles
import uniffi.rechord_core.splitArtists
import uniffi.rechord_core.splitGenres
import uniffi.rechord_core.supportsTagWriteExtension
import uniffi.rechord_core.truncateUtf8Segment
import uniffi.rechord_core.validateDownloadTemplate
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

    // ── Binary Audio Tag Reading ──────────────────────────────────────────

    fun readTags(path: String): FfiFastTags? {
        requireLoaded()
        return runCatching { readAudioTags(path) }.getOrNull()
    }

    fun readTagsFromBytes(bytes: ByteArray, ext: String, fileSize: Long = -1L): FfiFastTags? {
        requireLoaded()
        return readAudioTagsFromBytes(bytes, ext, fileSize)
    }

    fun readTagsFromFd(fd: Int, ext: String, fileSize: Long = -1L): FfiFastTags? {
        requireLoaded()
        return readAudioTagsFromFd(fd, ext, fileSize)
    }

    fun readId3v2FromBytes(bytes: ByteArray, maxBytes: Int): FfiFastTags? {
        requireLoaded()
        return readId3v2TagsFromBytes(bytes, maxBytes)
    }

    fun readEmbeddedPicture(path: String, maxBytes: Int): ByteArray? {
        requireLoaded()
        return readEmbeddedPictureFromPath(path, maxBytes)
    }

    fun readEmbeddedPictureBytes(bytes: ByteArray, ext: String, maxBytes: Int): ByteArray? {
        requireLoaded()
        return readEmbeddedPictureFromBytes(bytes, ext, maxBytes)
    }

    // ── Binary Audio Tag Writing ──────────────────────────────────────────

    fun supportsWriteExtension(ext: String?): Boolean {
        requireLoaded()
        return supportsTagWriteExtension(ext)
    }

    fun rewriteTagsStreaming(
        inputPath: String,
        outputPath: String,
        extHint: String?,
        tags: FfiEditableTags?,
        extras: FfiExtraTagPayload = emptyExtraPayload(),
    ): Boolean {
        requireLoaded()
        return rewriteAudioTagsStreaming(inputPath, outputPath, extHint, tags, extras)
    }

    fun rewriteTagsBytes(
        bytes: ByteArray,
        extHint: String,
        tags: FfiEditableTags?,
        extras: FfiExtraTagPayload = emptyExtraPayload(),
    ): ByteArray? {
        requireLoaded()
        return rewriteAudioTagsBytes(bytes, extHint, tags, extras)
    }

    fun ensureMp4Sidx(bytes: ByteArray): ByteArray? {
        requireLoaded()
        return ensureMp4SidxBytes(bytes)
    }

    fun emptyExtraPayload(): FfiExtraTagPayload = FfiExtraTagPayload(
        plainLyrics = null,
        wordLyrics = null,
        coverArt = null,
        replaceCover = false,
        ensureSidx = false,
        preserveBlankTags = false,
    )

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

    // ── Tag Metadata Helpers ──────────────────────────────────────────────

    fun parseMqa(comments: Map<String, String>): FfiMqaInfo {
        requireLoaded()
        return parseMqaTags(comments)
    }

    fun joinUniqueTags(existing: String?, addition: String): String {
        requireLoaded()
        return joinUniqueTagValues(existing, addition)
    }

    fun parseVorbisComment(data: ByteArray): Map<String, String> {
        requireLoaded()
        return parseVorbisCommentBytes(data)
    }

    fun parseVorbisYear(comments: Map<String, String>): Int? {
        requireLoaded()
        return parseVorbisYearMap(comments)
    }

    fun parseVorbisReleaseDate(comments: Map<String, String>): String? {
        requireLoaded()
        return parseVorbisReleaseDateMap(comments)
    }

    fun resolveId3ReleaseDate(
        year: Int?,
        primaryDate: String?,
        fallbackDate: String?,
        tdatRaw: String?,
    ): String? {
        requireLoaded()
        return resolveId3ReleaseDateValue(year, primaryDate, fallbackDate, tdatRaw)
    }

    fun cleanId3Genre(raw: String?, allowBareNumeric: Boolean = true): String? {
        requireLoaded()
        return cleanId3GenreValue(raw, allowBareNumeric)
    }

    fun id3v1GenreName(index: Int): String? {
        requireLoaded()
        return id3v1GenreNameValue(index)
    }

    fun parseReplayGainDb(raw: String?): Float? {
        requireLoaded()
        return parseReplayGainDbValue(raw)
    }

    fun parseReplayGainPeak(raw: String?): Float? {
        requireLoaded()
        return parseReplayGainPeakValue(raw)
    }

    fun decodeId3Rva2(data: ByteArray): FfiRva2Result? {
        requireLoaded()
        return decodeId3Rva2Bytes(data)
    }

    fun parseExtended80(data: ByteArray): Double {
        requireLoaded()
        return parseExtended80Bytes(data)
    }

    fun parseNumber(raw: String?): Int? {
        requireLoaded()
        return parseTagNumber(raw)
    }

    fun oggCrc32(data: ByteArray): Int {
        requireLoaded()
        return computeOggCrc32(data)
    }

    // ── Playlists, Splitters, Duplicates, Scanner ─────────────────────────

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

    // ── Phase 3A: Ranged Embedded Art & Embedded Lyrics ──────────────────

    fun extractEmbeddedArt(reader: FfiRangeReader): FfiExtractedPicture? {
        requireLoaded()
        return extractEmbeddedArtReader(reader)
    }

    fun extractEmbeddedArtFromPath(path: String): FfiExtractedPicture? {
        requireLoaded()
        return extractEmbeddedArtPath(path)
    }

    fun extractEmbeddedArtFromBytes(bytes: ByteArray): FfiExtractedPicture? {
        requireLoaded()
        return extractEmbeddedArtBytes(bytes)
    }

    fun extractEmbeddedLyrics(reader: FfiRangeReader): String? {
        requireLoaded()
        return extractEmbeddedLyricsReader(reader)
    }

    fun extractEmbeddedLyricsFromPath(path: String): String? {
        requireLoaded()
        return extractEmbeddedLyricsPath(path)
    }

    fun extractEmbeddedLyricsFromBytes(bytes: ByteArray): String? {
        requireLoaded()
        return extractEmbeddedLyricsBytes(bytes)
    }

    // ── Phase 3A: Download MP4 Boxes, CMAF Muxer, DASH, HLS & Templates ─

    fun mp4BoxesParse(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): List<FfiMp4Box> {
        requireLoaded()
        return uniffi.rechord_core.mp4BoxesParse(bytes, start, end)
    }

    fun mp4BoxesSamples(
        bytes: ByteArray,
        moof: FfiMp4Box,
        trackId: Long,
        trexDuration: Long,
        trexSize: Long,
    ): List<FfiMp4Sample>? {
        requireLoaded()
        return uniffi.rechord_core.mp4BoxesSamples(bytes, moof, trackId, trexDuration, trexSize)
    }

    fun mp4BoxesFragmentDuration(
        bytes: ByteArray,
        moof: FfiMp4Box,
        trackId: Long,
        trexDuration: Long,
        trexSize: Long,
    ): Long? {
        requireLoaded()
        return uniffi.rechord_core.mp4BoxesFragmentDuration(bytes, moof, trackId, trexDuration, trexSize)
    }

    fun stripM4aSegment(segment: ByteArray): ByteArray {
        requireLoaded()
        return cmafStripM4aSegment(segment)
    }

    fun openCmafFlacSession(init: ByteArray, cacheDir: String): CmafFlacSession {
        requireLoaded()
        return unwrapDownload { CmafFlacSession.open(init, cacheDir) }
    }

    fun parseDash(manifest: String): FfiDashPlan {
        requireLoaded()
        return unwrapDownload { parseDashManifest(manifest) }
    }

    fun buildDashPlaylist(plan: FfiDashPlan): String {
        requireLoaded()
        return buildDashHlsPlaylist(plan)
    }

    fun parseHls(playlist: String, requireInit: Boolean): FfiHlsPlaylist {
        requireLoaded()
        return unwrapDownload { parseHlsPlaylist(playlist, requireInit) }
    }

    fun rewriteHlsLocal(playlist: String, localNames: Map<String, String>): String {
        requireLoaded()
        return rewriteHlsPlaylistLocal(playlist, localNames)
    }

    fun validateDownloadTemplate(rawTemplate: String, isPlaylist: Boolean): FfiTemplateValidationResult {
        requireLoaded()
        return uniffi.rechord_core.validateDownloadTemplate(rawTemplate, isPlaylist)
    }

    fun effectiveDownloadTemplate(rawTemplate: String?, isPlaylist: Boolean): String {
        requireLoaded()
        return uniffi.rechord_core.effectiveDownloadTemplate(rawTemplate, isPlaylist)
    }

    fun renderDownloadTemplate(
        template: String?,
        meta: FfiTemplateMetadata,
        extension: String,
        isPlaylist: Boolean,
    ): FfiRenderedPath {
        requireLoaded()
        return uniffi.rechord_core.renderDownloadTemplate(template, meta, extension, isPlaylist)
    }

    fun sanitiseDownloadSegment(raw: String): String {
        requireLoaded()
        return uniffi.rechord_core.sanitiseDownloadSegment(raw)
    }

    fun truncateUtf8Segment(input: String, maxBytes: Int): String {
        requireLoaded()
        return uniffi.rechord_core.truncateUtf8Segment(input, maxBytes)
    }

    fun formatNumberedDownloadName(name: String, suffix: Int, maxBytes: Int): String {
        requireLoaded()
        return uniffi.rechord_core.formatNumberedDownloadName(name, suffix, maxBytes)
    }

    fun extractAlbumArtistFromSubtitle(subtitle: String?): String? {
        requireLoaded()
        return extractAlbumArtistSubtitle(subtitle)
    }

    fun replayPrimaryArtist(credit: String): String? {
        requireLoaded()
        return uniffi.rechord_core.replayPrimaryArtist(credit)
    }

    fun foldAccents(text: String): String {
        requireLoaded()
        return uniffi.rechord_core.foldAccentsText(text)
    }

    fun normalizeAlbumArtist(raw: String?): String? {
        requireLoaded()
        return uniffi.rechord_core.normalizeAlbumArtistName(raw)
    }

    fun normalizeAlbumTitle(raw: String?): String? {
        requireLoaded()
        return uniffi.rechord_core.normalizeAlbumTitleName(raw)
    }

    fun deepestCommonDirectory(paths: List<String>, floor: String): String {
        requireLoaded()
        return uniffi.rechord_core.deepestCommonDirectory(paths, floor)
    }

    fun immediateChildDirectories(parent: String, allDirs: List<String>): List<String> {
        requireLoaded()
        return uniffi.rechord_core.immediateChildDirectories(parent, allDirs)
    }

    fun buildDirectoryBreadcrumbs(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
        internalLabel: String,
    ): List<FfiBreadcrumb> {
        requireLoaded()
        return uniffi.rechord_core.buildDirectoryBreadcrumbs(
            dirPath,
            volumeLabels,
            externalFallback,
            internalLabel,
        )
    }

    fun formatReadableDirectoryPath(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): String {
        requireLoaded()
        return uniffi.rechord_core.formatReadableDirectoryPath(dirPath, volumeLabels, externalFallback)
    }

    fun resolveDirectoryVolumeRoot(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): String {
        requireLoaded()
        return uniffi.rechord_core.resolveDirectoryVolumeRoot(dirPath, volumeLabels, externalFallback)
    }

    fun resolveDirectoryExternalRoot(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): FfiBreadcrumb? {
        requireLoaded()
        return uniffi.rechord_core.resolveDirectoryExternalRoot(dirPath, volumeLabels, externalFallback)
    }

    inline fun <T> unwrapDownload(block: () -> T): T = try {
        block()
    } catch (e: ReChordFfiException.Download) {
        throw IllegalStateException(e.msg, e)
    } catch (e: ReChordFfiException.Io) {
        throw java.io.IOException(e.msg, e)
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
