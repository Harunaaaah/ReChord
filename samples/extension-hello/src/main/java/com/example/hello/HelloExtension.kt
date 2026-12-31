package com.example.hello

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.rechord.extension.ExtensionHost
import com.rechord.extension.PlaybackListener
import com.rechord.extension.RechordExtension
import com.rechord.extension.UiSlot
import java.io.File

/** A card on Home, a page, a row in every song's menu, a count that is kept, and one changed method. */
class HelloExtension : RechordExtension {
    private var finished by mutableIntStateOf(0)

    override fun onLoad(host: ExtensionHost) {
        val saved = File(host.dataDir, "finished")
        finished = saved.takeIf(File::exists)?.readText()?.toIntOrNull() ?: 0

        host.playback.listen(object : PlaybackListener {
            override fun onListened(song: Song, playedMs: Long, finished: Boolean) {
                if (!finished) return
                this@HelloExtension.finished++
                saved.writeText(this@HelloExtension.finished.toString())
            }
        })

        host.ui.wrap(UiSlot.HOME_TOP) {
            Original()
            Text(
                text = stringResource(R.string.greeting),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { host.ui.openPage("count") }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }

        host.ui.page("count", host.context.getString(R.string.greeting)) { padding ->
            Column(
                modifier = Modifier.padding(padding).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.greeting),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.finished, finished),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        host.ui.songAction(host.context.getString(R.string.copy)) { song ->
            host.application.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText(song.title, song.title))
        }

        // The player's times, from 1:05 to 1m 05s.
        if (host.hooks.isAvailable) {
            val formatTime = host.application.classLoader
                .loadClass("com.music.bitchord.ui.player.controls.PlayerControlsKt")
                .getDeclaredMethod("formatTime", Long::class.javaPrimitiveType)
            host.hooks.intercept(formatTime) { call ->
                val (minutes, seconds) = (call.proceed() as String).split(':')
                "${minutes}m ${seconds}s"
            }
        }
    }
}
