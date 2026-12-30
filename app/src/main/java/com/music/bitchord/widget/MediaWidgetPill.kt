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
import android.view.View
import android.widget.RemoteViews
import com.music.bitchord.MainActivity
import com.music.bitchord.R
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

/**
 * The 4×1 widget: a capsule with the cover in a circle, the track, and Like /
 * previous / play / next / Shuffle.
 */
class MediaWidgetPill : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        renderAsync(context, ids)
    }

    /** A resize changes the capsule's width, and its body is drawn to size. */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        newOptions: Bundle?,
    ) {
        renderAsync(context, intArrayOf(id))
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) {
            lastBody.remove(id)
            widgetGeneration.remove(id)
        }
    }

    private fun renderAsync(context: Context, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                render(app, ids)
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    companion object {

        /** Redraws every placed 4×1 widget. Called from [MediaWidget.refresh]. */
        internal fun refresh(context: Context) {
            val app = context.applicationContext
            synchronized(refreshLock) {
                refreshJob?.cancel()
                refreshJob = scope.launch {
                    val manager = runCatching { AppWidgetManager.getInstance(app) }.getOrNull() ?: return@launch
                    val ids = runCatching {
                        manager.getAppWidgetIds(ComponentName(app, MediaWidgetPill::class.java))
                    }.getOrNull()
                    if (ids == null || ids.isEmpty()) return@launch
                    render(app, ids)
                }
            }
        }

        private suspend fun render(context: Context, ids: IntArray) {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
            // Reserve per-widget generation tickets BEFORE reading the snapshot so a slower
            // earlier job can never claim a newer generation while holding stale state.
            val tickets = ids.map { id ->
                val counter = widgetGeneration.computeIfAbsent(id) { AtomicLong(0L) }
                Triple(id, counter, counter.incrementAndGet())
            }
            val snapshot = MediaWidgetSnapshot.load(context)
            val visual = WidgetVisualSnapshot.load(context)
            val key = snapshot.artworkUrl
            val artKey = key ?: KEY_NO_ARTWORK
            val resources = context.resources
            val isRtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val density = resources.displayMetrics.density
            val rawDiscPx = resources.getDimensionPixelSize(R.dimen.widget_pill_art).coerceAtLeast(1)
            val discScale = MediaWidgetArt.scaleForBinderBudget(
                rawDiscPx,
                rawDiscPx,
                maxBytes = MediaWidgetArt.MAX_PILL_DISC_BYTES,
            )
            val discPx = (rawDiscPx * discScale).roundToInt().coerceAtLeast(1)
            val discDensity = (density * discScale).coerceAtLeast(1f)
            val rawHeightPx = resources.getDimensionPixelSize(R.dimen.widget_pill_height)
            val activeSkin = visual.playerLayout
            val hideBadge = WidgetSkinCanvas.usesFullBleedPillArt(activeSkin)
            val discSpec = if (hideBadge) null else visual.toSpec(
                skin = activeSkin,
                form = WidgetSkinForm.PILL_BADGE,
                widthPx = discPx,
                heightPx = discPx,
                bandPx = 0,
                density = discDensity,
                isPlaying = snapshot.isPlaying,
                isRtl = isRtl,
            )
            for ((id, genCounter, generation) in tickets) {
                if (genCounter.get() != generation) continue
                val rawWidthPx = widthPx(context, manager, id)
                val bodyScale = MediaWidgetArt.scaleForBinderBudget(
                    rawWidthPx,
                    rawHeightPx,
                    maxBytes = MediaWidgetArt.MAX_PILL_BODY_BYTES,
                )
                val widthPx = (rawWidthPx * bodyScale).roundToInt().coerceAtLeast(1)
                val heightPx = (rawHeightPx * bodyScale).roundToInt().coerceAtLeast(1)
                val effectiveDensity = (density * bodyScale).coerceAtLeast(1f)
                val bodySpec = visual.toSpec(
                    skin = activeSkin,
                    form = WidgetSkinForm.PILL_BODY,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    bandPx = 0,
                    density = effectiveDensity,
                    isPlaying = snapshot.isPlaying,
                    isRtl = isRtl,
                )
                val cachedDisc = discSpec?.let { MediaWidgetArt.peekCircle(artKey, it) }
                val cachedBody = key?.let { MediaWidgetArt.peekPill(it, bodySpec) }
                if ((!hideBadge && cachedDisc == null) || cachedBody == null) {
                    var stale = false
                    synchronized(genCounter) {
                        if (genCounter.get() != generation) {
                            stale = true
                        } else {
                            manager.push(
                                id,
                                buildViews(
                                    context,
                                    snapshot,
                                    if (hideBadge) null else (cachedDisc ?: lastDisc),
                                    cachedBody ?: lastBody[id],
                                    hideBadge = hideBadge,
                                ),
                            )
                        }
                    }
                    if (stale) continue
                }
                val drawn = withTimeoutOrNull(RENDER_TIMEOUT_MS) {
                    val disc = if (hideBadge) {
                        null
                    } else {
                        cachedDisc ?: MediaWidgetArt.circle(
                            context = context,
                            artworkUrl = snapshot.artworkUrl,
                            sizePx = discPx,
                            key = key,
                            skin = activeSkin,
                            isPlaying = snapshot.isPlaying,
                            isRtl = isRtl,
                            visual = visual,
                            density = discDensity,
                        )
                    }
                    val body = cachedBody ?: MediaWidgetArt.pill(
                        context = context,
                        artworkUrl = snapshot.artworkUrl,
                        widthPx = widthPx,
                        heightPx = heightPx,
                        key = key,
                        skin = activeSkin,
                        isPlaying = snapshot.isPlaying,
                        isRtl = isRtl,
                        visual = visual,
                        density = effectiveDensity,
                    )
                    disc to body
                } ?: continue
                synchronized(genCounter) {
                    if (genCounter.get() == generation) {
                        val (disc, body) = drawn
                        if (!hideBadge) lastDisc = disc
                        lastBody[id] = body
                        manager.push(id, buildViews(context, snapshot, disc, body, hideBadge = hideBadge))
                    }
                }
            }
        }

        private fun widthPx(context: Context, manager: AppWidgetManager, id: Int): Int {
            val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
            val landscape =
                context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val widthDp = options?.getInt(
                if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,
            )?.takeIf { it > 0 } ?: FALLBACK_WIDTH_DP
            return (widthDp * context.resources.displayMetrics.density).roundToInt().coerceIn(1, MAX_WIDTH_PX)
        }

        /**
         * Builds the 4×1 pill [RemoteViews], shared by [MediaWidgetPill] and any [MediaWidget]
         * skin provider resized vertically down to 1 row (`WidgetSizeClass.PILL`).
         */
        internal fun buildViews(
            context: Context,
            snapshot: MediaWidgetSnapshot,
            disc: Bitmap?,
            body: Bitmap?,
            hideBadge: Boolean = false,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_media_pill)
            views.setViewVisibility(R.id.widget_art, if (hideBadge) View.INVISIBLE else View.VISIBLE)
            if (!hideBadge) {
                disc?.let { views.setImageViewBitmap(R.id.widget_art, it) }
            }
            body?.let {
                views.setImageViewBitmap(R.id.widget_pill_bg, it)
                views.setInt(R.id.widget_pill_bg, "setBackgroundResource", 0)
            }

            views.setTextViewText(
                R.id.widget_title,
                when {
                    !snapshot.hasTrack -> context.getString(R.string.widget_nothing_played)
                    snapshot.artist.isBlank() -> snapshot.title
                    else -> "${snapshot.title} - ${snapshot.artist}"
                },
            )

            views.setImageViewResource(
                R.id.widget_toggle,
                if (snapshot.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
            )
            views.setContentDescription(
                R.id.widget_toggle,
                context.getString(if (snapshot.isPlaying) R.string.widget_pause else R.string.widget_play),
            )
            views.setViewVisibility(R.id.widget_like, if (snapshot.canLike) View.VISIBLE else View.GONE)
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

            val open = openPlayer(context)
            views.setOnClickPendingIntent(R.id.widget_pill, open)

            if (snapshot.hasTrack) {
                views.setImageAlpha(R.id.widget_toggle, ALPHA_ENABLED)
                views.setImageAlpha(R.id.widget_like, ALPHA_ENABLED)
                views.setImageAlpha(R.id.widget_shuffle, ALPHA_ENABLED)
                views.setImageAlpha(
                    R.id.widget_previous,
                    if (snapshot.hasPrevious) ALPHA_ENABLED else ALPHA_DISABLED,
                )
                views.setImageAlpha(
                    R.id.widget_next,
                    if (snapshot.hasNext) ALPHA_ENABLED else ALPHA_DISABLED,
                )
                for ((button, action) in ACTIONS) {
                    views.setOnClickPendingIntent(button, MediaWidgetActions.pendingIntent(context, action))
                }
            } else {
                for ((button, _) in ACTIONS) {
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

        private val ACTIONS = listOf(
            R.id.widget_like to MediaWidgetActions.ACTION_LIKE,
            R.id.widget_previous to MediaWidgetActions.ACTION_PREVIOUS,
            R.id.widget_toggle to MediaWidgetActions.ACTION_TOGGLE,
            R.id.widget_next to MediaWidgetActions.ACTION_NEXT,
            R.id.widget_shuffle to MediaWidgetActions.ACTION_SHUFFLE,
        )

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private val refreshLock = Any()
        private var refreshJob: Job? = null
        private val widgetGeneration = ConcurrentHashMap<Int, AtomicLong>()

        @Volatile
        private var lastDisc: Bitmap? = null

        private val lastBody = ConcurrentHashMap<Int, Bitmap>()

        internal fun trimMemory() {
            lastDisc = null
            lastBody.clear()
        }

        private const val FALLBACK_WIDTH_DP = 250
        private const val MAX_WIDTH_PX = 1_600
        private const val RENDER_TIMEOUT_MS = 8_000L
        private const val ALPHA_ENABLED = 255
        private const val ALPHA_DISABLED = 90
        private const val REQUEST_OPEN_PLAYER = 0
        private const val KEY_NO_ARTWORK = "no-artwork"
    }
}
