package com.music.bitchord.ui.player

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.StateFlow

interface LayoutPreviewCache {
    /** Bumped whenever a thumbnail enters memory, so visible pages can refresh. */
    val changes: StateFlow<Long>
    fun memory(key: String): ImageBitmap?
    fun memoryLatest(slot: String): ImageBitmap?
    suspend fun load(key: String): ImageBitmap?
    suspend fun loadLatest(slot: String): ImageBitmap?
    suspend fun store(key: String, slot: String, image: ImageBitmap)
}
