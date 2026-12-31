package com.music.bitchord.data.settings

/**
 * App-wide backdrop visual style behind Home, Library, Local Music, Search, Replay,
 * Settings, and coverless detail screens.
 */
enum class AppBackdropStyle {
    /** Soft 3-blob ambient radial mesh (default). */
    AMBIENT_MESH,

    /** Smooth top-down tonal wash adaptive to Dynamic artwork or the selected Color theme. */
    GRADIENT,

    /** Clean solid theme surface with no color wash. */
    NONE,
    ;

    companion object {
        fun fromStored(raw: String?): AppBackdropStyle =
            entries.firstOrNull { it.name == raw } ?: AMBIENT_MESH
    }
}
