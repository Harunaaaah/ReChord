package com.music.bitchord.ui.screens.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.chrome.lightweightLiquidGlass
import com.music.bitchord.ui.components.glass.rechordGlassBanner
import com.music.bitchord.ui.effects.effectShadow
import com.music.bitchord.ui.icons.automirrored.rounded.PlaylistAdd
import com.music.bitchord.ui.icons.automirrored.rounded.QueueMusic
import com.music.bitchord.ui.theme.isAmoledScheme

/**
 * Bundled callbacks for online playlist/album track multi-selection so
 * [DetailScreen] avoids growing its parameter list or DEX register budget.
 */
@Immutable
data class DetailTrackSelectionHost(
    val onAddToPlaylist: ((List<Song>) -> Unit)?,
    val onAddToQueue: (List<Song>) -> Unit,
    val selectRequested: Boolean = false,
    val onConsumeSelectRequest: () -> Unit = {},
)

/**
 * Selection state for online playlists and albums in [DetailScreen].
 * Tracks are keyed by [Song.videoId] so duplicate entries in a playlist
 * aren't added twice to a destination playlist.
 */
@Stable
internal class DetailTrackSelectionState {
    var active by mutableStateOf(false)
        private set

    var selectedIds by mutableStateOf<Set<String>>(emptySet())
        private set

    fun start(initialSong: Song? = null) {
        active = true
        if (initialSong != null) {
            selectedIds = selectedIds + initialSong.videoId
        }
    }

    fun toggle(song: Song) {
        if (!active) active = true
        selectedIds = if (song.videoId in selectedIds) {
            selectedIds - song.videoId
        } else {
            selectedIds + song.videoId
        }
    }

    fun isAllSelected(songs: List<Song>): Boolean =
        songs.isNotEmpty() && songs.all { it.videoId in selectedIds }

    fun toggleSelectAll(songs: List<Song>) {
        if (!active) active = true
        if (songs.isEmpty()) return
        selectedIds = if (isAllSelected(songs)) {
            selectedIds - songs.mapTo(HashSet()) { it.videoId }
        } else {
            selectedIds + songs.mapTo(linkedSetOf()) { it.videoId }
        }
    }

    fun selectedSongs(songs: List<Song>): List<Song> {
        if (selectedIds.isEmpty()) return emptyList()
        val seen = HashSet<String>(selectedIds.size)
        return songs.filter { it.videoId in selectedIds && seen.add(it.videoId) }
    }

    fun clear() {
        active = false
        selectedIds = emptySet()
    }
}

@Composable
internal fun rememberOnlineTrackSelection(
    page: com.music.bitchord.data.model.DetailPage,
    folder: com.music.bitchord.ui.screens.local.LocalFolder?,
    reorderActive: Boolean,
    host: DetailTrackSelectionHost?,
): DetailTrackSelectionState? {
    val enabled = folder == null && !page.browseId.startsWith("local:") &&
        (page.type == com.music.bitchord.data.model.BrowseType.PLAYLIST ||
            page.type == com.music.bitchord.data.model.BrowseType.ALBUM)
    if (!enabled || host == null) return null
    val state = androidx.compose.runtime.remember(page.browseId) { DetailTrackSelectionState() }
    androidx.compose.runtime.LaunchedEffect(reorderActive) {
        if (reorderActive && state.active) state.clear()
    }
    androidx.compose.runtime.LaunchedEffect(host.selectRequested, reorderActive) {
        if (host.selectRequested) {
            host.onConsumeSelectRequest()
            if (!reorderActive) state.start()
        }
    }
    androidx.activity.compose.BackHandler(enabled = state.active) { state.clear() }
    return state
}

@Composable
internal fun DetailTrackSelectionBar(
    state: DetailTrackSelectionState,
    host: DetailTrackSelectionHost,
    songs: List<Song>,
    modifier: Modifier = Modifier,
) {
    val selectedSongs = state.selectedSongs(songs)
    val count = selectedSongs.size
    val allSelected = state.isAllSelected(songs)
    fun consumeSelected(): List<Song> = selectedSongs.also { state.clear() }

    val shape = RoundedCornerShape(14.dp)
    val scheme = MaterialTheme.colorScheme
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val effectiveWidthDp = maxWidth.value / fontScale.coerceAtLeast(1f)
        val compactBar = effectiveWidthDp < 640f
        val compactCancel = effectiveWidthDp < 360f
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .effectShadow(10.dp, shape)
                .then(
                    if (reduceDynamicBlur || scheme.isAmoledScheme()) {
                        Modifier.rechordGlassBanner(shape)
                    } else {
                        Modifier.lightweightLiquidGlass(shape, fallbackColor = scheme.surface)
                    },
                )
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { state.toggleSelectAll(songs) },
                enabled = songs.isNotEmpty(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(
                        if (allSelected) R.string.deselect_all else R.string.select_all,
                    ),
                    tint = if (allSelected) scheme.primary else scheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = "$count ${stringResource(R.string.selected)}",
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            host.onAddToPlaylist?.let { addPlaylist ->
                DetailSelectionAction(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = stringResource(R.string.add_to_playlist),
                    color = scheme.onSurface,
                    enabled = count > 0,
                    compact = compactBar,
                    onClick = {
                        val chosen = consumeSelected()
                        if (chosen.isNotEmpty()) addPlaylist(chosen)
                    },
                )
            }
            DetailSelectionAction(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = stringResource(R.string.add_to_queue),
                color = scheme.onSurface,
                enabled = count > 0,
                compact = compactBar,
                onClick = {
                    val chosen = consumeSelected()
                    if (chosen.isNotEmpty()) host.onAddToQueue(chosen)
                },
            )
            if (compactCancel) {
                IconButton(onClick = { state.clear() }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cancel),
                        tint = scheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                TextButton(onClick = { state.clear() }) {
                    Text(
                        text = stringResource(R.string.cancel),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailSelectionAction(
    icon: ImageVector,
    label: String,
    color: Color,
    enabled: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (enabled) color else color.copy(alpha = 0.35f)
    if (compact) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
    } else {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
