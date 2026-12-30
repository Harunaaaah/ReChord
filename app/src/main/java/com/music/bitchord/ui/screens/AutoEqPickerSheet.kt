package com.music.bitchord.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.R
import com.music.bitchord.data.audio.AutoEqCatalog
import com.music.bitchord.data.audio.AutoEqCategory
import com.music.bitchord.data.audio.AutoEqEntry
import com.music.bitchord.data.audio.AutoEqSyncResult
import com.music.bitchord.data.settings.AudioDeviceIdentity
import com.music.bitchord.data.settings.DeviceEqBinding
import com.music.bitchord.playback.PeqProfile
import com.music.bitchord.playback.output.AudioRouting
import com.music.bitchord.ui.components.chrome.IosSwitch
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.SfIcons
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun deviceDisplayLabel(device: AudioDeviceIdentity): String {
    if (device.displayName.isNotBlank()) return device.displayName
    return when (device.routeKind) {
        AudioRouting.Kind.PHONE -> stringResource(R.string.equalizer_device_phone_speaker)
        AudioRouting.Kind.WIRED -> stringResource(R.string.equalizer_device_wired_headphones)
        AudioRouting.Kind.USB -> stringResource(R.string.equalizer_device_usb_dac)
        AudioRouting.Kind.BLUETOOTH -> stringResource(R.string.equalizer_device_bluetooth)
        AudioRouting.Kind.HDMI -> stringResource(R.string.equalizer_device_hdmi)
        AudioRouting.Kind.OTHER -> stringResource(R.string.equalizer_device_default)
    }
}

@Composable
internal fun bindingDisplayLabel(binding: DeviceEqBinding): String {
    if (binding.deviceName.isNotBlank()) return binding.deviceName
    val kind = runCatching { AudioRouting.Kind.valueOf(binding.routeKind) }.getOrDefault(AudioRouting.Kind.OTHER)
    return when (kind) {
        AudioRouting.Kind.PHONE -> stringResource(R.string.equalizer_device_phone_speaker)
        AudioRouting.Kind.WIRED -> stringResource(R.string.equalizer_device_wired_headphones)
        AudioRouting.Kind.USB -> stringResource(R.string.equalizer_device_usb_dac)
        AudioRouting.Kind.BLUETOOTH -> stringResource(R.string.equalizer_device_bluetooth)
        AudioRouting.Kind.HDMI -> stringResource(R.string.equalizer_device_hdmi)
        AudioRouting.Kind.OTHER -> stringResource(R.string.equalizer_device_default)
    }
}

internal fun deviceRouteIcon(kind: AudioRouting.Kind): ImageVector = when (kind) {
    // SfIcons.Bluetooth renders SFHeadphones, suitable for both Bluetooth and wired headphones.
    AudioRouting.Kind.BLUETOOTH,
    AudioRouting.Kind.WIRED,
    -> SfIcons.Bluetooth
    AudioRouting.Kind.USB -> SfIcons.Usb
    AudioRouting.Kind.PHONE -> SfIcons.Phone
    AudioRouting.Kind.HDMI,
    AudioRouting.Kind.OTHER,
    -> SfIcons.VolumeUp
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutoEqPickerSheet(
    activeDevice: AudioDeviceIdentity?,
    onDismiss: () -> Unit,
    onSelectProfile: (profile: PeqProfile, bindToDevice: AudioDeviceIdentity?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var entries by remember { mutableStateOf<List<AutoEqEntry>>(emptyList()) }
    var loadingCatalog by remember { mutableStateOf(true) }
    var syncing by remember { mutableStateOf(false) }
    var resolvingEntryId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(AutoEqCategory.ALL) }
    // Auto-assign by default when an external headphone/BT/USB device is connected; keep off on phone speaker.
    var assignToActiveDevice by remember(activeDevice?.key) {
        mutableStateOf(activeDevice != null && activeDevice.routeKind != AudioRouting.Kind.PHONE)
    }

    LaunchedEffect(Unit) {
        loadingCatalog = true
        entries = AutoEqCatalog.load(context)
        loadingCatalog = false
    }

    val filtered = remember(entries, query, selectedCategory) {
        AutoEqCatalog.filterCatalog(entries, query, selectedCategory)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets.navigationBars.union(WindowInsets.displayCutout) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.autoeq_catalog_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (loadingCatalog) {
                            stringResource(R.string.autoeq_catalog_loading)
                        } else {
                            stringResource(R.string.autoeq_catalog_count, entries.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        if (syncing) return@IconButton
                        haptics.play(Haptic.Select)
                        syncing = true
                        scope.launch {
                            when (val res = AutoEqCatalog.syncLatestIndex(context)) {
                                is AutoEqSyncResult.Success -> {
                                    entries = AutoEqCatalog.load(context)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.autoeq_sync_success, res.totalEntries),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                is AutoEqSyncResult.Failure -> {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.autoeq_sync_offline_fallback),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                            syncing = false
                        }
                    },
                    enabled = !syncing,
                    modifier = Modifier.size(48.dp),
                ) {
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = SfIcons.Cached,
                            contentDescription = stringResource(R.string.autoeq_sync_latest),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.autoeq_search_placeholder),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                imageVector = SfIcons.Close,
                                contentDescription = stringResource(R.string.clear),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AutoEqCategory.entries.forEach { category ->
                    val selected = category == selectedCategory
                    val label = when (category) {
                        AutoEqCategory.ALL -> stringResource(R.string.autoeq_category_all)
                        AutoEqCategory.OVER_EAR -> stringResource(R.string.autoeq_category_over_ear)
                        AutoEqCategory.IN_EAR -> stringResource(R.string.autoeq_category_in_ear)
                        AutoEqCategory.EARBUD -> stringResource(R.string.autoeq_category_earbud)
                    }
                    val containerColor = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    }
                    val contentColor = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(containerColor)
                            .border(
                                width = 1.dp,
                                color = if (selected) containerColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(999.dp),
                            )
                            .clickable(role = Role.RadioButton) {
                                haptics.play(Haptic.Select)
                                selectedCategory = category
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = contentColor,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (activeDevice != null) {
                val deviceLabel = deviceDisplayLabel(activeDevice)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f))
                        .clickable {
                            haptics.play(if (!assignToActiveDevice) Haptic.ToggleOn else Haptic.ToggleOff)
                            assignToActiveDevice = !assignToActiveDevice
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = deviceRouteIcon(activeDevice.routeKind),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.autoeq_assign_to_device, deviceLabel),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    IosSwitch(
                        checked = assignToActiveDevice,
                        onCheckedChange = {
                            haptics.play(if (it) Haptic.ToggleOn else Haptic.ToggleOff)
                            assignToActiveDevice = it
                        },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            when {
                loadingCatalog -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                filtered.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.autoeq_no_matches_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.autoeq_no_matches_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            val isResolving = resolvingEntryId == entry.id
                            AutoEqEntryRow(
                                entry = entry,
                                resolving = isResolving,
                                enabled = resolvingEntryId == null,
                                onClick = {
                                    haptics.play(Haptic.Select)
                                    val targetDevice = if (assignToActiveDevice) activeDevice else null
                                    if (entry.isBundledOffline) {
                                        onSelectProfile(entry.toPeqProfile(), targetDevice)
                                    } else {
                                        resolvingEntryId = entry.id
                                        scope.launch {
                                            val result = AutoEqCatalog.resolveProfile(entry)
                                            resolvingEntryId = null
                                            result.onSuccess { profile ->
                                                onSelectProfile(profile, targetDevice)
                                            }.onFailure {
                                                Toast.makeText(
                                                    context,
                                                    context.getString(R.string.autoeq_fetch_profile_failed),
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                    }
                                },
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoEqEntryRow(
    entry: AutoEqEntry,
    resolving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val categoryLabel = when (entry.category) {
        AutoEqCategory.ALL -> ""
        AutoEqCategory.OVER_EAR -> stringResource(R.string.autoeq_category_over_ear)
        AutoEqCategory.IN_EAR -> stringResource(R.string.autoeq_category_in_ear)
        AutoEqCategory.EARBUD -> stringResource(R.string.autoeq_category_earbud)
    }
    val meta = if (entry.isBundledOffline) {
        val preampStr = String.format(Locale.US, "%+.1f dB", entry.preampDb)
        stringResource(
            R.string.autoeq_entry_meta_offline,
            entry.source,
            categoryLabel,
            entry.bands.size,
            preampStr,
        )
    } else {
        stringResource(R.string.autoeq_entry_meta_online, entry.source, categoryLabel)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when {
            resolving -> CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
            !entry.isBundledOffline -> Icon(
                imageVector = SfIcons.Cloud,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            else -> Icon(
                imageVector = SfIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
