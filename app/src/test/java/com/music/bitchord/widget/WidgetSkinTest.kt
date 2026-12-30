package com.music.bitchord.widget

import com.music.bitchord.R
import com.music.bitchord.data.settings.NowPlayingLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class WidgetSkinTest {

    @Test
    fun `layout selection picks split wide layout for Vinyl Poster and Speaker`() {
        assertEquals(R.layout.widget_media_wide_split, MediaWidget.layoutResFor(wide = true, skin = NowPlayingLayout.VINYL))
        assertEquals(R.layout.widget_media_wide_split, MediaWidget.layoutResFor(wide = true, skin = NowPlayingLayout.POSTER))
        assertEquals(R.layout.widget_media_wide_split, MediaWidget.layoutResFor(wide = true, skin = NowPlayingLayout.SPEAKER))
        assertEquals(R.layout.widget_media_wide, MediaWidget.layoutResFor(wide = true, skin = NowPlayingLayout.DEFAULT))
        assertEquals(R.layout.widget_media_wide, MediaWidget.layoutResFor(wide = true, skin = NowPlayingLayout.TAPE_DECK))

        for (skin in NowPlayingLayout.entries) {
            assertEquals(R.layout.widget_media_compact, MediaWidget.layoutResFor(wide = false, skin = skin))
        }
    }

    @Test
    fun `binder budget scaler leaves normal phone widgets untouched and clamps oversized tablets`() {
        // 330x330 ARGB_8888 = 435,600 bytes (< 750,000) -> no downscale
        assertEquals(1f, MediaWidgetArt.scaleForBinderBudget(330, 330), 0.0001f)

        // 2400x1200 ARGB_8888 = 11,520,000 bytes -> scaled strictly below Binder byte cap
        val scale = MediaWidgetArt.scaleForBinderBudget(2400, 1200)
        assertTrue("Expected downscale < 1f, got $scale", scale < 1f)
        val scaledW = (2400 * scale).roundToInt()
        val scaledH = (1200 * scale).roundToInt()
        val scaledBytes = scaledW.toLong() * scaledH.toLong() * 4L
        assertTrue(
            "Scaled bitmap ($scaledW x $scaledH = $scaledBytes B) must stay within Binder cap",
            scaledBytes <= MediaWidgetArt.MAX_WIDGET_BITMAP_BYTES + 16_384,
        )
        // Preserves 2:1 aspect ratio
        assertEquals(2.0, scaledW.toDouble() / scaledH.toDouble(), 0.05)

        // Zero or negative dimensions safely return 1f
        assertEquals(1f, MediaWidgetArt.scaleForBinderBudget(0, 100), 0.0001f)
        assertEquals(1f, MediaWidgetArt.scaleForBinderBudget(100, -5), 0.0001f)
    }

    @Test
    fun `dedicated skin providers bind to matching NowPlayingLayout`() {
        assertEquals(NowPlayingLayout.VINYL, MediaWidgetVinyl().skinForTest())
        assertEquals(NowPlayingLayout.POSTER, MediaWidgetPoster().skinForTest())
        assertEquals(NowPlayingLayout.TAPE_DECK, MediaWidgetTapeDeck().skinForTest())
        assertEquals(NowPlayingLayout.SPEAKER, MediaWidgetSpeaker().skinForTest())
        assertEquals(NowPlayingLayout.DEFAULT, MediaWidgetSquare().skinForTest())
        assertEquals(NowPlayingLayout.DEFAULT, MediaWidgetWide().skinForTest())
    }

    private fun MediaWidget.skinForTest(): NowPlayingLayout {
        val field = MediaWidget::class.java.getDeclaredMethod("getSkin")
        field.isAccessible = true
        return field.invoke(this) as NowPlayingLayout
    }
}
