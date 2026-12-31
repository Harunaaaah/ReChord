package com.music.bitchord.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.music.bitchord.R
import com.music.bitchord.playback.AppExitController
import com.music.bitchord.playback.findActivity
import com.music.bitchord.ui.components.glass.ReChordGlassAlertDialog
import com.music.bitchord.ui.components.glass.ReChordTextButton

@Composable
internal fun SettingsExitGroup(onRequestExit: () -> Unit) {
    SettingsGroup {
        SettingsRow(
            icon = Icons.AutoMirrored.Rounded.ExitToApp,
            title = stringResource(R.string.exit_app),
            onClick = onRequestExit,
        )
    }
}

@Composable
internal fun SettingsExitSearchGroup(search: SettingsSearch, onRequestExit: () -> Unit) {
    SearchableSettingsGroup(search) {
        val title = stringResource(R.string.exit_app)
        row(title, "exit", "quit", "close", "stop") {
            SettingsRow(
                icon = Icons.AutoMirrored.Rounded.ExitToApp,
                title = title,
                onClick = onRequestExit,
            )
        }
    }
}

@Composable
internal fun ExitAppConfirmDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    ReChordGlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.exit_app_confirm_title)) },
        text = { Text(stringResource(R.string.exit_app_confirm_message)) },
        confirmButton = {
            ReChordTextButton(
                text = stringResource(R.string.exit_app_action),
                onClick = {
                    onDismiss()
                    AppExitController.exitApp(context, context.findActivity())
                },
            )
        },
        dismissButton = {
            ReChordTextButton(
                text = stringResource(R.string.cancel),
                onClick = onDismiss,
            )
        },
    )
}
