package com.music.bitchord.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.icons.rounded.RadioButtonUnchecked

/** What a song card needs of the selection under way to show its tick and answer a tap. */
@Stable
interface SongPicking {
    val active: Boolean
    val selectedIds: Set<String>
    fun toggle(song: Song)
}

/** The selection the song cards below answer to, or null where cards can't be selected. */
val LocalSongPicking = staticCompositionLocalOf<SongPicking?> { null }

/** How one card stands in the selection under way, and what a tap on it does. */
@Stable
class SongPick internal constructor(val selected: Boolean, val toggle: () -> Unit)

/**
 * [song]'s place in the selection under way, or null when its card should behave
 * as it always does: nothing is being selected, or the card isn't a song.
 */
@Composable
fun songPick(song: Song?): SongPick? {
    val picking = LocalSongPicking.current ?: return null
    if (song == null || !picking.active) return null
    // Derived per card, so a tick redraws the card it is on and not every card.
    val selected by remember(picking, song.videoId) { derivedStateOf { song.videoId in picking.selectedIds } }
    return SongPick(selected) { picking.toggle(song) }
}

/**
 * The tick a card wears while songs are being selected: filled once picked, an
 * empty ring until then. [onArtwork] sets it on a disc, for a card that draws it
 * over a cover. A screen reader reads whether the card is selected from it.
 */
@Composable
fun SelectionTick(
    selected: Boolean,
    modifier: Modifier = Modifier,
    onArtwork: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .size(if (onArtwork) 26.dp else 22.dp)
            .semantics { this.selected = selected }
            .then(
                if (onArtwork) Modifier.clip(CircleShape).background(scheme.surface.copy(alpha = 0.9f)) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(22.dp),
        )
    }
}
