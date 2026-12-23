package com.music.bitchord.ui.screens.settings

import com.music.bitchord.AppIcon
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.wear.WatchInstaller
import android.content.Context
import androidx.annotation.StringRes
import android.content.Intent
import android.media.AudioFormat
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LightMode
import com.music.bitchord.data.settings.KeepScreenOnMode
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.WebAssetOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.Wifi
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import com.music.bitchord.data.lyrics.translationLanguageName
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.music.bitchord.ui.components.chrome.IosSwitch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.music.bitchord.data.model.HomeSections
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import com.music.bitchord.ui.components.PillSegmentedControl
import com.music.bitchord.ui.components.chrome.isGlassSupported
import com.music.bitchord.ui.components.languageDisplayNameRes
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.SearchField
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.performance.resolvePerformanceRefreshRate
import com.music.bitchord.ui.performance.supportedPerformanceRefreshRates
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.local.LocalMediaRepository
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.OutputPcmMode
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DacMemory
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.R
import com.music.bitchord.data.sources.DeviceCodecs
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.DownloadQuality
import com.music.bitchord.data.settings.ThemeMode
import com.music.bitchord.data.settings.AppFont
import com.music.bitchord.data.settings.LyricsStyle
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.PlayerTheme
import com.music.bitchord.data.stats.Backup
import com.music.bitchord.playback.cache.AudioCache
import com.music.bitchord.ui.player.lyrics.LyricsStyleSample
import com.music.bitchord.ui.player.NowPlayingLayoutPicker
import com.music.bitchord.ui.player.lyricsStyleLabel
import com.music.bitchord.ui.player.nowPlayingLayoutLabel
import com.music.bitchord.ui.player.VinylAppearanceEditor
import com.music.bitchord.ui.player.fullBleedArtworkAvailable
import com.music.bitchord.data.AppDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.util.Locale
import androidx.compose.ui.platform.LocalView
import com.music.bitchord.ui.screens.local.DuplicateDialogSelectionState
import com.music.bitchord.ui.screens.local.LocalMusicDialogRequests
import com.music.bitchord.ui.screens.local.label

private class LocalMusicSectionPrefs(
    val filterNonMusicAudio: Boolean,
    val libraryScrollStyle: com.music.bitchord.data.settings.LibraryScrollStyle,
    val localLegacyScanMode: com.music.bitchord.data.settings.LocalLegacyScanMode,
    val localMusicFolders: List<com.music.bitchord.data.settings.LocalScanFolder>,
    val localMusicLayout: com.music.bitchord.data.settings.LocalMusicLayout,
    val localMusicMinDurationSec: Int,
    val localMusicRespectNomedia: Boolean,
    val localMusicScanMode: com.music.bitchord.data.settings.LocalMusicScanMode,
)

@Composable
private fun rememberLocalMusicSectionPrefs(): LocalMusicSectionPrefs {
    val filterNonMusicAudio by AppSettings.filterNonMusicAudio.collectAsStateWithLifecycle()
    val libraryScrollStyle by AppSettings.libraryScrollStyle.collectAsStateWithLifecycle()
    val localLegacyScanMode by AppSettings.localLegacyScanMode.collectAsStateWithLifecycle()
    val localMusicFolders by AppSettings.localMusicFolders.collectAsStateWithLifecycle()
    val localMusicLayout by AppSettings.localMusicLayout.collectAsStateWithLifecycle()
    val localMusicMinDurationSec by AppSettings.localMusicMinDurationSec.collectAsStateWithLifecycle()
    val localMusicRespectNomedia by AppSettings.localMusicRespectNomedia.collectAsStateWithLifecycle()
    val localMusicScanMode by AppSettings.localMusicScanMode.collectAsStateWithLifecycle()
    return LocalMusicSectionPrefs(
        filterNonMusicAudio = filterNonMusicAudio,
        libraryScrollStyle = libraryScrollStyle,
        localLegacyScanMode = localLegacyScanMode,
        localMusicFolders = localMusicFolders,
        localMusicLayout = localMusicLayout,
        localMusicMinDurationSec = localMusicMinDurationSec,
        localMusicRespectNomedia = localMusicRespectNomedia,
        localMusicScanMode = localMusicScanMode,
    )
}

@Composable
internal fun SettingsPerformanceSection(
    search: SettingsSearch,
    onRequestPerformanceWarning: () -> Unit,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    val highPerformanceMode by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
    val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
    val currentDisplay = LocalView.current.display
    val supportedRefreshRates = remember(currentDisplay) {
        currentDisplay.supportedPerformanceRefreshRates()
    }
    val selectedPerformanceRefreshRate = remember(currentDisplay, performanceRefreshRate) {
        currentDisplay.resolvePerformanceRefreshRate(performanceRefreshRate)
    }
    LaunchedEffect(selectedPerformanceRefreshRate, performanceRefreshRate) {
        if (selectedPerformanceRefreshRate != performanceRefreshRate) {
            AppSettings.setPerformanceRefreshRate(selectedPerformanceRefreshRate)
        }
    }
    run {
        SearchableSettingsGroup(search, header = stringResource(R.string.performance)) {
            BackgroundPlaybackRow()
            row(
                stringResource(R.string.graphics_quality),
                "graphics", "quality", "preset", "effects", "low", "ultra", "fps", "lag", "slow", "smooth",
            ) {
                GraphicsQualityRow(onOpen = { onOpenChoice(SettingsChoiceKind.GRAPHICS_QUALITY) })
            }
            GraphicsSearchRows(onOpenChoice)
            val highPerformanceModeTitle = stringResource(R.string.high_performance_mode)
            row(highPerformanceModeTitle, "frame rate", "refresh rate", "hz", "battery", "smooth") {
                SettingsRow(
                    icon = SfIcons.Performance,
                    title = highPerformanceModeTitle,
                    subtitle = if (highPerformanceMode) {
                        stringResource(R.string.high_performance_active, selectedPerformanceRefreshRate)
                    } else {
                        stringResource(R.string.high_performance_subtitle)
                    },
                    trailing = {
                        IosSwitch(
                            checked = highPerformanceMode,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    onRequestPerformanceWarning()
                                } else {
                                    AppSettings.setHighPerformanceMode(false)
                                }
                            },
                        )
                    },
                    onClick = {
                        if (highPerformanceMode) {
                            AppSettings.setHighPerformanceMode(false)
                        } else {
                            onRequestPerformanceWarning()
                        }
                    },
                )
            }
            if (highPerformanceMode) {
                val refreshRateTitle = stringResource(R.string.refresh_rate)
                row(refreshRateTitle, "hz", "frame rate") {
                    SettingsRow(
                        icon = SfIcons.FrameRate,
                        title = refreshRateTitle,
                    )
                    SegmentedControl(
                        options = supportedRefreshRates.map { "$it Hz" },
                        selectedIndex = supportedRefreshRates.indexOf(selectedPerformanceRefreshRate),
                        onSelect = { index ->
                            AppSettings.setPerformanceRefreshRate(supportedRefreshRates[index])
                        },
                        modifier = Modifier.padding(
                            start = TEXT_INSET,
                            end = ROW_INSET,
                            bottom = 14.dp,
                        ),
                    )
                }
            }
        }

    }
}

@Composable
internal fun SettingsLocalMusicSection(
    search: SettingsSearch,
    onOpenLocalFolderPicker: () -> Unit,
    onRequestClearLocalLibrary: () -> Unit,
) {
    val context = LocalContext.current
    val backupScope = rememberCoroutineScope()
    val prefs = rememberLocalMusicSectionPrefs()
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.local_music)) {
            val localMusicFolderTitle = stringResource(R.string.local_music_folder)
            val folderSummary = when (localMusicScanMode) {
                com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED ->
                    stringResource(R.string.local_not_scanned_yet)
                com.music.bitchord.data.settings.LocalMusicScanMode.ALL_FOLDERS ->
                    stringResource(R.string.all_audio_folders)
                com.music.bitchord.data.settings.LocalMusicScanMode.SPECIFIC_FOLDERS -> when (localMusicFolders.size) {
                    0 -> stringResource(R.string.local_no_folders_selected)
                    1 -> localMusicFolders.first().label
                    else -> stringResource(R.string.local_start_scan_folders, localMusicFolders.size)
                }
            }
            row(localMusicFolderTitle, "folder", "offline", "files", "sd", "usb", "ssd") {
                SettingsRow(
                    icon = SfIcons.Folder,
                    title = localMusicFolderTitle,
                    subtitle = folderSummary,
                    onClick = { onOpenLocalFolderPicker() },
                )
            }
            val legacyScanTitle = stringResource(R.string.local_legacy_scan_title)
            val internalLabel = stringResource(R.string.local_storage_internal)
            val legacyModeLabel = when (localLegacyScanMode) {
                com.music.bitchord.data.settings.LocalLegacyScanMode.AUTO -> stringResource(R.string.local_legacy_scan_auto)
                com.music.bitchord.data.settings.LocalLegacyScanMode.ENABLED -> stringResource(R.string.local_legacy_scan_enabled)
                com.music.bitchord.data.settings.LocalLegacyScanMode.DISABLED -> stringResource(R.string.local_legacy_scan_disabled)
            }
            val detectedSummary = remember(localLegacyScanMode, internalLabel) {
                com.music.bitchord.data.local.LocalStorageVolumes.readableVolumeSummary(context, internalLabel)
            }
            val legacyActive = remember(localLegacyScanMode) {
                com.music.bitchord.data.local.LocalStorageVolumes.shouldUseLegacyScan(context, localLegacyScanMode)
            }
            val legacySubtitle = if (legacyActive && detectedSummary != null) {
                stringResource(R.string.local_legacy_scan_subtitle_detected, legacyModeLabel, detectedSummary)
            } else {
                stringResource(R.string.local_legacy_scan_subtitle_standard, legacyModeLabel)
            }
            row(legacyScanTitle, "legacy", "external", "ssd", "sd", "usb", "car", "storage") {
                SettingsRow(
                    icon = SfIcons.Storage,
                    title = legacyScanTitle,
                    subtitle = legacySubtitle,
                    onClick = {
                        val next = when (localLegacyScanMode) {
                            com.music.bitchord.data.settings.LocalLegacyScanMode.AUTO ->
                                com.music.bitchord.data.settings.LocalLegacyScanMode.ENABLED
                            com.music.bitchord.data.settings.LocalLegacyScanMode.ENABLED ->
                                com.music.bitchord.data.settings.LocalLegacyScanMode.DISABLED
                            com.music.bitchord.data.settings.LocalLegacyScanMode.DISABLED ->
                                com.music.bitchord.data.settings.LocalLegacyScanMode.AUTO
                        }
                        AppSettings.setLocalLegacyScanMode(next)
                    },
                )
            }
            val localLayoutTitle = stringResource(R.string.local_music_layout)
            row(localLayoutTitle, "local", "menu", "tabs", "pills", "hub", "layout") {
                Column {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = localLayoutTitle,
                        subtitle = stringResource(R.string.local_music_layout_subtitle),
                    )
                    val layouts = listOf(
                        com.music.bitchord.data.settings.LocalMusicLayout.HUB,
                        com.music.bitchord.data.settings.LocalMusicLayout.TABS,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.local_music_layout_hub),
                            stringResource(R.string.local_music_layout_tabs),
                        ),
                        selectedIndex = layouts.indexOf(localMusicLayout).coerceAtLeast(0),
                        onSelect = { AppSettings.setLocalMusicLayout(layouts[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            val filterNonMusicAudioTitle = stringResource(R.string.filter_non_music_audio)
            val scrollStyleTitle = stringResource(R.string.library_scroll_style_title)
            row(scrollStyleTitle, "scroll", "bar", "alphabet", "index", "fast", "a-z") {
                Column {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = scrollStyleTitle,
                        subtitle = stringResource(R.string.library_scroll_style_subtitle),
                    )
                    val styles = listOf(
                        com.music.bitchord.data.settings.LibraryScrollStyle.ALPHABET,
                        com.music.bitchord.data.settings.LibraryScrollStyle.SCROLL_BAR,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.library_scroll_style_alphabet),
                            stringResource(R.string.library_scroll_style_bar),
                        ),
                        selectedIndex = styles.indexOf(libraryScrollStyle).coerceAtLeast(0),
                        onSelect = { AppSettings.setLibraryScrollStyle(styles[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            val localIgnoreArticles by AppSettings.localIgnoreArticles.collectAsStateWithLifecycle()
            val ignoreArticlesTitle = stringResource(R.string.local_ignore_articles_title)
            row(ignoreArticlesTitle, "articles", "the", "a", "an", "sort", "alphabet", "local") {
                Column {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = ignoreArticlesTitle,
                        subtitle = stringResource(R.string.local_ignore_articles_subtitle),
                    )
                    val modes = listOf(
                        com.music.bitchord.data.settings.LocalIgnoreArticles.OFF,
                        com.music.bitchord.data.settings.LocalIgnoreArticles.THE,
                        com.music.bitchord.data.settings.LocalIgnoreArticles.THE_A_AN,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.local_ignore_articles_off),
                            stringResource(R.string.local_ignore_articles_the),
                            stringResource(R.string.local_ignore_articles_all),
                        ),
                        selectedIndex = modes.indexOf(localIgnoreArticles).coerceAtLeast(0),
                        onSelect = { AppSettings.setLocalIgnoreArticles(modes[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            row(filterNonMusicAudioTitle, "podcast", "recording", "voice") {
                SettingsRow(
                    icon = SfIcons.FilterAlt,
                    title = filterNonMusicAudioTitle,
                    subtitle = stringResource(R.string.filter_non_music_audio_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = filterNonMusicAudio,
                            onCheckedChange = AppSettings::setFilterNonMusicAudio,
                        )
                    },
                    onClick = { AppSettings.setFilterNonMusicAudio(!filterNonMusicAudio) },
                )
            }
            if (filterNonMusicAudio) {
                val minDurTitle = stringResource(R.string.local_min_duration_title)
                val minDurLabel = if (localMusicMinDurationSec == 0) {
                    stringResource(R.string.local_min_duration_off)
                } else {
                    stringResource(R.string.local_min_duration_seconds, localMusicMinDurationSec)
                }
                row(minDurTitle, "duration", "short", "tolerance", "seconds", "recording") {
                    SliderRow(
                        icon = SfIcons.Clock,
                        title = minDurTitle,
                        subtitle = minDurLabel,
                        value = if (localMusicMinDurationSec == 0) {
                            stringResource(R.string.local_min_duration_off)
                        } else {
                            "${localMusicMinDurationSec}s"
                        },
                        sliderValue = localMusicMinDurationSec.toFloat(),
                        onSliderValue = { AppSettings.setLocalMusicMinDurationSec(it.roundToInt()) },
                        valueRange = 0f..AppSettings.MAX_LOCAL_MIN_DURATION_SEC.toFloat(),
                        steps = (AppSettings.MAX_LOCAL_MIN_DURATION_SEC / AppSettings.LOCAL_MIN_DURATION_STEP_SEC) - 1,
                    )
                }
            }
            val respectNomediaTitle = stringResource(R.string.local_respect_nomedia_title)
            row(respectNomediaTitle, "nomedia", "hidden", "scan", "folder", "skip") {
                SettingsRow(
                    icon = SfIcons.Folder,
                    title = respectNomediaTitle,
                    subtitle = stringResource(R.string.local_respect_nomedia_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = localMusicRespectNomedia,
                            onCheckedChange = AppSettings::setLocalMusicRespectNomedia,
                        )
                    },
                    onClick = { AppSettings.setLocalMusicRespectNomedia(!localMusicRespectNomedia) },
                )
            }
            val checkDuplicatesOnScan by AppSettings.localCheckDuplicatesOnScan.collectAsStateWithLifecycle()
            val checkDuplicatesTitle = stringResource(R.string.local_check_duplicates_title)
            row(checkDuplicatesTitle, "duplicate", "duplicates", "copy", "clean", "storage", "scan") {
                SettingsRow(
                    icon = SfIcons.ContentCopy,
                    title = checkDuplicatesTitle,
                    subtitle = stringResource(R.string.local_check_duplicates_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = checkDuplicatesOnScan,
                            onCheckedChange = AppSettings::setLocalCheckDuplicatesOnScan,
                        )
                    },
                    onClick = { AppSettings.setLocalCheckDuplicatesOnScan(!checkDuplicatesOnScan) },
                )
            }
            if (localMusicScanMode != com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
                val findDuplicatesTitle = stringResource(R.string.local_find_duplicates_now)
                row(findDuplicatesTitle, "duplicate", "duplicates", "find", "clean", "storage") {
                    SettingsRow(
                        icon = SfIcons.ContentCopy,
                        title = findDuplicatesTitle,
                        subtitle = stringResource(R.string.local_find_duplicates_now_subtitle),
                        onClick = {
                            backupScope.launch {
                                val snapshot = com.music.bitchord.data.local.LocalLibraryIndex.get(context)
                                val groups = withContext(Dispatchers.Default) {
                                    com.music.bitchord.data.local.LocalDuplicateDetector.findDuplicates(
                                        songs = snapshot,
                                        dismissedSignatures = emptySet(),
                                    )
                                }
                                if (groups.isEmpty()) {
                                    Toast.makeText(
                                        context,
                                        R.string.local_no_duplicates_found,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    LocalMusicDialogRequests.duplicateSelectionState.value =
                                        DuplicateDialogSelectionState()
                                    LocalMusicDialogRequests.duplicateGroupsTarget.value = groups
                                }
                            }
                        },
                    )
                }
                val fullRescanTitle = stringResource(R.string.local_full_rescan)
                row(fullRescanTitle, "rescan", "refresh", "index", "local") {
                    SettingsRow(
                        icon = SfIcons.Cached,
                        title = fullRescanTitle,
                        subtitle = stringResource(R.string.local_refresh_index),
                        onClick = {
                            com.music.bitchord.data.local.LocalLibraryIndex.startScan(context, forceFull = true)
                        },
                    )
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    val allFilesIntent = remember(context) {
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:${context.packageName}"),
                        )
                    }
                    val canOpenAllFiles = remember(context) {
                        allFilesIntent.resolveActivity(context.packageManager) != null
                    }
                    if (canOpenAllFiles) {
                        val allFilesGranted = android.os.Environment.isExternalStorageManager()
                        val allFilesTitle = stringResource(R.string.local_all_files_access_title)
                        row(allFilesTitle, "all files", "storage", "permission", "tags", "local") {
                            SettingsRow(
                                icon = SfIcons.Folder,
                                title = allFilesTitle,
                                subtitle = stringResource(
                                    if (allFilesGranted) R.string.local_all_files_access_granted
                                    else R.string.local_all_files_access_not_granted,
                                ),
                                onClick = { runCatching { context.startActivity(allFilesIntent) } },
                            )
                        }
                    }
                }
                val ignoredLocalUris by AppSettings.localMusicIgnoredUris.collectAsStateWithLifecycle()
                if (ignoredLocalUris.isNotEmpty()) {
                    val restoreTitle = stringResource(R.string.local_restore_hidden_songs)
                    row(restoreTitle, "hidden", "ignored", "restore", "local") {
                        SettingsRow(
                            icon = SfIcons.Cached,
                            title = restoreTitle,
                            subtitle = stringResource(R.string.local_restore_hidden_subtitle, ignoredLocalUris.size),
                            onClick = {
                                backupScope.launch {
                                    com.music.bitchord.data.local.LocalLibraryIndex.restoreHiddenSongs(context)
                                    android.widget.Toast.makeText(
                                        context,
                                        R.string.local_hidden_songs_restored,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )
                    }
                }
                val clearLocalTitle = stringResource(R.string.local_clear_library)
                val isClearingLocal by com.music.bitchord.data.local.LocalLibraryIndex.clearing.collectAsStateWithLifecycle()
                row(clearLocalTitle, "clear", "reset", "local", "library") {
                    SettingsRow(
                        icon = SfIcons.DeleteSweep,
                        title = if (isClearingLocal) stringResource(R.string.local_clearing_library) else clearLocalTitle,
                        subtitle = stringResource(R.string.local_clear_library_confirm_message),
                        onClick = { if (!isClearingLocal) onRequestClearLocalLibrary() },
                    )
                }
            }
        }

    }
}
