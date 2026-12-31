package com.music.bitchord.ui.extension

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.music.bitchord.data.model.Song
import com.rechord.extension.SlotScope
import com.rechord.extension.UiSlot

/** What extensions draw in each slot, the latest outermost. */
object ExtensionSlots {
    internal class Contribution(val content: @Composable SlotScope.() -> Unit)

    private var bySlot by mutableStateOf(emptyMap<UiSlot, List<Contribution>>())

    /** Whether anything is in [slot], for a place that shouldn't exist while it is empty. */
    fun isUsed(slot: UiSlot): Boolean = slot in bySlot

    @Synchronized
    fun add(slot: UiSlot, content: @Composable SlotScope.() -> Unit): AutoCloseable {
        val contribution = Contribution(content)
        bySlot = bySlot + (slot to of(slot) + contribution)
        return AutoCloseable { remove(slot, contribution) }
    }

    @Synchronized
    private fun remove(slot: UiSlot, contribution: Contribution) {
        val left = of(slot) - contribution
        bySlot = if (left.isEmpty()) bySlot - slot else bySlot + (slot to left)
    }

    internal fun of(slot: UiSlot): List<Contribution> = bySlot[slot].orEmpty()
}

/** Draws [original], or what extensions have made of it. */
@Composable
fun ExtensionSlot(
    slot: UiSlot,
    song: Song? = null,
    onDismiss: () -> Unit = {},
    original: @Composable () -> Unit = {},
) {
    val contributions = ExtensionSlots.of(slot)
    if (contributions.isEmpty()) {
        original()
        return
    }
    // Its own layout, so what an extension draws after the original lands
    // under it wherever the slot happens to be.
    if (slot == UiSlot.APP) {
        Box(Modifier.fillMaxSize()) { Layer(contributions, song, onDismiss, original) }
    } else {
        Column(Modifier.fillMaxWidth()) { Layer(contributions, song, onDismiss, original) }
    }
}

@Composable
private fun Layer(
    contributions: List<ExtensionSlots.Contribution>,
    song: Song?,
    onDismiss: () -> Unit,
    original: @Composable () -> Unit,
) {
    val outermost = contributions.lastOrNull()
    if (outermost == null) {
        original()
        return
    }
    val subject = song
    val scope = remember(contributions, song, onDismiss, original) {
        object : SlotScope {
            override val song = subject
            override fun dismiss() = onDismiss()

            @Composable
            override fun Original() = Layer(contributions.dropLast(1), song, onDismiss, original)
        }
    }
    key(outermost) { outermost.content(scope) }
}
