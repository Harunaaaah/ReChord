package com.music.bitchord

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.ui.player.lyrics.activeLyricRows
import com.music.bitchord.ui.player.lyrics.scrollAnchorRow
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricFocusTest {
    private val overlap = listOf(
        LyricLine(1_000, "upper", sungUntilMs = 4_000),
        LyricLine(2_000, "middle", sungUntilMs = 5_000),
        LyricLine(3_000, "lower", sungUntilMs = 6_000),
    )

    @Test fun upperLineKeepsAnchorAcrossThreeOverlappingVocals() {
        assertEquals(listOf(0, 1, 2), activeLyricRows(overlap, 3_500))
    }

    @Test fun anchorAdvancesExactlyWhenUpperVocalEnds() {
        assertEquals(listOf(1, 2), activeLyricRows(overlap, 4_000))
        assertEquals(listOf(2), activeLyricRows(overlap, 5_000))
    }

    @Test fun finishedMiddleRowDoesNotCutOffLongUpperVocal() {
        val lines = overlap.toMutableList()
        lines[1] = lines[1].copy(sungUntilMs = 2_900)
        assertEquals(listOf(0, 2), activeLyricRows(lines, 3_500))
    }

    @Test fun backgroundVocalKeepsItsParentRowAnchored() {
        val lines = listOf(
            LyricLine(1_000, "lead", sungUntilMs = 1_900,
                background = LyricLine(1_500, "echo", sungUntilMs = 3_000)),
            LyricLine(2_000, "next", sungUntilMs = 4_000),
        )
        assertEquals(listOf(0, 1), activeLyricRows(lines, 2_500))
        assertEquals(listOf(1), activeLyricRows(lines, 3_000))
    }

    @Test fun plainLrcAdvancesWithoutInventingAnOverlap() {
        val lines = overlap.map { it.copy(sungUntilMs = null) }
        assertEquals(listOf(1), activeLyricRows(lines, 2_500))
    }

    @Test fun backwardSeekRecomputesTheAnchor() {
        assertEquals(listOf(2), activeLyricRows(overlap, 5_500))
        assertEquals(listOf(0), activeLyricRows(overlap, 1_500))
        assertEquals(emptyList<Int>(), activeLyricRows(overlap, 500))
    }

    @Test fun scrollAnchorKeepsFirstForBriefTwoVoiceOverlapAndAdvancesForCounterpoint() {
        val shortDuet = listOf(
            LyricLine(1_000, "lead", sungUntilMs = 3_500),
            LyricLine(1_800, "harmony", sungUntilMs = 4_000),
        )
        assertEquals(0, scrollAnchorRow(activeLyricRows(shortDuet, 2_000), shortDuet, 2_000))

        val longCounterpoint = listOf(
            LyricLine(1_000, "held vocal", sungUntilMs = 10_000),
            LyricLine(3_000, "bring me down", sungUntilMs = 5_000),
            LyricLine(5_500, "so if you care to find me", sungUntilMs = 8_000),
        )
        assertEquals(1, scrollAnchorRow(activeLyricRows(longCounterpoint, 3_200), longCounterpoint, 3_200))
        // After row 1 finishes while row 0 is still held, anchor must NOT bounce back up to row 0.
        assertEquals(1, scrollAnchorRow(activeLyricRows(longCounterpoint, 5_000), longCounterpoint, 5_000))
        // When row 2 starts under the same held vocal, anchor advances smoothly to row 2.
        assertEquals(2, scrollAnchorRow(activeLyricRows(longCounterpoint, 5_600), longCounterpoint, 5_600))

        // Three simultaneous rows advance to newest vocal.
        assertEquals(2, scrollAnchorRow(activeLyricRows(overlap, 3_500), overlap, 3_500))
    }
}
