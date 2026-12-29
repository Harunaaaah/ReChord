package com.music.bitchord.data.local

import com.music.bitchord.data.model.Song
import com.music.bitchord.rust.ReChordNative

/**
 * Folder-tree, breadcrumb, and storage-root presentation helpers extracted from [LocalGroups].
 *
 * All pure path, volume-root, prefix, and breadcrumb rules delegate directly to Rust
 * (`rechord-library::groups`) via [ReChordNative] — single source of truth, zero duplicate Kotlin copy.
 */
internal object LocalGroupPaths {

    fun directoryOf(song: Song): String? =
        song.localPath?.replace('\\', '/')?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }

    fun albumRootOf(song: Song): String =
        directoryOf(song)?.let { path ->
            if (LocalArtworkDecoration.isDiscSubfolderName(path.substringAfterLast('/'))) {
                path.substringBeforeLast('/', path)
            } else {
                path
            }
        }.orEmpty()

    fun readablePath(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): String = ReChordNative.formatReadableDirectoryPath(dirPath, volumeLabels, externalFallback)

    fun breadcrumbsForPath(
        dirPath: String,
        volumeLabels: Map<String, String> = emptyMap(),
        externalFallback: String = "External Storage",
        internalLabel: String = "Internal Storage",
    ): List<Pair<String, String>> =
        ReChordNative.buildDirectoryBreadcrumbs(
            dirPath = dirPath,
            volumeLabels = volumeLabels,
            externalFallback = externalFallback,
            internalLabel = internalLabel,
        ).map { it.path to it.label }

    fun deepestCommonDir(paths: List<String>, floor: String): String =
        ReChordNative.deepestCommonDirectory(paths, floor)

    fun immediateChildDirPaths(parent: String, allDirs: Collection<String>): List<String> =
        ReChordNative.immediateChildDirectories(parent, allDirs.toList())

    fun externalRoot(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): Pair<String, String>? =
        ReChordNative.resolveDirectoryExternalRoot(dirPath, volumeLabels, externalFallback)
            ?.let { it.path to it.label }

    fun volumeRootOf(
        dir: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): String = ReChordNative.resolveDirectoryVolumeRoot(dir, volumeLabels, externalFallback)

    fun songsUnderDir(dirPath: String, byDir: Map<String, List<Song>>): List<Song> {
        val prefix = if (dirPath == "/") "/" else "$dirPath/"
        var matchedDirs = 0
        var singleList: List<Song>? = null
        val out = ArrayList<Song>()
        for ((d, list) in byDir) {
            if (d == dirPath || d.startsWith(prefix)) {
                matchedDirs++
                if (matchedDirs == 1) {
                    singleList = list
                } else {
                    if (matchedDirs == 2) out.addAll(singleList!!)
                    out.addAll(list)
                }
            }
        }
        return when (matchedDirs) {
            0 -> emptyList()
            1 -> singleList!!.sortedForFolder(sameDirectory = true)
            else -> out.sortedForFolder(sameDirectory = false)
        }
    }
}
