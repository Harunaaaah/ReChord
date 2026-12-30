package com.music.bitchord.extension

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal class ExtensionPage(
    val extensionId: String,
    val id: String,
    val title: String,
    val content: @Composable (PaddingValues) -> Unit,
)

/** The pages extensions have added, and the requests to open one. */
internal object ExtensionPages {
    var all by mutableStateOf(emptyList<ExtensionPage>())
        private set

    private val requests = MutableSharedFlow<ExtensionPage>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Collected by the app shell, which owns the navigator. */
    val toOpen = requests.asSharedFlow()

    @Synchronized
    fun add(page: ExtensionPage): AutoCloseable {
        all = all.filterNot { it.extensionId == page.extensionId && it.id == page.id } + page
        return AutoCloseable { remove(page) }
    }

    @Synchronized
    private fun remove(page: ExtensionPage) {
        all = all - page
    }

    fun find(extensionId: String, id: String): ExtensionPage? =
        all.firstOrNull { it.extensionId == extensionId && it.id == id }

    fun open(extensionId: String, id: String) {
        find(extensionId, id)?.let(requests::tryEmit)
    }
}
