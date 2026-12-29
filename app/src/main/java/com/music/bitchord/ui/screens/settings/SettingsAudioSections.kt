package com.music.bitchord.ui.screens.settings

import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.wear.WatchInstaller
import android.content.Context
import androidx.annotation.StringRes
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.rounded.Speed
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.data.settings.UsbBufferProfile
import com.music.bitchord.data.settings.UsbCompatibilityMode
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.data.settings.WiredHiResDriver
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.output.AudioRouting
import com.music.bitchord.playback.audio.AudioFidelity
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DacMemory
import com.music.bitchord.playback.audio.bitperfect.DirectUsbBlockReason
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacDirectTransport
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import com.music.bitchord.ui.components.dialogs.BLUE_PATH_LABELS
import com.music.bitchord.ui.components.dialogs.directUsbBlockReasonText
import com.music.bitchord.ui.components.dialogs.rememberLiveAudioFidelity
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
import com.music.bitchord.ui.screens.integrations.BlockedArtistsDialog
import com.music.bitchord.ui.screens.local.localizedLabel
import com.music.bitchord.ui.screens.localizedLabel

@Composable
internal fun SettingsContentPreferencesSection(
    search: SettingsSearch,
) {
    val preferMusicOnly by AppSettings.preferMusicOnly.collectAsStateWithLifecycle()
    val squareVideoThumbnails by AppSettings.squareVideoThumbnails.collectAsStateWithLifecycle()
    val hideHomeVideos by AppSettings.hideHomeVideos.collectAsStateWithLifecycle()
    run {
        SearchableSettingsGroup(search, header = stringResource(R.string.content_preferences)) {
            val preferMusicOnlyTitle = stringResource(R.string.prefer_music_only)
            row(preferMusicOnlyTitle, "video", "audio", "music video", "convert", "song") {
                SettingsRow(
                    icon = SfIcons.Video,
                    title = preferMusicOnlyTitle,
                    subtitle = stringResource(R.string.prefer_music_only_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = preferMusicOnly,
                            onCheckedChange = AppSettings::setPreferMusicOnly,
                        )
                    },
                    onClick = { AppSettings.setPreferMusicOnly(!preferMusicOnly) },
                )
            }
            val hideHomeVideosTitle = stringResource(R.string.hide_home_videos)
            row(hideHomeVideosTitle, "video", "music video", "feed", "home") {
                SettingsRow(
                    icon = SfIcons.VisibilityOff,
                    title = hideHomeVideosTitle,
                    subtitle = stringResource(R.string.hide_home_videos_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = hideHomeVideos,
                            onCheckedChange = AppSettings::setHideHomeVideos,
                        )
                    },
                    onClick = { AppSettings.setHideHomeVideos(!hideHomeVideos) },
                )
            }
            val squareVideoThumbnailsTitle = stringResource(R.string.square_video_thumbnails)
            row(squareVideoThumbnailsTitle, "video", "thumbnail", "cover", "artwork", "player") {
                SettingsRow(
                    icon = SfIcons.Apps,
                    title = squareVideoThumbnailsTitle,
                    subtitle = stringResource(R.string.square_video_thumbnails_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = squareVideoThumbnails,
                            onCheckedChange = AppSettings::setSquareVideoThumbnails,
                        )
                    },
                    onClick = { AppSettings.setSquareVideoThumbnails(!squareVideoThumbnails) },
                )
            }
            var showBlockedArtists by remember { mutableStateOf(false) }
            val blockedArtists by com.music.bitchord.playback.SessionTasteFeedback.blockedArtistsFlow.collectAsStateWithLifecycle()
            val blockedArtistsTitle = stringResource(R.string.blocked_artists)
            row(blockedArtistsTitle, "artist", "block", "hide", "recommend", "mute", "autoplay") {
                SettingsRow(
                    icon = SfIcons.VisibilityOff,
                    title = blockedArtistsTitle,
                    subtitle = stringResource(R.string.blocked_artists_subtitle),
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (blockedArtists.isNotEmpty()) {
                                Text(
                                    text = blockedArtists.size.toString(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                SfIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    onClick = { showBlockedArtists = true },
                )
            }
            if (showBlockedArtists) {
                BlockedArtistsDialog(onDismiss = { showBlockedArtists = false })
            }
            val filterAiMusic by AppSettings.filterAiMusic.collectAsStateWithLifecycle()
            val aiAllowlist by AppSettings.aiFilterAllowlist.collectAsStateWithLifecycle()
            val filterAiTitle = stringResource(R.string.filter_ai_music)
            row(filterAiTitle, "ai", "filter", "slop", "hide", "generated", "music", "block") {
                SettingsRow(
                    icon = SfIcons.VisibilityOff,
                    title = filterAiTitle,
                    subtitle = stringResource(R.string.filter_ai_music_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = filterAiMusic,
                            onCheckedChange = AppSettings::setFilterAiMusic,
                        )
                    },
                    onClick = { AppSettings.setFilterAiMusic(!filterAiMusic) },
                )
            }
            if (aiAllowlist.isNotEmpty()) {
                val resetAllowlistTitle = stringResource(R.string.ai_filter_clear_allowlist)
                row(resetAllowlistTitle, "ai", "allowlist", "reset", "not ai") {
                    SettingsRow(
                        icon = SfIcons.VisibilityOff,
                        title = resetAllowlistTitle,
                        subtitle = stringResource(R.string.ai_filter_allowlist_count, aiAllowlist.size),
                        onClick = AppSettings::clearAiAllowlist,
                    )
                }
            }
        }

    }
}

@Composable

internal fun AutomixSettingsPage(
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    val smartFade by AppSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val bitPerfectReady by BitPerfectOutput.ready.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val automixStyle by AppSettings.automixStylePreset.collectAsStateWithLifecycle()
    val automixPerformance by AppSettings.automixPerformanceMode.collectAsStateWithLifecycle()
    val automixPreviewPhase = rememberAutomixPreviewPhase(
        active = smartFade && !bitPerfectReady && !reduceAnimation,
    )

    BypassedByBitPerfect(bitPerfectReady) {
        SettingsGroup(topSpacing = 12.dp) {
            SettingsRow(
                icon = SfIcons.AutoAwesome,
                title = stringResource(R.string.automix),
                subtitle = stringResource(
                    if (smartFade) R.string.automix_enabled_subtitle else R.string.automix_disabled_subtitle,
                ),
                trailing = {
                    IosSwitch(
                        checked = smartFade,
                        onCheckedChange = AppSettings::setSmartFadeEnabled,
                    )
                },
                onClick = { AppSettings.setSmartFadeEnabled(!smartFade) },
            )
        }

        if (smartFade) {
            val artwork by AppSettings.autoMixArtwork.collectAsStateWithLifecycle()
            val loudnessMatch by AppSettings.automixLoudnessMatch.collectAsStateWithLifecycle()
            val harmonicAware by AppSettings.automixHarmonicAware.collectAsStateWithLifecycle()
            val liveBadge by AppSettings.automixLiveBadge.collectAsStateWithLifecycle()
            val smartQueueOrder by AppSettings.automixSmartQueueOrder.collectAsStateWithLifecycle()

            SettingsGroup(topSpacing = 16.dp) {
                SettingsRow(
                    icon = SfIcons.AutoAwesome,
                    title = stringResource(R.string.automix_style),
                    subtitle = stringResource(R.string.automix_style_subtitle),
                    value = automixStyle.localizedLabel(),
                    onClick = { onOpenChoice(SettingsChoiceKind.AUTOMIX_STYLE) },
                )
                AutomixStylePreview(preset = automixStyle, phase = automixPreviewPhase)
                SettingsRow(
                    icon = SfIcons.Tune,
                    title = stringResource(R.string.automix_performance),
                    subtitle = stringResource(R.string.automix_performance_subtitle),
                    value = automixPerformance.localizedLabel(),
                    onClick = { onOpenChoice(SettingsChoiceKind.AUTOMIX_PERFORMANCE) },
                )
                AutomixPerformancePreview(mode = automixPerformance)
            }

            SettingsGroup(topSpacing = 16.dp) {
                SettingsSubRow(
                    icon = SfIcons.GraphicEq,
                    title = stringResource(R.string.automix_loudness_match),
                    subtitle = stringResource(R.string.automix_loudness_match_subtitle),
                    checked = loudnessMatch,
                    onCheckedChange = AppSettings::setAutomixLoudnessMatch,
                    enabled = !bitPerfectReady,
                    subtitleEndPadding = 12.dp,
                )
                AutomixLoudnessMatchPreview(enabled = loudnessMatch)
                SettingsSubRow(
                    icon = SfIcons.MusicNote,
                    title = stringResource(R.string.automix_harmonic_aware),
                    subtitle = stringResource(R.string.automix_harmonic_aware_subtitle),
                    checked = harmonicAware,
                    onCheckedChange = AppSettings::setAutomixHarmonicAware,
                    enabled = !bitPerfectReady,
                    subtitleEndPadding = 12.dp,
                )
                AutomixHarmonicKeyPreview(enabled = harmonicAware)
                SettingsSubRow(
                    icon = SfIcons.AutoAwesome,
                    title = stringResource(R.string.automix_live_badge),
                    subtitle = stringResource(R.string.automix_live_badge_subtitle),
                    checked = liveBadge,
                    onCheckedChange = AppSettings::setAutomixLiveBadge,
                    enabled = !bitPerfectReady,
                    subtitleEndPadding = 12.dp,
                )
                AutomixLiveBadgePreview(enabled = liveBadge, phase = automixPreviewPhase)
                SettingsSubRow(
                    icon = SfIcons.Waves,
                    title = stringResource(R.string.automix_smart_queue_order),
                    subtitle = stringResource(R.string.automix_smart_queue_order_subtitle),
                    checked = smartQueueOrder,
                    onCheckedChange = AppSettings::setAutomixSmartQueueOrder,
                    enabled = !bitPerfectReady,
                    subtitleEndPadding = 12.dp,
                )
                AutomixSmartQueuePreview(enabled = smartQueueOrder)
                SettingsSubRow(
                    icon = SfIcons.Animation,
                    title = stringResource(R.string.automix_art_transition),
                    subtitle = stringResource(R.string.automix_art_transition_subtitle),
                    checked = artwork.artTransition,
                    onCheckedChange = AppSettings::setAutoMixArtTransition,
                    enabled = !bitPerfectReady,
                    subtitleEndPadding = 12.dp,
                )
                AutomixArtTransitionPreview(enabled = artwork.artTransition, phase = automixPreviewPhase)
                SettingsSubRow(
                    icon = SfIcons.Animation,
                    title = stringResource(R.string.automix_mini_art_transition),
                    subtitle = stringResource(R.string.automix_mini_art_transition_subtitle),
                    checked = artwork.miniPlayerTransition,
                    onCheckedChange = AppSettings::setAutoMixMiniPlayerTransition,
                    enabled = !bitPerfectReady,
                    titleMaxLines = 2,
                    subtitleEndPadding = 12.dp,
                )
                AutomixMiniArtTransitionPreview(enabled = artwork.miniPlayerTransition, phase = automixPreviewPhase)
            }
        }
    }
}

