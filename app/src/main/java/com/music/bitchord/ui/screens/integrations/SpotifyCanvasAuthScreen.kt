package com.music.bitchord.ui.screens.integrations

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import com.music.bitchord.ui.icons.SfIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.music.bitchord.ui.components.AppAmbientBackdrop
import com.music.bitchord.ui.components.rememberAppAmbientBackdropState
import com.music.bitchord.ui.components.chrome.IosSwitch
import com.music.bitchord.ui.components.chrome.horizontalSafeInsets
import com.music.bitchord.ui.components.glass.ReChordGlassTextField
import com.music.bitchord.ui.components.glass.ReChordPrimaryButton
import com.music.bitchord.ui.components.glass.ReChordSubpageScaffold
import com.music.bitchord.ui.components.glass.rechordGlassStickyBar
import com.music.bitchord.ui.theme.stableStatusBarInsets
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.R
import com.music.bitchord.ui.screens.local.label

@Composable
fun SpotifyCanvasAuthScreen(
    onNavigateUp: () -> Unit
) {
    val currentToken by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    val disableSpotify by AppSettings.disableSpotifyCanvas.collectAsStateWithLifecycle()
    val prioritizeSpotify by AppSettings.prioritizeSpotifyCanvas.collectAsStateWithLifecycle()
    var tokenInput by remember(currentToken) { mutableStateOf(currentToken) }

    val backdropState = rememberAppAmbientBackdropState(artworkUrl = null)
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AppAmbientBackdrop(state = backdropState, modifier = Modifier.fillMaxSize())
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .rechordGlassStickyBar()
                        // Kept clear of the status bar even while the player has it hidden.
                        .windowInsetsPadding(stableStatusBarInsets())
                        .windowInsetsPadding(horizontalSafeInsets)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onNavigateUp) {
                        Icon(
                            SfIcons.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = stringResource(R.string.spotify_canvas_setup),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                ReChordSubpageScaffold(
                    modifier = Modifier
                        .weight(1f)
                        .navigationBarsPadding()
                        .imePadding(),
                    horizontalPadding = 16.dp,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.spotify_canvas_setup_description),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )

                    SpotifyCanvasSettingToggle(
                        icon = SfIcons.MotionPhotosOff,
                        title = stringResource(R.string.disable_spotify_canvas),
                        subtitle = stringResource(R.string.disable_spotify_canvas_subtitle),
                        checked = disableSpotify,
                        onCheckedChange = AppSettings::setDisableSpotifyCanvas,
                    )

                    SpotifyCanvasSettingToggle(
                        icon = SfIcons.StarFill,
                        title = stringResource(R.string.prioritize_spotify_canvas),
                        subtitle = stringResource(R.string.prioritize_spotify_canvas_subtitle),
                        checked = prioritizeSpotify,
                        onCheckedChange = AppSettings::setPrioritizeSpotifyCanvas,
                        enabled = !disableSpotify,
                    )

                    Text(
                        text = stringResource(R.string.spotify_canvas_setup_steps),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp, bottom = 24.dp),
                    )

                    ReChordGlassTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        placeholder = "",
                        label = stringResource(R.string.spdc_token),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                    )

                    ReChordPrimaryButton(
                        text = stringResource(R.string.save),
                        onClick = {
                            AppSettings.setSpotifySpdcToken(tokenInput.trim())
                            onNavigateUp()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SpotifyCanvasSettingToggle(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .alpha(if (enabled) 1f else 0.45f)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IosSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
