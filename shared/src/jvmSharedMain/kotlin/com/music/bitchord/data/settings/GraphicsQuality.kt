package com.music.bitchord.data.settings

/** How often continuous animations (a turning record, moving lyrics) may draw. */
enum class MotionFrameRate(
    /** Frames a second, or 0 for as many as the display shows. */
    val maxFps: Int,
) {
    FPS_30(30),
    FPS_60(60),
    DISPLAY(0),
}

/** Every effect a graphics preset decides. The defaults are how the app looks out of the box. */
data class GraphicsEffects(
    val shadows: Boolean = true,
    val blur: Boolean = true,
    val lyricsBlur: Boolean = true,
    val colorBlending: Boolean = true,
    val animatedCovers: Boolean = true,
    val detailedTextures: Boolean = true,
    val motionFrameRate: MotionFrameRate = MotionFrameRate.DISPLAY,
    val liquidGlass: Boolean = false,
    /** Only has an effect along with [liquidGlass]. */
    val progressiveBlur: Boolean = false,
    /** Zero-blur animated aurora gradient backdrop in Now Playing. */
    val auroraBackdrop: Boolean = true,
    /** Ambient cover-art glow on Home/Library and tint inside the MiniPlayer. */
    val ambientChrome: Boolean = true,
    /** Artwork-tinted cover shadows and subtle tactile press depth. */
    val coloredShadows: Boolean = true,
    /** Live audio-reactive visualizer in Now Playing. */
    val audioVisualizer: Boolean = true,
) {
    /**
     * The preset these effects amount to, or [GraphicsQuality.CUSTOM]. It is always worked out and never saved,
     * so it can't disagree with the switches. What can't be shown doesn't count: Liquid Glass where the phone
     * lacks it ([glassSupported]), and animated covers without an online library ([online]).
     */
    fun quality(glassSupported: Boolean, online: Boolean = true): GraphicsQuality {
        val seen = visible(glassSupported, online)
        return GraphicsQuality.entries.firstOrNull { it.effects?.visible(glassSupported, online) == seen }
            ?: GraphicsQuality.CUSTOM
    }

    private fun visible(glassSupported: Boolean, online: Boolean): GraphicsEffects {
        val glass = liquidGlass && glassSupported
        return copy(
            liquidGlass = glass,
            progressiveBlur = progressiveBlur && glass,
            animatedCovers = animatedCovers && online,
            coloredShadows = coloredShadows && shadows,
        )
    }
}

/** Graphics presets, lightest first. The order matters: where two look the same, the lighter one is named. */
enum class GraphicsQuality(
    /** What choosing this preset switches on and off; null for a mix that is no preset. */
    val effects: GraphicsEffects?,
) {
    LOW(
        GraphicsEffects(
            shadows = false,
            blur = false,
            lyricsBlur = false,
            colorBlending = false,
            animatedCovers = false,
            detailedTextures = false,
            motionFrameRate = MotionFrameRate.FPS_30,
            auroraBackdrop = false,
            ambientChrome = false,
            coloredShadows = false,
            audioVisualizer = false,
        ),
    ),
    MEDIUM(GraphicsEffects(lyricsBlur = false, motionFrameRate = MotionFrameRate.FPS_60)),
    HIGH(GraphicsEffects()),
    ULTRA(GraphicsEffects(liquidGlass = true, progressiveBlur = true)),
    CUSTOM(null),
    ;

    companion object {
        /** The presets to offer. Ultra is Liquid Glass, so it needs a phone that can draw it. */
        fun presets(glassSupported: Boolean): List<GraphicsQuality> =
            entries.filter { it.effects != null && (it != ULTRA || glassSupported) }

        /**
         * Default value for the extended visual effects (`auroraBackdrop`, `ambientChrome`,
         * `coloredShadows`, `audioVisualizer`) when upgrading from an older install or
         * restoring a backup that predates those keys.
         *
         * Existing Low-preset users stay on Low (`false`) instead of silently flipping to
         * Custom with heavy effects turned on; everyone else gets the new effects ON (`true`).
         */
        fun defaultExtendedVisualEffects(
            shadows: Boolean,
            blur: Boolean,
            lyricsBlur: Boolean,
            colorBlending: Boolean,
            detailedTextures: Boolean,
            motionFrameRate: MotionFrameRate,
        ): Boolean {
            val low = LOW.effects!!
            val matchesLegacyLow =
                shadows == low.shadows &&
                blur == low.blur &&
                lyricsBlur == low.lyricsBlur &&
                colorBlending == low.colorBlending &&
                detailedTextures == low.detailedTextures &&
                motionFrameRate == low.motionFrameRate
            return !matchesLegacyLow
        }
    }
}
