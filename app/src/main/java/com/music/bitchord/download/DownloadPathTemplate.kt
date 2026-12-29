/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.download

import com.music.bitchord.data.model.Song
import com.music.bitchord.rust.ReChordNative
import uniffi.rechord_core.FfiTemplateMetadata
import uniffi.rechord_core.FfiTemplateValidationError
import uniffi.rechord_core.FfiTemplateValidationWarning

/**
 * Download folder/file path template facade backed by Rust
 * (`rechord-download::path_template`) as sole source of truth for parsing,
 * validation, sanitisation, UTF-8 byte-boundary truncation, and rendering.
 */
object DownloadPathTemplate {

    const val DEFAULT_TEMPLATE = "{albumartist}/{album}/{artist} - {title}"
    const val DEFAULT_PLAYLIST_TEMPLATE = "Playlists/{playlist}/{tracknumber} - {artist} - {title}"

    val SONG_PRESETS: List<String> = listOf(
        DEFAULT_TEMPLATE,
        "{artist} - {title}",
        "{albumartist}/{album}/{title}",
        "{albumartist}/{artist} - {album}/{artist} - {title}",
    )

    val PLAYLIST_PRESETS: List<String> = listOf(
        DEFAULT_PLAYLIST_TEMPLATE,
        "Playlists/{playlist}/{artist} - {title}",
    )

    val ALLOWED_TAGS: List<String> = listOf(
        "artist",
        "albumartist",
        "title",
        "album",
        "tracknumber",
        "playlist",
    )

    /** Maximum UTF-8 bytes per folder segment. */
    const val MAX_FOLDER_BYTES = 100

    /** Maximum UTF-8 bytes for the rendered file stem (leaves room for ` (n)` + `.ext`). */
    const val MAX_STEM_BYTES = 180

    /** Hard filesystem ceiling for a single path component in UTF-8 bytes. */
    const val MAX_FILE_NAME_BYTES = 255

    data class Metadata(
        val title: String,
        val artist: String,
        val albumArtist: String? = null,
        val album: String? = null,
        val trackNumber: Int? = null,
        val playlist: String? = null,
        val id: String = "",
    )

    data class RenderedPath(
        val folders: List<String>,
        val fileName: String,
    ) {
        val relativeFolder: String get() = folders.joinToString("/")
        val relativePath: String get() = if (folders.isEmpty()) fileName else "$relativeFolder/$fileName"
    }

    sealed interface ValidationError {
        data object Empty : ValidationError
        data object LeadingSlash : ValidationError
        data object TrailingSlash : ValidationError
        data object EmptySegment : ValidationError
        data object ParentTraversal : ValidationError
        data object DriveOrSchemePrefix : ValidationError
        data object UnclosedBrace : ValidationError
        data object StrayClosingBrace : ValidationError
        data object NestedBrace : ValidationError
        data object EmptyTag : ValidationError
        data class UnknownTag(val found: String, val suggestion: String?) : ValidationError
        data class IllegalCharacter(val char: Char) : ValidationError
        data object MissingUniqueTag : ValidationError

        fun defaultMessage(): String = when (this) {
            Empty -> "Template cannot be empty."
            LeadingSlash -> "Template cannot start with /."
            TrailingSlash -> "Template cannot end with / — it must end with a file name."
            EmptySegment -> "Template cannot contain empty folder segments (//)."
            ParentTraversal -> "Template cannot contain .. segments."
            DriveOrSchemePrefix -> "Template cannot start with a drive letter or URI prefix."
            UnclosedBrace -> "Unclosed { in template."
            StrayClosingBrace -> "Unexpected } without matching {."
            NestedBrace -> "Nested { inside a tag is not allowed."
            EmptyTag -> "Empty {} tag is not allowed."
            is UnknownTag -> if (suggestion != null) {
                "Unknown tag {$found}. Did you mean {$suggestion}?"
            } else {
                "Unknown tag {$found}."
            }
            is IllegalCharacter -> "Character '$char' is not allowed in file or folder names."
            MissingUniqueTag -> "The file name part must include {title}."
        }
    }

    sealed interface ValidationWarning {
        data object PlaylistTagInSongTemplate : ValidationWarning
    }

    data class ValidationResult(
        val error: ValidationError? = null,
        val warning: ValidationWarning? = null,
    ) {
        val isValid: Boolean get() = error == null
    }

    fun validate(rawTemplate: String, isPlaylist: Boolean = false): ValidationResult {
        val res = ReChordNative.validateDownloadTemplate(rawTemplate, isPlaylist)
        return ValidationResult(
            error = res.error?.toValidationError(),
            warning = res.warning?.toValidationWarning(),
        )
    }

    /** Returns [rawTemplate] when valid, otherwise the default for [isPlaylist]. */
    fun effective(rawTemplate: String?, isPlaylist: Boolean = false): String =
        ReChordNative.effectiveDownloadTemplate(rawTemplate, isPlaylist)

    /**
     * Insert [token] at the active cursor/selection range in [text], returning
     * the updated string and the new cursor offset right after [token].
     */
    fun insertTagAtCursor(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        token: String,
    ): Pair<String, Int> {
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(start, text.length)
        val updated = text.substring(0, start) + token + text.substring(end)
        return updated to (start + token.length)
    }

    /**
     * Resolve `{albumartist}` for a track: explicit album page artist first,
     * then local album artist, then lead credited artist, then display artist.
     */
    fun albumArtistFor(song: Song, explicitAlbumArtist: String? = null): String? =
        explicitAlbumArtist?.trim()?.takeIf { it.isNotEmpty() }
            ?: song.localAlbumArtist?.trim()?.takeIf { it.isNotEmpty() }
            ?: song.artists.firstOrNull()?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: song.artist.trim().takeIf { it.isNotEmpty() }

    /**
     * Extract an album artist name from a page header subtitle such as
     * `"The Weeknd"` or `"Album • The Weeknd • 2020"`, ignoring type/year tokens.
     */
    fun extractAlbumArtistFromSubtitle(subtitle: String?): String? =
        ReChordNative.extractAlbumArtistFromSubtitle(subtitle)

    /**
     * Prepare a tapped list of songs for download: filter tracks that already
     * have a copy in the target folder, and stamp collection cover art, album
     * name, album artist, and track index.
     */
    fun prepareForDownload(
        requested: List<Song>,
        savedCopies: Map<String, List<SavedCopy>>,
        from: DownloadTarget?,
    ): List<Song> {
        val cover = from?.thumbnailUrl?.takeIf { it.isNotBlank() }
        val albumTitle = from?.takeIf { !it.playlist }?.title?.takeIf { it.isNotBlank() }
        val albumArtist = from?.takeIf { !it.playlist }?.let { extractAlbumArtistFromSubtitle(it.subtitle) }
        val origin = from?.toOrigin()
        val metadata = Downloads.savedMetadataSnapshot()
        val recordingIndex = Downloads.buildRecordingIndex(metadata)
        return requested.mapIndexedNotNull { index, song ->
            val enriched = song.copy(
                thumbnailUrl = if (song.thumbnailUrl.isNullOrBlank() && cover != null) cover else song.thumbnailUrl,
                albumName = if (song.albumName.isNullOrBlank() && albumTitle != null) albumTitle else song.albumName,
                localAlbumArtist = song.localAlbumArtist ?: albumArtist,
                trackNumber = song.trackNumber ?: (index + 1).takeIf { from != null },
            )
            val targetFolder = Downloads.targetFolderFor(enriched, origin)
            val existing = Downloads.existingCopy(
                song = enriched,
                preferredFolder = targetFolder,
                copies = savedCopies,
                metadata = metadata,
                recordingIndex = recordingIndex,
            ) { !Downloads.isMissingLocalFile(it) }
            if (existing != null && existing.sameVideoId) {
                return@mapIndexedNotNull null
            }
            enriched
        }
    }

    fun metadataFor(
        song: Song,
        explicitAlbumArtist: String? = null,
        playlistTitle: String? = null,
        trackNumberOverride: Int? = null,
    ): Metadata = Metadata(
        title = song.title,
        artist = song.artist,
        albumArtist = albumArtistFor(song, explicitAlbumArtist),
        album = song.albumName,
        trackNumber = trackNumberOverride ?: song.trackNumber,
        playlist = playlistTitle,
        id = song.videoId,
    )

    fun render(
        template: String?,
        meta: Metadata,
        extension: String,
        isPlaylist: Boolean = false,
    ): RenderedPath {
        val rendered = ReChordNative.renderDownloadTemplate(
            template = template,
            meta = FfiTemplateMetadata(
                title = meta.title,
                artist = meta.artist,
                albumArtist = meta.albumArtist,
                album = meta.album,
                trackNumber = meta.trackNumber,
                playlist = meta.playlist,
                id = meta.id,
            ),
            extension = extension,
            isPlaylist = isPlaylist,
        )
        return RenderedPath(folders = rendered.folders, fileName = rendered.fileName)
    }

    /** Live preview pair: (with album metadata, without album metadata). */
    fun preview(template: String, isPlaylist: Boolean): Pair<String, String> {
        val withAlbum = Metadata(
            title = "Blinding Lights",
            artist = "The Weeknd",
            albumArtist = "The Weeknd",
            album = "After Hours",
            trackNumber = if (isPlaylist) 1 else 9,
            playlist = if (isPlaylist) "Gym Mix" else null,
            id = "fHI8X4OXluQ",
        )
        val withoutAlbum = Metadata(
            title = "Blinding Lights",
            artist = "The Weeknd",
            albumArtist = "The Weeknd",
            album = null,
            trackNumber = if (isPlaylist) 1 else null,
            playlist = if (isPlaylist) "Gym Mix" else null,
            id = "fHI8X4OXluQ",
        )
        return render(template, withAlbum, "m4a", isPlaylist).relativePath to
            render(template, withoutAlbum, "m4a", isPlaylist).relativePath
    }

    internal fun sanitiseSegment(raw: String): String = ReChordNative.sanitiseDownloadSegment(raw)

    /** Truncate [input] to at most [maxBytes] UTF-8 bytes without splitting code points. */
    internal fun truncateUtf8(input: String, maxBytes: Int): String =
        ReChordNative.truncateUtf8Segment(input, maxBytes)

    /** Allocate `stem (n).ext` guaranteed to stay within [maxBytes] UTF-8 bytes. */
    internal fun nextAvailableName(
        name: String,
        maxBytes: Int = MAX_FILE_NAME_BYTES,
        taken: (String) -> Boolean,
    ): String {
        var suffix = 2
        while (true) {
            val candidate = ReChordNative.formatNumberedDownloadName(name, suffix, maxBytes)
            if (!taken(candidate)) return candidate
            suffix++
        }
    }

    private fun FfiTemplateValidationError.toValidationError(): ValidationError = when (this) {
        is FfiTemplateValidationError.Empty -> ValidationError.Empty
        is FfiTemplateValidationError.LeadingSlash -> ValidationError.LeadingSlash
        is FfiTemplateValidationError.TrailingSlash -> ValidationError.TrailingSlash
        is FfiTemplateValidationError.EmptySegment -> ValidationError.EmptySegment
        is FfiTemplateValidationError.ParentTraversal -> ValidationError.ParentTraversal
        is FfiTemplateValidationError.DriveOrSchemePrefix -> ValidationError.DriveOrSchemePrefix
        is FfiTemplateValidationError.UnclosedBrace -> ValidationError.UnclosedBrace
        is FfiTemplateValidationError.StrayClosingBrace -> ValidationError.StrayClosingBrace
        is FfiTemplateValidationError.NestedBrace -> ValidationError.NestedBrace
        is FfiTemplateValidationError.EmptyTag -> ValidationError.EmptyTag
        is FfiTemplateValidationError.UnknownTag -> ValidationError.UnknownTag(found, suggestion)
        is FfiTemplateValidationError.IllegalCharacter -> ValidationError.IllegalCharacter(ch.first())
        is FfiTemplateValidationError.MissingUniqueTag -> ValidationError.MissingUniqueTag
    }

    private fun FfiTemplateValidationWarning.toValidationWarning(): ValidationWarning = when (this) {
        FfiTemplateValidationWarning.PLAYLIST_TAG_IN_SONG_TEMPLATE ->
            ValidationWarning.PlaylistTagInSongTemplate
    }
}
