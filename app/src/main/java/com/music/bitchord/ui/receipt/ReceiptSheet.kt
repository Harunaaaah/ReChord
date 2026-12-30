package com.music.bitchord.ui.receipt

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.output.AudioRouting
import com.music.bitchord.ui.icons.rounded.Download
import com.music.bitchord.ui.icons.rounded.IosShare
import com.music.bitchord.ui.replay.cacheForSharing
import com.music.bitchord.ui.replay.saveToGallery
import com.music.bitchord.ui.replay.sendIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1-press-ready Receiptify sheet: renders immediately on open with smart defaults
 * (Classic Thermal, Standalone Receipt, auto-detected current DAC) so Save and Share
 * work on the first tap without any forms.
 */
@Composable
fun ReceiptSheet(
    source: ReceiptSource,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val outputSnapshot by AudioOutputStatus.current.collectAsStateWithLifecycle()

    var connectedOutputs by remember(context) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val initial = if (manager != null) {
            runCatching { AudioRouting.outputs(manager) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        mutableStateOf(initial)
    }

    DisposableEffect(context) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (manager == null) {
            onDispose { }
        } else {
            val refresh = {
                connectedOutputs = runCatching { AudioRouting.outputs(manager) }.getOrDefault(emptyList())
            }
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refresh()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refresh()
            }
            manager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
            onDispose { manager.unregisterAudioDeviceCallback(callback) }
        }
    }

    var theme by remember { mutableStateOf(ReceiptTheme.CLASSIC) }
    var format by remember { mutableStateOf(ReceiptFormat.STANDALONE) }
    var replayKind by remember { mutableStateOf(ReplayReceiptKind.TRACKS) }
    var replayMetric by remember { mutableStateOf(ReplayReceiptMetric.LISTEN_TIME) }
    var showDac by remember { mutableStateOf(true) }
    var customDac by remember { mutableStateOf("") }
    var editingDac by remember { mutableStateOf(false) }

    val resolvedDac = remember(outputSnapshot, connectedOutputs, customDac, showDac) {
        resolveCurrentDacLabel(
            snapshot = outputSnapshot,
            connectedOutputs = connectedOutputs,
            customOverride = customDac.takeIf { it.isNotBlank() },
            showDac = showDac,
        )
    }

    val receiptData = remember(source, format, replayKind, replayMetric, resolvedDac) {
        val replayLimit = if (format == ReceiptFormat.STORY_9_16) {
            PLAYLIST_RECEIPT_LIMIT
        } else {
            REPLAY_RECEIPT_LIMIT
        }
        when (source) {
            is ReceiptSource.Replay -> buildReplayReceipt(
                summary = source.summary,
                holder = source.holder,
                kind = replayKind,
                metric = replayMetric,
                dacLabel = resolvedDac,
                limit = replayLimit,
            )
            is ReceiptSource.Playlist -> buildPlaylistReceipt(
                title = source.title,
                subtitle = source.subtitle,
                songs = source.songs,
                holder = source.holder,
                dacLabel = resolvedDac,
            )
        }
    }

    val renderKey = remember(receiptData, theme, format) { Triple(receiptData, theme, format) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var renderedKey by remember { mutableStateOf<Triple<ReceiptData, ReceiptTheme, ReceiptFormat>?>(null) }
    var savedKey by remember { mutableStateOf<Triple<ReceiptData, ReceiptTheme, ReceiptFormat>?>(null) }
    val saved = savedKey == renderKey
    var sharing by remember { mutableStateOf(false) }

    LaunchedEffect(renderKey) {
        val rendered = withContext(Dispatchers.Default) {
            runCatching { renderReceiptBitmap(context, receiptData, theme, format) }.getOrNull()
        }
        bitmap = rendered
        renderedKey = if (rendered != null) renderKey else null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(
                WindowInsets.navigationBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp),
    ) {
        // Header + tucked-away DAC edit toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.receipt_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.W800,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (resolvedDac != null) {
                    Text(
                        text = stringResource(R.string.receipt_dac_detected, resolvedDac),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = { editingDac = !editingDac },
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (editingDac) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.receipt_edit_dac),
                    tint = if (editingDac) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        AnimatedVisibility(visible = editingDac) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.receipt_show_dac),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.W600,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Switch(checked = showDac, onCheckedChange = { showDac = it })
                }
                if (showDac) {
                    OutlinedTextField(
                        value = customDac,
                        onValueChange = { customDac = it.take(48) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = resolvedDac ?: stringResource(R.string.receipt_dac_placeholder),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        label = { Text(stringResource(R.string.receipt_dac_label)) },
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Live preview
        val currentBitmap = bitmap
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp, max = 380.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (currentBitmap == null) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                )
            } else {
                val aspect = currentBitmap.width.toFloat() / currentBitmap.height.toFloat().coerceAtLeast(1f)
                Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.receipt_title),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .heightIn(max = 356.dp)
                        .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Row 1: Theme + Format chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReceiptChip(
                label = stringResource(R.string.receipt_theme_classic),
                selected = theme == ReceiptTheme.CLASSIC,
                onClick = { theme = ReceiptTheme.CLASSIC },
            )
            ReceiptChip(
                label = stringResource(R.string.receipt_theme_vintage),
                selected = theme == ReceiptTheme.VINTAGE,
                onClick = { theme = ReceiptTheme.VINTAGE },
            )
            Spacer(Modifier.width(4.dp))
            ReceiptChip(
                label = stringResource(R.string.receipt_format_receipt),
                selected = format == ReceiptFormat.STANDALONE,
                onClick = { format = ReceiptFormat.STANDALONE },
            )
            ReceiptChip(
                label = stringResource(R.string.receipt_format_story),
                selected = format == ReceiptFormat.STORY_9_16,
                onClick = { format = ReceiptFormat.STORY_9_16 },
            )
        }

        // Row 2 (Replay only): Kind + Metric chips
        if (source is ReceiptSource.Replay) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReceiptChip(
                    label = stringResource(R.string.top_songs),
                    selected = replayKind == ReplayReceiptKind.TRACKS,
                    onClick = { replayKind = ReplayReceiptKind.TRACKS },
                )
                ReceiptChip(
                    label = stringResource(R.string.top_artists),
                    selected = replayKind == ReplayReceiptKind.ARTISTS,
                    onClick = { replayKind = ReplayReceiptKind.ARTISTS },
                )
                ReceiptChip(
                    label = stringResource(R.string.top_albums),
                    selected = replayKind == ReplayReceiptKind.ALBUMS,
                    onClick = { replayKind = ReplayReceiptKind.ALBUMS },
                )
                Spacer(Modifier.width(4.dp))
                ReceiptChip(
                    label = stringResource(R.string.receipt_metric_time),
                    selected = replayMetric == ReplayReceiptMetric.LISTEN_TIME,
                    onClick = { replayMetric = ReplayReceiptMetric.LISTEN_TIME },
                )
                ReceiptChip(
                    label = stringResource(R.string.receipt_metric_plays),
                    selected = replayMetric == ReplayReceiptMetric.PLAYS,
                    onClick = { replayMetric = ReplayReceiptMetric.PLAYS },
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Primary 1-press Save & Share bar
        val canExport = currentBitmap != null && renderedKey == renderKey && receiptData.rows.isNotEmpty()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReceiptActionButton(
                icon = Icons.Rounded.Download,
                label = stringResource(R.string.receipt_save),
                savedLabel = stringResource(R.string.saved),
                saved = saved,
                enabled = canExport,
                accent = false,
                modifier = Modifier.weight(1f),
                onClick = {
                    val bmp = bitmap ?: return@ReceiptActionButton
                    val key = renderKey
                    scope.launch {
                        val ok = saveToGallery(
                            context = context,
                            bitmap = bmp,
                            label = receiptData.fileSlug,
                            prefix = "rechord-receipt",
                        )
                        if (ok) savedKey = key
                    }
                },
            )
            ReceiptActionButton(
                icon = Icons.Rounded.IosShare,
                label = stringResource(R.string.share),
                savedLabel = null,
                saved = false,
                busy = sharing,
                enabled = canExport && !sharing,
                accent = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    val bmp = bitmap ?: return@ReceiptActionButton
                    sharing = true
                    scope.launch {
                        val uri = cacheForSharing(context, bmp, fileName = "receipt.png")
                        sharing = false
                        if (uri != null) {
                            context.startActivity(
                                Intent.createChooser(sendIntent(uri), context.getString(R.string.receipt_title)),
                            )
                            onDismiss()
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun ReceiptChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(100.dp))
            .background(bg)
            .then(
                if (!selected) {
                    Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(100.dp),
                    )
                } else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.W700 else FontWeight.W500,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun ReceiptActionButton(
    icon: ImageVector,
    label: String,
    savedLabel: String?,
    saved: Boolean,
    busy: Boolean = false,
    enabled: Boolean,
    accent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg.copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crossfade(targetState = Triple(busy, saved, icon), label = "receiptAction") { (isBusy, isSaved, ic) ->
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        strokeWidth = 2.dp,
                        color = fg,
                    )
                } else {
                    Icon(
                        imageVector = if (isSaved) Icons.Rounded.Check else ic,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isSaved && savedLabel != null) savedLabel else label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.W700,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
