package com.music.bitchord.widget

import android.content.Context
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.VinylAppearance
import com.music.bitchord.data.settings.computeAccessibleAccentArgb

/**
 * Snapshot of the user's current visual & skin settings used when rendering a home-screen widget.
 *
 * Reads live [AppSettings] flows (initialized in [com.music.bitchord.BitChordApplication.onCreate])
 * and maps [AccentStyle] to a dark-surface WCAG-AA accent color so widgets stay visually cohesive
 * with the app's color theme and player skin finishes.
 */
internal data class WidgetVisualSnapshot(
    val playerLayout: NowPlayingLayout = NowPlayingLayout.DEFAULT,
    val accentStyle: AccentStyle = AccentStyle.RECHORD,
    val accentArgb: Int = computeAccessibleAccentArgb(AccentStyle.RECHORD, darkTheme = true),
    val vinylAppearance: VinylAppearance = VinylAppearance(),
    val tapeDeckAppearance: TapeDeckAppearance = TapeDeckAppearance(),
    val speakerAppearance: SpeakerAppearance = SpeakerAppearance(),
) {
    val isMonochrome: Boolean get() = accentStyle == AccentStyle.MONOCHROME

    companion object {
        fun load(context: Context): WidgetVisualSnapshot {
            val style = AppSettings.accentStyle.value
            val accent = computeAccessibleAccentArgb(style, darkTheme = true)
            return WidgetVisualSnapshot(
                playerLayout = AppSettings.nowPlayingLayout.value,
                accentStyle = style,
                accentArgb = accent,
                vinylAppearance = AppSettings.vinylAppearance.value,
                tapeDeckAppearance = AppSettings.tapeDeckAppearance.value,
                speakerAppearance = AppSettings.speakerAppearance.value,
            )
        }
    }
}
