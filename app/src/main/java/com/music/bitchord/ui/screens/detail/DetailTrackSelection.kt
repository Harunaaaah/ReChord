package com.music.bitchord.ui.screens.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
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
import com.music.bitchord.ui.components.glass.ReChordTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.isNonYouTubeTrack
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.SongPicking
import com.music.bitchord.ui.components.chrome.lightweightLiquidGlass
import com.music.bitchord.ui.components.glass.rechordGlassBanner
import com.music.bitchord.ui.icons.automirrored.rounded.PlaylistAdd
import com.music.bitchord.ui.icons.automirrored.rounded.QueueMusic
import com.music.bitchord.ui.icons.rounded.Download
import com.music.bitchord.ui.theme.isAmoledScheme

/**
 * Bundled selection and callbacks for online track multi-selection so
 * [DetailScreen] avoids growing its parameter list or DEX register budget.
 * Each callback ends the selection of the songs it is given once it is done
 * with them, so a cancelled playlist picker leaves them selected.
 */
@Immutable
data class DetailTrackSelectionHost(
    /** One selection for every page, so songs stay selected from one to the next. */
    val state: DetailTrackSelectionState,
    val onAddToPlaylist: ((List<Song>) -> Unit)?,
    val onAddToQueue: (List<Song>) -> Unit,
    val onDownload: (List<Song>) -> Unit,
    val selectRequested: Boolean = false,
    val onConsumeSelectRequest: () -> Unit = {},
    /** Back ends the selection rather than leaving the page, where there is no page to go back to. */
    val backClears: Boolean = false,
)

/**
 * Songs selected from any online page. Holds the songs and not only their ids,
 * so the ones selected on another page can still be acted on from this one.
 * Tracks are keyed by [Song.videoId] so duplicate entries in a playlist
 * aren't added twice to a destination playlist.
 */
@Stable
class DetailTrackSelectionState : SongPicking {
    override var active by mutableStateOf(false)
        private set

    /** By video id, in the order they were selected. */
    private var selected by mutableStateOf<Map<String, Song>>(emptyMap())

    override val selectedIds: Set<String> get() = selected.keys

    /** Songs already selected, on this page or another, stay selected. */
    fun start(initialSong: Song? = null) {
        active = true
        if (initialSong != null) add(listOf(initialSong))
    }

    override fun toggle(song: Song) {
        active = true
        if (song.videoId in selected) selected = selected - song.videoId else add(listOf(song))
    }

    fun isAllSelected(songs: List<Song>): Boolean =
        songs.isNotEmpty() && songs.all { it.videoId in selected }

    fun toggleSelectAll(songs: List<Song>) {
        active = true
        if (isAllSelected(songs)) {
            selected = selected - songs.mapTo(HashSet()) { it.videoId }
        } else {
            add(songs)
        }
    }

    /**
     * Everything selected: songs from other pages first, in the order they were
     * selected, then the ones in [songs], this page's list, in its own order.
     */
    fun selectedSongs(songs: List<Song>): List<Song> {
        val here = songs.filter { it.videoId in selected }.distinctBy { it.videoId }
        val hereIds = here.mapTo(HashSet()) { it.videoId }
        return selected.values.filter { it.videoId !in hereIds } + here
    }

    /** Unselects [songs] once they have been acted on, ending the selection when none are left. */
    fun finish(songs: List<Song>) {
        selected = selected - songs.mapTo(HashSet()) { it.videoId }
        if (selected.isEmpty()) active = false
    }

    fun clear() {
        active = false
        selected = emptyMap()
    }

    private fun add(songs: List<Song>) {
        selected = selected + songs.filter { it.videoId !in selected }.distinctBy { it.videoId }.associateBy { it.videoId }
    }
}

/**
 * Device songs as [library] knows them. One selected from Speed Dial comes from
 * the listening history, which doesn't keep where its file is, and without that
 * it can't go in a device playlist and looks like something still to download.
 */
internal fun List<Song>.withDeviceFiles(library: List<Song>): List<Song> {
    val missing = filter { it.localUri == null && it.isNonYouTubeTrack() }.mapTo(HashSet()) { it.videoId }
    if (missing.isEmpty()) return this
    val found = library.filter { it.videoId in missing }.associateBy { it.videoId }
    return map { song -> if (song.localUri == null) found[song.videoId] ?: song else song }
}

/** The shared selection on an online page, or null in a device folder, which has its own, or while reordering. */
@Composable
internal fun rememberOnlineTrackSelection(
    folder: com.music.bitchord.ui.screens.local.LocalFolder?,
    reorderActive: Boolean,
    host: DetailTrackSelectionHost?,
): DetailTrackSelectionState? {
    if (folder != null || host == null) return null
    androidx.compose.runtime.LaunchedEffect(host.selectRequested, reorderActive) {
        if (host.selectRequested) {
            host.onConsumeSelectRequest()
            if (!reorderActive) host.state.start()
        }
    }
    return host.state.takeUnless { reorderActive }
}

@Composable
internal fun DetailTrackSelectionBar(
    state: DetailTrackSelectionState,
    host: DetailTrackSelectionHost,
    songs: List<Song>,
    modifier: Modifier = Modifier,
) {
    val count = state.selectedIds.size
    val allSelected = state.isAllSelected(songs)
    // With songs selected, Back goes back a page and keeps them for the next one.
    BackHandler(enabled = host.backClears || count == 0) { state.clear() }

    val shape = RoundedCornerShape(26.dp)
    val scheme = MaterialTheme.colorScheme
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val effectiveWidthDp = maxWidth.value / fontScale.coerceAtLeast(1f)
        val compactBar = effectiveWidthDp < 880f
        val compactCancel = effectiveWidthDp < 400f
        val countOnly = effectiveWidthDp < 340f
        val countLabel = "$count ${stringResource(R.string.selected)}"
        // Rendered inside AppPageHost's layerBackdrop(appBackdrop), so this bar must use
        // lightweightLiquidGlass rather than Modifier.liquidGlass (which samples appBackdrop
        // recursively and crashes GraphicsLayer on Android).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                // A tap between the actions stays here instead of reaching the card behind.
                .pointerInput(Unit) { detectTapGestures { } }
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
            if (songs.isEmpty()) {
                Spacer(Modifier.width(14.dp))
            } else {
                IconButton(onClick = { state.toggleSelectAll(songs) }) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(
                            if (allSelected) R.string.deselect_all else R.string.select_all,
                        ),
                        tint = if (allSelected) scheme.primary else scheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                text = if (countOnly) count.toString() else countLabel,
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { contentDescription = countLabel },
            )
            host.onAddToPlaylist?.let { addPlaylist ->
                DetailSelectionAction(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = stringResource(R.string.add_to_playlist),
                    color = scheme.onSurface,
                    enabled = count > 0,
                    compact = compactBar,
                    onClick = { addPlaylist(state.selectedSongs(songs)) },
                )
            }
            DetailSelectionAction(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = stringResource(R.string.add_to_queue),
                color = scheme.onSurface,
                enabled = count > 0,
                compact = compactBar,
                onClick = { host.onAddToQueue(state.selectedSongs(songs)) },
            )
            DetailSelectionAction(
                icon = Icons.Rounded.Download,
                label = stringResource(R.string.download),
                color = scheme.onSurface,
                enabled = count > 0,
                compact = compactBar,
                onClick = { host.onDownload(state.selectedSongs(songs)) },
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
                ReChordTextButton(
                    text = stringResource(R.string.cancel),
                    onClick = state::clear,
                    contentColor = scheme.onSurfaceVariant,
                )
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
        ReChordTextButton(
            text = label,
            onClick = onClick,
            enabled = enabled,
            contentColor = color,
            leadingIcon = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}
