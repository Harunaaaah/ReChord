package com.music.bitchord.ui.player.lyrics

import com.music.bitchord.data.lyrics.LyricLine

/** Keep every unfinished vocal visible, including overlaps spanning more than two rows. */
internal fun activeLyricRows(lines: List<LyricLine>, positionMs: Long): List<Int> {
    val latest = lines.indexOfLast { it.timeMs <= positionMs }
    if (latest < 0) return emptyList()
    return (0..latest).filter { index ->
        val line = lines[index]
        index == latest || (!line.isGap &&
            (line.hasKnownEnd || line.background?.hasKnownEnd == true) &&
            line.timeMs <= positionMs && positionMs < line.endMs)
    }
}

internal const val COUNTERPOINT_SCROLL_ADVANCE_MS = 1_500L

/**
 * Pick which active row owns scroll/focus. Keep the uppermost unfinished row for
 * brief overlaps so short duets stay steady, and advance to the newest started
 * vocal once a held voice lags >= 1.5 s behind the latest countermelody entry
 * (staying anchored forward even after a short countermelody line finishes while
 * the held voice continues).
 */
internal fun scrollAnchorRow(
    activeRows: List<Int>,
    lines: List<LyricLine>,
    positionMs: Long,
): Int {
    if (activeRows.isEmpty()) return -1
    val oldest = activeRows.first()
    val newestActive = activeRows.last()
    val latestStarted = lines.indexOfLast { it.timeMs <= positionMs }
    val candidate = maxOf(newestActive, latestStarted)
    if (candidate <= oldest) return oldest
    val oldestStart = lines.getOrNull(oldest)?.timeMs ?: return oldest
    val candidateStart = lines.getOrNull(candidate)?.timeMs ?: return oldest
    return if (candidateStart - oldestStart >= COUNTERPOINT_SCROLL_ADVANCE_MS) candidate else oldest
}
