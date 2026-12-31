package com.music.bitchord.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.AppBackdropStyle
import com.music.bitchord.data.settings.ReChordBrandColors
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Resolved accent palette provided at the app theme root.
 *
 * Exposed via [compositionLocalOf] (not `staticCompositionLocalOf`) so animated
 * dynamic-accent transitions only recompose leaves that read [LocalReChordAccent]
 * instead of invalidating the entire app composition tree on every frame.
 */
@Immutable
data class ReChordAccentTokens(
    val style: AccentStyle = AccentStyle.RECHORD,
    val accent: Color = Color(ReChordBrandColors.ACCENT_DARK),
    val onAccent: Color = Color(ReChordBrandColors.OBSIDIAN_BG),
    val gradient: List<Color> = listOf(
        Color(ReChordBrandColors.SPECTRUM_VIOLET),
        Color(ReChordBrandColors.SPECTRUM_FUCHSIA),
        Color(ReChordBrandColors.SPECTRUM_ROSE),
    ),
)

/**
 * Active ReChord accent color for highlighted icons, progress bars, badges, and
 * active track titles. Defaults to [Color.Unspecified] where no provider sits
 * (such as Android TV) so callers fall back cleanly to `MaterialTheme.colorScheme.primary`.
 */
val LocalReChordAccent = compositionLocalOf { Color.Unspecified }

/** Guaranteed WCAG-AA foreground color to draw on top of [LocalReChordAccent]. */
val LocalReChordOnAccent = compositionLocalOf { Color.Unspecified }

/** Brand or dynamic multi-stop gradient colors for pills, orbs, and progress hairlines. */
val LocalReChordGradient = compositionLocalOf<List<Color>> { emptyList() }

/** Currently selected [AccentStyle] preference. */
val LocalAccentStyle = compositionLocalOf { AccentStyle.RECHORD }

/** Currently selected [AppBackdropStyle] preference. */
val LocalAppBackdropStyle = compositionLocalOf { AppBackdropStyle.AMBIENT_MESH }

/**
 * Lightweight process-local bridge carrying the currently playing artwork URL
 * to the theme root without adding state collectors inside `MainActivity.BitChordApp`.
 */
object ReChordAccentBus {
    val currentArtworkUrl = MutableStateFlow<String?>(null)
}

/** Resolves [LocalReChordAccent] with a safe [fallback] when unspecified. */
@Composable
fun reChordAccentOr(fallback: Color): Color {
    val accent = LocalReChordAccent.current
    return if (accent == Color.Unspecified) fallback else accent
}

/**
 * True only for ReChord's true AMOLED schemes (`AmoledColors` / `ReChordAmoledColors`),
 * where both [background] and [surface] are pure `#000000`. Non-ReChord dark themes
 * (`DarkColors`) use a `#000000` background with elevated `#0D0D0F` surfaces and are NOT AMOLED.
 */
fun androidx.compose.material3.ColorScheme.isAmoledScheme(): Boolean =
    background == Color.Black && surface == Color.Black
