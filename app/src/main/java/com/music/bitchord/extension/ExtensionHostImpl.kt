package com.music.bitchord.extension

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.media3.common.Player
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.components.dialogs.ExtensionMenuRow
import com.music.bitchord.ui.extension.ExtensionSlots
import com.rechord.extension.ExtensionHost
import com.rechord.extension.ExtensionPlayback
import com.rechord.extension.ExtensionUi
import com.rechord.extension.MethodHooks
import com.rechord.extension.MethodInterceptor
import com.rechord.extension.PlaybackListener
import com.rechord.extension.SlotScope
import com.rechord.extension.UiSlot
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.lang.reflect.Executable
import java.util.concurrent.CopyOnWriteArrayList

/** One extension's side of the app. Remembers everything it was given, to take it back in [close]. */
internal class ExtensionHostImpl(
    private val id: String,
    override val application: Application,
    private val engine: MethodHooks,
    private val currentActivity: () -> Activity?,
    /** [base] with this extension's resources. */
    private val contextOver: (base: Context) -> Context,
    override val dataDir: File,
) : ExtensionHost, AutoCloseable {
    private val given = CopyOnWriteArrayList<AutoCloseable>()

    override val apiVersion = ExtensionHost.API_VERSION
    override val activity: Activity? get() = currentActivity()
    override val context: Context = contextOver(application)
    override val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, failure -> ExtensionManager.fault(id, failure) },
    )

    override val ui = object : ExtensionUi {
        override fun wrap(slot: UiSlot, content: @Composable SlotScope.() -> Unit): AutoCloseable =
            give(ExtensionSlots.add(slot) { WithOwnResources(content) })

        override fun songAction(title: String, icon: ImageVector?, onClick: (Song) -> Unit): AutoCloseable =
            give(
                ExtensionSlots.add(UiSlot.SONG_MENU) {
                    Original()
                    song?.let { song ->
                        ExtensionMenuRow(title, icon) {
                            dismiss()
                            guarded { onClick(song) }
                        }
                    }
                },
            )

        override fun page(id: String, title: String, content: @Composable (PaddingValues) -> Unit): AutoCloseable =
            give(
                ExtensionPages.add(ExtensionPage(this@ExtensionHostImpl.id, id, title) { padding ->
                    ProvideOwnResources { content(padding) }
                }),
            )

        override fun openPage(id: String) = ExtensionPages.open(this@ExtensionHostImpl.id, id)
    }

    override val playback = object : ExtensionPlayback {
        override val player: Player? get() = PlaybackEvents.playerSource?.invoke()
        override fun listen(listener: PlaybackListener): AutoCloseable = give(PlaybackEvents.listen(id, listener))
    }

    override val hooks = object : MethodHooks by engine {
        override fun intercept(method: Executable, interceptor: MethodInterceptor): AutoCloseable =
            give(engine.intercept(method, interceptor))
    }

    override fun close() {
        scope.cancel()
        // Newest first, the way they were stacked.
        given.reversed().forEach { runCatching(it::close) }
        given.clear()
    }

    private fun give(what: AutoCloseable): AutoCloseable {
        given += what
        return AutoCloseable { if (given.remove(what)) what.close() }
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (failure: Throwable) {
            ExtensionManager.fault(id, failure)
        }
    }

    /** The extension's part sees its own resources; the original inside it gets ReChord's back. */
    @Composable
    private fun SlotScope.WithOwnResources(content: @Composable SlotScope.() -> Unit) {
        val slot = this
        val appContext = LocalContext.current
        val appResources = LocalResources.current
        val own = remember(slot, appContext, appResources) {
            object : SlotScope {
                override val song get() = slot.song
                override fun dismiss() = slot.dismiss()

                @Composable
                override fun Original() = CompositionLocalProvider(
                    LocalContext provides appContext,
                    LocalResources provides appResources,
                ) { slot.Original() }
            }
        }
        ProvideOwnResources { own.content() }
    }

    @Composable
    private fun ProvideOwnResources(content: @Composable () -> Unit) {
        val base = LocalContext.current
        val own = remember(base) { contextOver(base) }
        CompositionLocalProvider(LocalContext provides own, LocalResources provides own.resources, content = content)
    }
}
