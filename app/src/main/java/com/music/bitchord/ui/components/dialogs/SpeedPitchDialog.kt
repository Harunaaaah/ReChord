package com.music.bitchord.ui.components.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.music.bitchord.ui.components.glass.ReChordGlassSlider
import com.music.bitchord.ui.components.glass.ReChordTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.ConcertTuning
import com.music.bitchord.playback.PlaybackTuning
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.ui.components.glass.ReChordGlassAlertDialog
import com.music.bitchord.ui.components.glass.ReChordGlassChip
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Monochrome dialog for independent playback speed (tempo), pitch shift (semitones),
 * and concert-pitch A=432 Hz tuning. Automatically bypassed in Direct USB Bit-Perfect mode.
 */
@Composable
fun SpeedPitchDialog(
    onDismiss: () -> Unit,
) {
    val speed by AppSettings.playbackSpeed.collectAsStateWithLifecycle()
    val pitchSemitones by AppSettings.playbackPitchSemitones.collectAsStateWithLifecycle()
    val concertTuning by AppSettings.concertTuning.collectAsStateWithLifecycle()
    val bitPerfect by BitPerfectOutput.status.collectAsStateWithLifecycle()
    var draftSpeed by remember(speed) { mutableFloatStateOf(speed) }
    var draftPitch by remember(pitchSemitones) { mutableFloatStateOf(pitchSemitones) }
    val isDefault = PlaybackTuning.isDefault(draftSpeed, draftPitch, concertTuning)

    ReChordGlassAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.speed_pitch_title),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (bitPerfect.active) {
                    Text(
                        text = stringResource(R.string.speed_pitch_bit_perfect_bypassed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Speed (Tempo)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.playback_speed),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = PlaybackTuning.formatSpeed(draftSpeed),
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    ReChordGlassSlider(
                        value = draftSpeed.coerceIn(PlaybackTuning.SPEED_MIN, PlaybackTuning.SPEED_MAX),
                        onValueChange = { raw ->
                            draftSpeed = (raw * 20f).roundToInt() / 20f
                        },
                        onValueChangeFinished = {
                            AppSettings.setPlaybackSpeed(draftSpeed)
                        },
                        valueRange = PlaybackTuning.SPEED_MIN..PlaybackTuning.SPEED_MAX,
                        steps = 29,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlaybackTuning.SPEED_PRESETS.forEach { preset ->
                            val selected = abs(draftSpeed - preset) < 0.01f
                            ReChordGlassChip(
                                label = PlaybackTuning.formatSpeed(preset),
                                selected = selected,
                                onClick = {
                                    draftSpeed = preset
                                    AppSettings.setPlaybackSpeed(preset)
                                },
                                modifier = Modifier.weight(1f),
                                minHeight = 36.dp,
                                horizontalPadding = 4.dp,
                                verticalPadding = 6.dp,
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // Pitch (Semitones)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.playback_pitch),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = PlaybackTuning.formatSemitones(draftPitch),
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    ReChordGlassSlider(
                        value = draftPitch.coerceIn(
                            PlaybackTuning.PITCH_SEMITONES_MIN,
                            PlaybackTuning.PITCH_SEMITONES_MAX,
                        ),
                        onValueChange = { raw ->
                            draftPitch = (raw * 2f).roundToInt() / 2f
                        },
                        onValueChangeFinished = {
                            AppSettings.setPlaybackPitchSemitones(draftPitch)
                        },
                        valueRange = PlaybackTuning.PITCH_SEMITONES_MIN..PlaybackTuning.PITCH_SEMITONES_MAX,
                        steps = 47,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // Concert pitch tuning selector (mutually exclusive: 440 Hz / A4 432 Hz / C5 528 Hz)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.concert_tuning_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options = listOf(
                            ConcertTuning.STANDARD_440 to stringResource(R.string.concert_tuning_440),
                            ConcertTuning.A4_432 to stringResource(R.string.concert_tuning_432),
                            ConcertTuning.C5_528 to stringResource(R.string.concert_tuning_528),
                        )
                        options.forEach { (option, label) ->
                            val selected = concertTuning == option
                            ReChordGlassChip(
                                label = label,
                                selected = selected,
                                onClick = { AppSettings.setConcertTuning(option) },
                                modifier = Modifier.weight(1f),
                                minHeight = 36.dp,
                                horizontalPadding = 6.dp,
                                verticalPadding = 6.dp,
                            )
                        }
                    }
                    Text(
                        text = stringResource(
                            when (concertTuning) {
                                ConcertTuning.STANDARD_440 -> R.string.concert_tuning_440_subtitle
                                ConcertTuning.A4_432 -> R.string.tuning_432hz_subtitle
                                ConcertTuning.C5_528 -> R.string.concert_tuning_528_subtitle
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        dismissButton = {
            if (!isDefault) {
                ReChordTextButton(
                    text = stringResource(R.string.speed_pitch_reset),
                    onClick = {
                        draftSpeed = PlaybackTuning.SPEED_DEFAULT
                        draftPitch = 0f
                        AppSettings.resetPlaybackTuning()
                    },
                )
            }
        },
        confirmButton = {
            ReChordTextButton(
                text = stringResource(R.string.done),
                onClick = onDismiss,
            )
        },
    )
}
