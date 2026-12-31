package com.music.bitchord.ui.extension

import com.rechord.extension.UiSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionSlotsTest {
    @Test fun `a slot is in use for as long as something is in it`() {
        assertFalse(ExtensionSlots.isUsed(UiSlot.HOME_TOP))
        val first = ExtensionSlots.add(UiSlot.HOME_TOP) {}
        val second = ExtensionSlots.add(UiSlot.HOME_TOP) {}
        assertEquals(2, ExtensionSlots.of(UiSlot.HOME_TOP).size)
        assertFalse(ExtensionSlots.isUsed(UiSlot.SETTINGS))
        first.close()
        first.close()
        assertTrue(ExtensionSlots.isUsed(UiSlot.HOME_TOP))
        second.close()
        assertFalse(ExtensionSlots.isUsed(UiSlot.HOME_TOP))
    }
}
