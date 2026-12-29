package com.music.bitchord.data.local

import com.music.bitchord.data.model.Song
import com.music.bitchord.rust.ReChordNative
import java.util.Locale

/**
 * Multi-artist splitter backed solely by Rust (`rechord-library::splitter`).
 *
 * Uses universal structural rules (tight initialism slashes, comma suffixes and
 * single-word `"The <Epithet>"` names, single-word ampersand band series, and
 * reduplicated echo names) plus data-driven library learning from `ALBUMARTIST`,
 * consistent folder-scoped multi-track album credits, and known standalone solo
 * artists — with zero hardcoded artist lists.
 */
internal object LocalArtistSplitter {

    /** Precomputed per-library hints kept in O(1) lookup sets so FFI calls stay O(|raw|). */
    data class LibraryHints(
        val protectedNames: List<String> = emptyList(),
        val knownSoloLower: Set<String> = emptySet(),
    )

    private val FEAT_WORD_REGEX = Regex("""(?i)\b(?:featuring|feat|ft)(?:\.\s*|\s+)(?=[^\s,;)\]])""")
    private val SOLO_CANDIDATE_SPLIT_REGEX = Regex(
        """(?i)(?:\u0000|[;,|/\\\u3001\uFF0C\uFF1B\uFF0F\u2022]|\b(?:featuring|feat|ft)(?:\.\s*|\s+)(?=[^\s,;)\]]))""",
    )
    private val AMP_AND_SPLIT_REGEX = Regex("""(?i)\s*(?:&|\band\b)\s*""")

    private fun hasHardMultiValueDelimiter(raw: String): Boolean =
        ';' in raw || '|' in raw ||
            "\\\\" in raw ||
            '\u0000' in raw ||
            '\u3001' in raw || '\uFF0C' in raw || '\uFF1B' in raw || '\uFF0F' in raw ||
            " \u2022 " in raw ||
            " / " in raw || "//" in raw ||
            FEAT_WORD_REGEX.containsMatchIn(raw)

    /**
     * Extracts both protected atomic artist names and known standalone solo artist names
     * from [songs] in a single pass so ambiguous collaborations (`"Drake, The Weeknd"`,
     * `"Adele, Sia & Zayn"`) split cleanly whenever any constituent is credited solo in
     * the library while atomic bands stay intact.
     */
    fun libraryHints(songs: List<Song>): LibraryHints {
        if (songs.isEmpty()) return LibraryHints()
        val protectedOut = LinkedHashSet<String>()
        val standaloneLower = LinkedHashSet<String>()
        val albumArtistCounts = HashMap<String, HashMap<String, Int>>()

        for (song in songs) {
            val albumArtist = LocalGroups.normalizeAlbumArtist(song.localAlbumArtist)
            if (albumArtist != null &&
                !albumArtist.equals(LocalGroups.VARIOUS_ARTISTS, ignoreCase = true)
            ) {
                if ((',' in albumArtist || '/' in albumArtist) && !hasHardMultiValueDelimiter(albumArtist)) {
                    protectedOut.add(albumArtist)
                } else if (',' !in albumArtist && '/' !in albumArtist && !hasHardMultiValueDelimiter(albumArtist)) {
                    standaloneLower.add(albumArtist.lowercase(Locale.ROOT))
                }
            }

            val artist = song.artist.trim()
            if (artist.isEmpty()) continue
            if (',' !in artist && '/' !in artist && !hasHardMultiValueDelimiter(artist)) {
                standaloneLower.add(artist.lowercase(Locale.ROOT))
            } else if ((',' in artist || '/' in artist) && !hasHardMultiValueDelimiter(artist)) {
                val albumKey = song.albumName?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
                if (albumKey != null) {
                    val folderKey = song.normalizedFolderPath()?.lowercase(Locale.ROOT).orEmpty()
                    val scopedAlbumKey = "$albumKey\u0000$folderKey"
                    val counts = albumArtistCounts.getOrPut(scopedAlbumKey) { HashMap() }
                    counts[artist] = (counts[artist] ?: 0) + 1
                }
            }
        }

        for (counts in albumArtistCounts.values) {
            for ((candidate, count) in counts) {
                if (count < 2) continue
                val parts = candidate.split(',', '/').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
                if (parts.size >= 2 && parts.none { it in standaloneLower }) {
                    protectedOut.add(candidate)
                }
            }
        }
        return LibraryHints(
            protectedNames = protectedOut.toList(),
            knownSoloLower = standaloneLower,
        )
    }

    /** Convenience accessor returning the learned atomic artist names for [songs]. */
    fun protectedNamesFromLibrary(songs: List<Song>): Set<String> =
        libraryHints(songs).protectedNames.toSet()

    /**
     * Splits [raw] into individual credited artists via Rust structural rules + [hints].
     * Always returns at least one non-blank entry when [raw] is non-blank.
     */
    fun split(raw: String?, hints: LibraryHints): List<String> =
        splitInternal(raw, hints.protectedNames, hints.knownSoloLower)

    /**
     * Splits [raw] into individual credited artists via Rust structural rules + [libraryProtected]
     * and [knownSoloArtists].
     */
    fun split(
        raw: String?,
        libraryProtected: Set<String> = emptySet(),
        knownSoloArtists: Set<String> = emptySet(),
    ): List<String> = splitInternal(
        raw = raw,
        libraryProtected = if (libraryProtected.isEmpty()) emptyList() else libraryProtected.toList(),
        knownSoloLower = if (knownSoloArtists.isEmpty()) {
            emptySet()
        } else {
            knownSoloArtists.mapTo(HashSet(knownSoloArtists.size)) { it.trim().lowercase(Locale.ROOT) }
        },
    )

    /**
     * Filters [knownSoloLower] down to only the 0–4 candidate tokens present in [raw] so
     * UniFFI serialization stays O(|raw|) instead of O(|library|) on large libraries.
     */
    private fun matchingSoloTokens(raw: String, knownSoloLower: Set<String>): List<String> {
        if (knownSoloLower.isEmpty() || ',' !in raw) return emptyList()
        var matches: ArrayList<String>? = null
        fun trimUnbalancedBrackets(text: String): String {
            var s = text.trim()
            while (s.isNotEmpty()) {
                val next = when {
                    s.endsWith(')') && '(' !in s -> s.dropLast(1).trimEnd()
                    s.endsWith(']') && '[' !in s -> s.dropLast(1).trimEnd()
                    s.startsWith('(') && ')' !in s -> s.drop(1).trimStart()
                    s.startsWith('[') && ']' !in s -> s.drop(1).trimStart()
                    else -> break
                }
                s = next
            }
            return s
        }
        fun check(candidate: String) {
            val cleaned = trimUnbalancedBrackets(candidate)
            val norm = cleaned.lowercase(Locale.ROOT)
            if (norm.isNotEmpty() && norm in knownSoloLower) {
                val list = matches ?: ArrayList<String>(4).also { matches = it }
                if (norm !in list) list.add(norm)
            }
        }
        for (piece in SOLO_CANDIDATE_SPLIT_REGEX.split(raw)) {
            val trimmed = piece.trim()
            if (trimmed.isEmpty()) continue
            check(trimmed)
            if ('&' in trimmed || trimmed.contains(" and ", ignoreCase = true)) {
                for (sub in AMP_AND_SPLIT_REGEX.split(trimmed)) {
                    check(sub)
                }
            }
        }
        return matches ?: emptyList()
    }

    private fun splitInternal(
        raw: String?,
        libraryProtected: List<String>,
        knownSoloLower: Set<String>,
    ): List<String> {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()

        // Fast path: no potential delimiter characters at all.
        if (',' !in trimmed && ';' !in trimmed && '|' !in trimmed && '/' !in trimmed &&
            '\\' !in trimmed && '\u0000' !in trimmed &&
            '\u3001' !in trimmed && '\uFF0C' !in trimmed && '\uFF1B' !in trimmed &&
            '\uFF0F' !in trimmed && '\u2022' !in trimmed &&
            !trimmed.contains("feat", ignoreCase = true) &&
            !trimmed.contains("ft.", ignoreCase = true) &&
            !trimmed.contains(" ft ", ignoreCase = true)
        ) {
            return listOf(trimmed)
        }

        val relevantProtected = if (libraryProtected.isEmpty()) {
            emptyList()
        } else {
            libraryProtected.filter { trimmed.contains(it, ignoreCase = true) }
        }
        val relevantSolo = matchingSoloTokens(trimmed, knownSoloLower)
        return ReChordNative.splitArtistsList(trimmed, relevantProtected, relevantSolo)
            .ifEmpty { listOf(trimmed) }
    }
}
