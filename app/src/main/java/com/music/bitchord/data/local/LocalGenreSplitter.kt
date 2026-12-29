package com.music.bitchord.data.local

import com.music.bitchord.rust.ReChordNative

/**
 * Stateless splitter for local audio `GENRE` / `TCON` tags, backed solely by Rust
 * (`rechord-library::splitter`).
 */
internal object LocalGenreSplitter {

    /**
     * Splits [raw] into distinct genre display names, preserving first-seen order
     * and casing. Returns an empty list for null, blank, or delimiter-only input.
     */
    fun split(raw: String?): List<String> {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()

        // Fast path: single genre with no potential delimiter characters.
        if (',' !in trimmed && ';' !in trimmed && '|' !in trimmed &&
            '/' !in trimmed && '\\' !in trimmed && '\u0000' !in trimmed &&
            '\u3001' !in trimmed && '\uFF0C' !in trimmed && '\uFF1B' !in trimmed &&
            '\uFF0F' !in trimmed && '\u2022' !in trimmed
        ) {
            return listOf(trimmed)
        }

        return ReChordNative.splitGenresList(trimmed)
    }
}
