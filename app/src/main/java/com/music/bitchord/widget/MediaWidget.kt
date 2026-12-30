package com.music.bitchord.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.music.bitchord.MainActivity
import com.music.bitchord.R
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.playback.PlayerDeepLink
import com.music.bitchord.ui.player.WidgetSkinCanvas
import com.music.bitchord.ui.player.WidgetSkinForm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** Responsive size tier resolved from a widget instance's measured dp bounds. */
internal enum class WidgetSizeClass {
    /** 4×1 horizontal capsule (`heightDp <= 118`, `widthDp >= 180`, `width >= 2.7 × height`). */
    PILL,

    /** 2×2 (or `< 215dp` wide) compact square card. */
    COMPACT,

    /** 4×2 wide horizontal card (`>= 215dp` wide, shorter than a 3-row showcase card). */
    WIDE,

    /** 4×3 / 4×4 full showcase card (`>= 215dp` wide, `>= 180dp` tall, `height >= 0.70 × width`). */
    LARGE,
}

/**
 * The home-screen widget: the cover of what's playing, with a transport across
 * the foot of it (or beside it in 4×2 split skins, or as a 4×1 capsule / 4×4
 * showcase card depending on how the user resizes it).
 */
abstract class MediaWidget : AppWidgetProvider() {

    protected abstract val fallbackWidthDp: Int

    /** Which ReChord player skin this widget provider renders. */
    protected open val skin: NowPlayingLayout = NowPlayingLayout.DEFAULT

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        renderAsync(context, ids)
    }

    /** Fires on every resize, which is a re-render: the bitmap is size-specific. */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        newOptions: Bundle?,
    ) {
        renderAsync(context, intArrayOf(id))
    }

    /** A widget that has been dragged off the home screen has no last cover. */
    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) {
            lastArt.remove(id)
            lastPillDisc.remove(id)
            lastPillBody.remove(id)
            widgetGeneration.remove(id)
        }
    }

    override fun onDisabled(context: Context) {
        if (!hasAnyPlacedWidgets(context)) {
            MediaWidgetArt.clear()
            lastArt.clear()
            lastPillDisc.clear()
            lastPillBody.clear()
            widgetGeneration.clear()
        }
    }

    private fun renderAsync(context: Context, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        val fallback = fallbackWidthDp
        val widgetSkin = skin
        scope.launch {
            try {
                render(app, ids, fallback, widgetSkin, SystemClock.elapsedRealtime() + BROADCAST_BUDGET_MS)
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    companion object {

        const val WIDE_LAYOUT_MIN_DP = 215

        private const val PILL_MIN_WIDTH_DP = 180
        private const val PILL_MAX_HEIGHT_DP = 118
        private const val LARGE_MIN_HEIGHT_DP = 180
        private const val SHORT_COMPACT_MAX_HEIGHT_DP = 90

        /**
         * Classifies any measured widget footprint into its responsive layout tier so
         * `4×1`, `2×2`, `4×2`, `4×3`, and `4×4` all land on the right layout across both
         * compact 4-column phones and tall 5-column launchers / tablets.
         */
        internal fun sizeClassFor(widthDp: Int, heightDp: Int): WidgetSizeClass = when {
            widthDp >= PILL_MIN_WIDTH_DP &&
                heightDp > 0 &&
                heightDp <= PILL_MAX_HEIGHT_DP &&
                widthDp * 10 >= heightDp * 27 -> WidgetSizeClass.PILL
            widthDp < WIDE_LAYOUT_MIN_DP -> WidgetSizeClass.COMPACT
            heightDp >= LARGE_MIN_HEIGHT_DP && heightDp * 100 >= widthDp * 70 -> WidgetSizeClass.LARGE
            else -> WidgetSizeClass.WIDE
        }

        fun refresh(context: Context) {
            val app = context.applicationContext
            MediaWidgetPill.refresh(app)
            synchronized(refreshLock) {
                refreshJob?.cancel()
                refreshJob = scope.launch {
                    val manager = runCatching { AppWidgetManager.getInstance(app) }.getOrNull() ?: return@launch
                    for (entry in PROVIDERS) {
                        val ids = runCatching {
                            manager.getAppWidgetIds(ComponentName(app, entry.provider))
                        }.getOrNull()
                        if (ids == null || ids.isEmpty()) continue
                        render(app, ids, entry.fallbackWidthDp, entry.skin, deadline = null)
                    }
                }
            }
        }

        private fun hasAnyPlacedWidgets(context: Context): Boolean {
            val app = context.applicationContext
            val manager = runCatching { AppWidgetManager.getInstance(app) }.getOrNull() ?: return false
            for (entry in PROVIDERS) {
                val ids = runCatching { manager.getAppWidgetIds(ComponentName(app, entry.provider)) }.getOrNull()
                if (ids != null && ids.isNotEmpty()) return true
            }
            val pillIds = runCatching {
                manager.getAppWidgetIds(ComponentName(app, MediaWidgetPill::class.java))
            }.getOrNull()
            return pillIds != null && pillIds.isNotEmpty()
        }

        private suspend fun render(
            context: Context,
            ids: IntArray,
            fallbackWidthDp: Int,
            skin: NowPlayingLayout,
            deadline: Long?,
        ) {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
            val tickets = ids.map { id ->
                val counter = widgetGeneration.computeIfAbsent(id) { AtomicLong(0L) }
                Triple(id, counter, counter.incrementAndGet())
            }
            val snapshot = MediaWidgetSnapshot.load(context)
            val visual = WidgetVisualSnapshot.load(context)
            val key = snapshot.artworkUrl ?: KEY_NO_ARTWORK
            for ((id, genCounter, gen) in tickets) {
                if (genCounter.get() != gen) continue
                val budget = when (deadline) {
                    null -> RENDER_TIMEOUT_MS
                    else -> minOf(RENDER_TIMEOUT_MS, deadline - SystemClock.elapsedRealtime())
                }
                if (budget <= 0L) return
                withTimeoutOrNull(budget) { render(context, manager, id, snapshot, visual, key, fallbackWidthDp, skin, genCounter, gen) }
            }
        }

        private suspend fun render(
            context: Context,
            manager: AppWidgetManager,
            id: Int,
            snapshot: MediaWidgetSnapshot,
            visual: WidgetVisualSnapshot,
            key: String,
            fallbackWidthDp: Int,
            skin: NowPlayingLayout,
            genCounter: AtomicLong,
            generation: Long,
        ) {
            val size = measure(context, manager, id, fallbackWidthDp)
            val isRtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            if (size.sizeClass == WidgetSizeClass.PILL) {
                renderAsPill(context, manager, id, snapshot, visual, size, skin, isRtl, genCounter, generation)
                return
            }
            val form = when (size.sizeClass) {
                WidgetSizeClass.COMPACT -> WidgetSkinForm.COMPACT
                WidgetSizeClass.LARGE -> WidgetSkinForm.LARGE
                WidgetSizeClass.WIDE,
                WidgetSizeClass.PILL,
                -> WidgetSkinForm.WIDE
            }
            val spec = visual.toSpec(
                skin = skin,
                form = form,
                widthPx = size.widthPx,
                heightPx = size.heightPx,
                bandPx = size.bandPx,
                density = size.effectiveDensity,
                isPlaying = snapshot.isPlaying,
                isRtl = isRtl,
            )
            val cached = MediaWidgetArt.peek(key, spec)
            if (cached == null) {
                synchronized(genCounter) {
                    if (genCounter.get() != generation) return
                    manager.push(id, views(context, snapshot, size, skin, lastArt[id]))
                }
            }
            val art = cached ?: MediaWidgetArt.render(
                context = context,
                artworkUrl = snapshot.artworkUrl,
                widthPx = size.widthPx,
                heightPx = size.heightPx,
                bandPx = size.bandPx,
                key = key,
                cornerRadiusPx = size.cornerRadiusPx,
                skin = skin,
                form = form,
                isPlaying = snapshot.isPlaying,
                isRtl = isRtl,
                visual = visual,
                density = size.effectiveDensity,
            )
            synchronized(genCounter) {
                if (genCounter.get() != generation) return
                lastArt[id] = art
                manager.push(id, views(context, snapshot, size, skin, art))
            }
        }

        private suspend fun renderAsPill(
            context: Context,
            manager: AppWidgetManager,
            id: Int,
            snapshot: MediaWidgetSnapshot,
            visual: WidgetVisualSnapshot,
            size: WidgetSize,
            skin: NowPlayingLayout,
            isRtl: Boolean,
            genCounter: AtomicLong,
            generation: Long,
        ) {
            val resources = context.resources
            val density = resources.displayMetrics.density
            val rawDiscPx = resources.getDimensionPixelSize(R.dimen.widget_pill_art).coerceAtLeast(1)
            val discScale = MediaWidgetArt.scaleForBinderBudget(
                rawDiscPx,
                rawDiscPx,
                maxBytes = MediaWidgetArt.MAX_PILL_DISC_BYTES,
            )
            val discPx = (rawDiscPx * discScale).roundToInt().coerceAtLeast(1)
            val discDensity = (density * discScale).coerceAtLeast(1f)
            val artUrl = snapshot.artworkUrl
            val artKey = artUrl ?: KEY_NO_ARTWORK
            val hideBadge = WidgetSkinCanvas.usesFullBleedPillArt(skin)
            val discSpec = if (hideBadge) null else visual.toSpec(
                skin = skin,
                form = WidgetSkinForm.PILL_BADGE,
                widthPx = discPx,
                heightPx = discPx,
                bandPx = 0,
                density = discDensity,
                isPlaying = snapshot.isPlaying,
                isRtl = isRtl,
            )
            val bodySpec = visual.toSpec(
                skin = skin,
                form = WidgetSkinForm.PILL_BODY,
                widthPx = size.widthPx,
                heightPx = size.heightPx,
                bandPx = 0,
                density = size.effectiveDensity,
                isPlaying = snapshot.isPlaying,
                isRtl = isRtl,
            )
            val cachedDisc = discSpec?.let { MediaWidgetArt.peekCircle(artKey, it) }
            val cachedBody = artUrl?.let { MediaWidgetArt.peekPill(it, bodySpec) }
            if ((!hideBadge && cachedDisc == null) || cachedBody == null) {
                synchronized(genCounter) {
                    if (genCounter.get() != generation) return
                    manager.push(
                        id,
                        MediaWidgetPill.buildViews(
                            context,
                            snapshot,
                            if (hideBadge) null else (cachedDisc ?: lastPillDisc[id]),
                            cachedBody ?: lastPillBody[id],
                            hideBadge = hideBadge,
                        ),
                    )
                }
            }
            val disc = if (hideBadge) {
                null
            } else {
                cachedDisc ?: MediaWidgetArt.circle(
                    context = context,
                    artworkUrl = artUrl,
                    sizePx = discPx,
                    key = artUrl,
                    skin = skin,
                    isPlaying = snapshot.isPlaying,
                    isRtl = isRtl,
                    visual = visual,
                    density = discDensity,
                )
            }
            val body = cachedBody ?: MediaWidgetArt.pill(
                context = context,
                artworkUrl = artUrl,
                widthPx = size.widthPx,
                heightPx = size.heightPx,
                key = artUrl,
                skin = skin,
                isPlaying = snapshot.isPlaying,
                isRtl = isRtl,
                visual = visual,
                density = size.effectiveDensity,
            )
            synchronized(genCounter) {
                if (genCounter.get() != generation) return
                if (disc != null) lastPillDisc[id] = disc else lastPillDisc.remove(id)
                lastPillBody[id] = body
                manager.push(id, MediaWidgetPill.buildViews(context, snapshot, disc, body, hideBadge = hideBadge))
            }
        }

        // ---- views ----

        internal fun layoutResFor(sizeClass: WidgetSizeClass, skin: NowPlayingLayout): Int = when (sizeClass) {
            WidgetSizeClass.PILL -> R.layout.widget_media_pill
            WidgetSizeClass.COMPACT -> R.layout.widget_media_compact
            WidgetSizeClass.LARGE -> R.layout.widget_media_large
            WidgetSizeClass.WIDE -> if (WidgetSkinCanvas.usesSplitWideLayout(skin)) {
                R.layout.widget_media_wide_split
            } else {
                R.layout.widget_media_wide
            }
        }

        private fun views(
            context: Context,
            snapshot: MediaWidgetSnapshot,
            size: WidgetSize,
            skin: NowPlayingLayout,
            art: Bitmap?,
        ): RemoteViews {
            val layout = layoutResFor(size.sizeClass, skin)
            val views = RemoteViews(context.packageName, layout)
            art?.let { views.setImageViewBitmap(R.id.widget_art, it) }

            views.setTextViewText(
                R.id.widget_title,
                if (snapshot.hasTrack) {
                    snapshot.title
                } else {
                    context.getString(R.string.widget_nothing_played)
                },
            )
            if (size.sizeClass == WidgetSizeClass.COMPACT) {
                // On 2×1 short strips (< 90dp tall), hide the title so the 3 transport buttons never clip.
                views.setViewVisibility(R.id.widget_title, if (size.shortCompact) View.GONE else View.VISIBLE)
            }
            val hasArtist = size.sizeClass == WidgetSizeClass.WIDE || size.sizeClass == WidgetSizeClass.LARGE
            if (hasArtist) {
                views.setTextViewText(R.id.widget_artist, snapshot.artist)
                views.setViewVisibility(
                    R.id.widget_artist,
                    if (snapshot.artist.isBlank()) View.GONE else View.VISIBLE,
                )
            }

            views.setImageViewResource(
                R.id.widget_toggle,
                if (snapshot.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
            )
            views.setContentDescription(
                R.id.widget_toggle,
                context.getString(
                    if (snapshot.isPlaying) R.string.widget_pause else R.string.widget_play,
                ),
            )

            val isLarge = size.sizeClass == WidgetSizeClass.LARGE
            if (isLarge) {
                // Keep Play centered with equal-weight buttons by holding Like's slot invisible when unavailable.
                views.setViewVisibility(R.id.widget_like, if (snapshot.canLike) View.VISIBLE else View.INVISIBLE)
                views.setImageViewResource(
                    R.id.widget_like,
                    if (snapshot.isLiked) R.drawable.ic_widget_star_filled else R.drawable.ic_widget_star,
                )
                views.setContentDescription(
                    R.id.widget_like,
                    context.getString(if (snapshot.isLiked) R.string.remove_from_liked else R.string.like),
                )
                views.setInt(
                    R.id.widget_shuffle,
                    "setBackgroundResource",
                    if (snapshot.shuffleEnabled) R.drawable.widget_toggle_on else R.drawable.widget_transport_button,
                )
                views.setContentDescription(
                    R.id.widget_shuffle,
                    context.getString(if (snapshot.shuffleEnabled) R.string.shuffle_on else R.string.shuffle_off),
                )
            }

            val open = openPlayer(context)
            views.setOnClickPendingIntent(R.id.widget_root, open)

            if (snapshot.hasTrack) {
                views.setImageAlpha(R.id.widget_toggle, ALPHA_ENABLED)
                views.setImageAlpha(
                    R.id.widget_previous,
                    if (snapshot.hasPrevious) ALPHA_ENABLED else ALPHA_DISABLED,
                )
                views.setImageAlpha(
                    R.id.widget_next,
                    if (snapshot.hasNext) ALPHA_ENABLED else ALPHA_DISABLED,
                )
                views.setOnClickPendingIntent(
                    R.id.widget_toggle,
                    MediaWidgetActions.pendingIntent(context, MediaWidgetActions.ACTION_TOGGLE),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_previous,
                    MediaWidgetActions.pendingIntent(context, MediaWidgetActions.ACTION_PREVIOUS),
                )
                views.setOnClickPendingIntent(
                    R.id.widget_next,
                    MediaWidgetActions.pendingIntent(context, MediaWidgetActions.ACTION_NEXT),
                )
                if (isLarge) {
                    views.setImageAlpha(R.id.widget_like, ALPHA_ENABLED)
                    views.setImageAlpha(R.id.widget_shuffle, ALPHA_ENABLED)
                    views.setOnClickPendingIntent(
                        R.id.widget_like,
                        MediaWidgetActions.pendingIntent(context, MediaWidgetActions.ACTION_LIKE),
                    )
                    views.setOnClickPendingIntent(
                        R.id.widget_shuffle,
                        MediaWidgetActions.pendingIntent(context, MediaWidgetActions.ACTION_SHUFFLE),
                    )
                }
            } else {
                val buttons = if (isLarge) TRANSPORT_LARGE else TRANSPORT
                for (button in buttons) {
                    views.setImageAlpha(button, ALPHA_DISABLED)
                    views.setOnClickPendingIntent(button, open)
                }
            }
            return views
        }

        private fun RemoteViews.setImageAlpha(viewId: Int, alpha: Int) =
            setInt(viewId, "setImageAlpha", alpha)

        private fun openPlayer(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(PlayerDeepLink.EXTRA_OPEN_PLAYER, true)
            return PendingIntent.getActivity(
                context,
                REQUEST_OPEN_PLAYER,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun AppWidgetManager.push(id: Int, views: RemoteViews) {
            runCatching { updateAppWidget(id, views) }
        }

        // ---- measuring ----

        private class WidgetSize(
            val sizeClass: WidgetSizeClass,
            val shortCompact: Boolean,
            val widthPx: Int,
            val heightPx: Int,
            val bandPx: Int,
            val cornerRadiusPx: Float,
            val effectiveDensity: Float,
        )

        private fun measure(
            context: Context,
            manager: AppWidgetManager,
            id: Int,
            fallbackWidthDp: Int,
        ): WidgetSize {
            val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
            val landscape =
                context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val widthDp = options?.getInt(
                if (landscape) {
                    AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
                } else {
                    AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
                },
            )?.takeIf { it > 0 } ?: fallbackWidthDp
            val heightDp = options?.getInt(
                if (landscape) {
                    AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                } else {
                    AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                },
            )?.takeIf { it > 0 } ?: FALLBACK_HEIGHT_DP

            val sizeClass = sizeClassFor(widthDp, heightDp)
            val resources = context.resources
            val density = resources.displayMetrics.density
            if (sizeClass == WidgetSizeClass.PILL) {
                val rawWidth = (widthDp * density).roundToInt().coerceIn(1, MAX_PILL_WIDTH_PX)
                val rawHeight = resources.getDimensionPixelSize(R.dimen.widget_pill_height).coerceAtLeast(1)
                val scale = MediaWidgetArt.scaleForBinderBudget(
                    rawWidth,
                    rawHeight,
                    maxBytes = MediaWidgetArt.MAX_PILL_BODY_BYTES,
                )
                return WidgetSize(
                    sizeClass = WidgetSizeClass.PILL,
                    shortCompact = false,
                    widthPx = (rawWidth * scale).roundToInt().coerceAtLeast(1),
                    heightPx = (rawHeight * scale).roundToInt().coerceAtLeast(1),
                    bandPx = 0,
                    cornerRadiusPx = (rawHeight * scale) / 2f,
                    effectiveDensity = (density * scale).coerceAtLeast(1f),
                )
            }

            val shortCompact = sizeClass == WidgetSizeClass.COMPACT && heightDp < SHORT_COMPACT_MAX_HEIGHT_DP
            val rawWidth = (widthDp * density).roundToInt().coerceAtLeast(1)
            val rawHeight = (heightDp * density).roundToInt().coerceAtLeast(1)
            val longest = maxOf(rawWidth, rawHeight).toFloat()
            val edgeScale = if (longest > MAX_BITMAP_PX) MAX_BITMAP_PX / longest else 1f
            val budgetScale = MediaWidgetArt.scaleForBinderBudget(rawWidth, rawHeight)
            val scale = minOf(edgeScale, budgetScale)
            val band = resources.getDimensionPixelSize(
                when {
                    shortCompact -> R.dimen.widget_button_compact
                    sizeClass == WidgetSizeClass.COMPACT -> R.dimen.widget_band_compact
                    sizeClass == WidgetSizeClass.LARGE -> R.dimen.widget_band_large
                    else -> R.dimen.widget_band_wide
                },
            )
            return WidgetSize(
                sizeClass = sizeClass,
                shortCompact = shortCompact,
                widthPx = (rawWidth * scale).roundToInt().coerceAtLeast(1),
                heightPx = (rawHeight * scale).roundToInt().coerceAtLeast(1),
                bandPx = (band * scale).roundToInt().coerceAtLeast(1),
                cornerRadiusPx = resources.getDimension(R.dimen.widget_corner_radius) * scale,
                effectiveDensity = (density * scale).coerceAtLeast(1f),
            )
        }

        // ---- constants ----

        private class ProviderEntry(
            val provider: Class<out MediaWidget>,
            val fallbackWidthDp: Int,
            val skin: NowPlayingLayout,
        )

        private val PROVIDERS = listOf(
            ProviderEntry(MediaWidgetSquare::class.java, SQUARE_WIDTH_DP, NowPlayingLayout.DEFAULT),
            ProviderEntry(MediaWidgetWide::class.java, WIDE_WIDTH_DP, NowPlayingLayout.DEFAULT),
            ProviderEntry(MediaWidgetVinyl::class.java, WIDE_WIDTH_DP, NowPlayingLayout.VINYL),
            ProviderEntry(MediaWidgetPoster::class.java, WIDE_WIDTH_DP, NowPlayingLayout.POSTER),
            ProviderEntry(MediaWidgetTapeDeck::class.java, WIDE_WIDTH_DP, NowPlayingLayout.TAPE_DECK),
            ProviderEntry(MediaWidgetSpeaker::class.java, WIDE_WIDTH_DP, NowPlayingLayout.SPEAKER),
        )

        private val TRANSPORT =
            intArrayOf(R.id.widget_previous, R.id.widget_toggle, R.id.widget_next)

        private val TRANSPORT_LARGE =
            intArrayOf(R.id.widget_like, R.id.widget_previous, R.id.widget_toggle, R.id.widget_next, R.id.widget_shuffle)

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private val refreshLock = Any()
        private var refreshJob: Job? = null
        private val widgetGeneration = ConcurrentHashMap<Int, AtomicLong>()

        private const val RENDER_TIMEOUT_MS = 8_000L
        private const val BROADCAST_BUDGET_MS = 8_000L

        private val lastArt = ConcurrentHashMap<Int, Bitmap>()
        private val lastPillDisc = ConcurrentHashMap<Int, Bitmap>()
        private val lastPillBody = ConcurrentHashMap<Int, Bitmap>()

        internal fun trimMemory() {
            lastArt.clear()
            lastPillDisc.clear()
            lastPillBody.clear()
        }

        private const val MAX_BITMAP_PX = 1_200f
        private const val MAX_PILL_WIDTH_PX = 1_600

        private const val ALPHA_ENABLED = 255
        private const val ALPHA_DISABLED = 90

        private const val KEY_NO_ARTWORK = "no-artwork"

        private const val REQUEST_OPEN_PLAYER = 0
    }
}

private const val SQUARE_WIDTH_DP = 110
private const val WIDE_WIDTH_DP = 250
private const val FALLBACK_HEIGHT_DP = 110

/** The 2×2 entry in the picker. See `res/xml/widget_media_square.xml`. */
class MediaWidgetSquare : MediaWidget() {
    override val fallbackWidthDp = SQUARE_WIDTH_DP
}

/** The 4×2 entry in the picker. See `res/xml/widget_media_wide.xml`. */
class MediaWidgetWide : MediaWidget() {
    override val fallbackWidthDp = WIDE_WIDTH_DP
}

/** The Vinyl turntable skin entry (4×2 resizable across 4×1–4×4). See `res/xml/widget_media_vinyl.xml`. */
class MediaWidgetVinyl : MediaWidget() {
    override val fallbackWidthDp = WIDE_WIDTH_DP
    override val skin = NowPlayingLayout.VINYL
}

/** The Poster curved-rim skin entry (4×2 resizable across 4×1–4×4). See `res/xml/widget_media_poster.xml`. */
class MediaWidgetPoster : MediaWidget() {
    override val fallbackWidthDp = WIDE_WIDTH_DP
    override val skin = NowPlayingLayout.POSTER
}

/** The open Reel-to-Reel Tape Deck skin entry (4×2 resizable across 4×1–4×4). See `res/xml/widget_media_tapedeck.xml`. */
class MediaWidgetTapeDeck : MediaWidget() {
    override val fallbackWidthDp = WIDE_WIDTH_DP
    override val skin = NowPlayingLayout.TAPE_DECK
}

/** The circular Hi-Fi Speaker driver skin entry (4×2 resizable across 4×1–4×4). See `res/xml/widget_media_speaker.xml`. */
class MediaWidgetSpeaker : MediaWidget() {
    override val fallbackWidthDp = WIDE_WIDTH_DP
    override val skin = NowPlayingLayout.SPEAKER
}
