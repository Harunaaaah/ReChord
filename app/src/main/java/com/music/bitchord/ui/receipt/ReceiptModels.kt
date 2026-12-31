package com.music.bitchord.ui.receipt

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.data.stats.ReplaySummary
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.output.AudioRouting
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** What a receipt is built from: either a Replay stats summary or a Playlist. */
sealed interface ReceiptSource {
    val holder: String

    data class Replay(
        val summary: ReplaySummary,
        override val holder: String,
    ) : ReceiptSource

    data class Playlist(
        val title: String,
        val subtitle: String,
        val songs: List<Song>,
        override val holder: String,
    ) : ReceiptSource
}

enum class ReceiptTheme {
    CLASSIC,
    VINTAGE,
}

enum class ReceiptFormat {
    STANDALONE,
    STORY_9_16,
}

enum class ReplayReceiptKind {
    TRACKS,
    ARTISTS,
    ALBUMS,
}

enum class ReplayReceiptMetric {
    LISTEN_TIME,
    PLAYS,
}

/** Period options available inside Receiptify's Replay mode (including Today). */
enum class ReceiptReplayPeriod(val replayPeriod: ReplayPeriod?) {
    TODAY(null),
    THIS_WEEK(ReplayPeriod.THIS_WEEK),
    THIS_MONTH(ReplayPeriod.THIS_MONTH),
    THIS_YEAR(ReplayPeriod.THIS_YEAR),
    ALL_TIME(ReplayPeriod.ALL_TIME),
    ;

    companion object {
        fun from(period: ReplayPeriod): ReceiptReplayPeriod = when (period) {
            ReplayPeriod.THIS_WEEK -> THIS_WEEK
            ReplayPeriod.THIS_MONTH -> THIS_MONTH
            ReplayPeriod.THIS_YEAR -> THIS_YEAR
            ReplayPeriod.ALL_TIME -> ALL_TIME
        }
    }
}

data class ReceiptRow(
    val index: Int,
    val title: String,
    val subtitle: String?,
    val amount: String,
)

data class ReceiptData(
    val headerTitle: String,
    val subtitle: String,
    val orderNumber: String,
    val dateText: String,
    val rows: List<ReceiptRow>,
    val totalItems: Int,
    val omittedCount: Int,
    val totalLabel: String,
    val totalAmount: String,
    val dacLabel: String?,
    val cardholder: String,
    val authCode: String,
    val barcodeSeed: String,
    val fileSlug: String,
)

internal const val REPLAY_RECEIPT_LIMIT = 10
internal const val PLAYLIST_RECEIPT_LIMIT = 20

private const val SYSTEM_DEFAULT_DEVICE = "System default"
private val RECEIPT_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", Locale.US)

/**
 * Resolves the active DAC / audio output label for the receipt.
 *
 * Priority:
 * 1. User's explicit override (when non-blank)
 * 2. Live [AudioOutputStatus.Snapshot.deviceName] (when playback has published a non-default device)
 * 3. Connected external output from [AudioRouting.outputs] (USB DAC first, then active/wired/BT)
 *    so a plugged-in DAC is detected immediately even before playback starts.
 */
fun resolveCurrentDacLabel(
    snapshot: AudioOutputStatus.Snapshot,
    connectedOutputs: List<AudioRouting.Device>,
    customOverride: String?,
    showDac: Boolean,
): String? {
    if (!showDac) return null
    val custom = customOverride?.trim().orEmpty()
    if (custom.isNotEmpty()) return custom

    val live = snapshot.deviceName.trim()
    if (live.isNotEmpty() && !live.equals(SYSTEM_DEFAULT_DEVICE, ignoreCase = true)) {
        return live
    }

    val usb = connectedOutputs.firstOrNull { it.kind == AudioRouting.Kind.USB }
    if (usb != null && usb.name.isNotBlank()) return usb.name.trim()

    val active = connectedOutputs.firstOrNull { it.isActive }
    if (active != null && active.name.isNotBlank()) return active.name.trim()

    val fallback = connectedOutputs.firstOrNull { it.name.isNotBlank() }
    return fallback?.name?.trim()
}

/** Parses "3:42" or "1:05:10" into total seconds, or null if blank/invalid. */
fun parseDurationSeconds(text: String?): Long? {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val parts = raw.split(":")
    if (parts.size !in 2..3) return null
    val nums = parts.map { it.toLongOrNull() ?: return null }
    if (nums.any { it < 0L }) return null
    return when (nums.size) {
        2 -> nums[0] * 60L + nums[1]
        3 -> nums[0] * 3600L + nums[1] * 60L + nums[2]
        else -> null
    }
}

fun formatDurationSeconds(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val seconds = safe % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatListenTime(ms: Long): String {
    val totalMinutes = (ms.coerceAtLeast(0L) / 60_000L)
    if (totalMinutes < 1L) {
        val secs = (ms.coerceAtLeast(0L) / 1000L).coerceAtLeast(1L)
        return "${secs}s"
    }
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours > 0L && mins > 0L -> "${hours}h ${mins}m"
        hours > 0L -> "${hours}h"
        else -> "${mins}m"
    }
}

fun buildReplayReceipt(
    summary: ReplaySummary,
    holder: String,
    kind: ReplayReceiptKind,
    metric: ReplayReceiptMetric,
    dacLabel: String?,
    limit: Int = REPLAY_RECEIPT_LIMIT,
    today: LocalDate = LocalDate.now(),
): ReceiptData {
    val safeLimit = limit.coerceAtLeast(1)
    val rows: List<ReceiptRow>
    val totalItems: Int
    val totalAmount: String
    val kindLabel: String

    when (kind) {
        ReplayReceiptKind.TRACKS -> {
            kindLabel = "TOP TRACKS"
            val ordered = when (metric) {
                ReplayReceiptMetric.LISTEN_TIME -> summary.songs
                ReplayReceiptMetric.PLAYS -> summary.songs.sortedWith(
                    compareByDescending<com.music.bitchord.data.stats.RankedSong> { it.plays }
                        .thenByDescending { it.ms },
                )
            }
            totalItems = ordered.size.coerceAtMost(safeLimit)
            val top = ordered.take(safeLimit)
            rows = top.mapIndexed { idx, item ->
                ReceiptRow(
                    index = idx + 1,
                    title = item.song.title.ifBlank { "Untitled" },
                    subtitle = item.song.artist.takeIf { it.isNotBlank() },
                    amount = formatReplayAmount(item.ms, item.plays, metric),
                )
            }
            totalAmount = when (metric) {
                ReplayReceiptMetric.LISTEN_TIME -> formatListenTime(top.sumOf { it.ms })
                ReplayReceiptMetric.PLAYS -> "${top.sumOf { it.plays }}x"
            }
        }
        ReplayReceiptKind.ARTISTS -> {
            kindLabel = "TOP ARTISTS"
            val ordered = when (metric) {
                ReplayReceiptMetric.LISTEN_TIME -> summary.artists
                ReplayReceiptMetric.PLAYS -> summary.artists.sortedWith(
                    compareByDescending<com.music.bitchord.data.stats.RankedEntry> { it.plays }
                        .thenByDescending { it.ms },
                )
            }
            totalItems = ordered.size.coerceAtMost(safeLimit)
            val top = ordered.take(safeLimit)
            rows = top.mapIndexed { idx, item ->
                ReceiptRow(
                    index = idx + 1,
                    title = item.title.ifBlank { "Unknown Artist" },
                    subtitle = null,
                    amount = formatReplayAmount(item.ms, item.plays, metric),
                )
            }
            totalAmount = when (metric) {
                ReplayReceiptMetric.LISTEN_TIME -> formatListenTime(top.sumOf { it.ms })
                ReplayReceiptMetric.PLAYS -> "${top.sumOf { it.plays }}x"
            }
        }
        ReplayReceiptKind.ALBUMS -> {
            kindLabel = "TOP ALBUMS"
            val ordered = when (metric) {
                ReplayReceiptMetric.LISTEN_TIME -> summary.albums
                ReplayReceiptMetric.PLAYS -> summary.albums.sortedWith(
                    compareByDescending<com.music.bitchord.data.stats.RankedEntry> { it.plays }
                        .thenByDescending { it.ms },
                )
            }
            totalItems = ordered.size.coerceAtMost(safeLimit)
            val top = ordered.take(safeLimit)
            rows = top.mapIndexed { idx, item ->
                ReceiptRow(
                    index = idx + 1,
                    title = item.title.ifBlank { "Unknown Album" },
                    subtitle = item.subtitle?.takeIf { it.isNotBlank() },
                    amount = formatReplayAmount(item.ms, item.plays, metric),
                )
            }
            totalAmount = when (metric) {
                ReplayReceiptMetric.LISTEN_TIME -> formatListenTime(top.sumOf { it.ms })
                ReplayReceiptMetric.PLAYS -> "${top.sumOf { it.plays }}x"
            }
        }
    }

    val seed = "REPLAY|${summary.period.name}|${kind.name}|${summary.label}|${summary.totalMs}"
    val orderNum = String.format(Locale.US, "%04d", (abs(seed.hashCode()) % 9000) + 1000)
    return ReceiptData(
        headerTitle = "RECHORD RECEIPT",
        subtitle = "${summary.label.uppercase(Locale.US)} · $kindLabel",
        orderNumber = orderNum,
        dateText = today.format(RECEIPT_DATE_FORMAT).uppercase(Locale.US),
        rows = rows,
        totalItems = totalItems,
        omittedCount = 0,
        totalLabel = when (metric) {
            ReplayReceiptMetric.LISTEN_TIME -> "TOTAL TIME"
            ReplayReceiptMetric.PLAYS -> "TOTAL PLAYS"
        },
        totalAmount = totalAmount,
        dacLabel = dacLabel?.takeIf { it.isNotBlank() },
        cardholder = holder.trim().ifBlank { "RECHORD LISTENER" }.uppercase(Locale.US),
        authCode = "RECHORD-HI-RES",
        barcodeSeed = seed,
        fileSlug = sanitizeFileSlug("replay-${summary.label}"),
    )
}

fun buildPlaylistReceipt(
    title: String,
    subtitle: String,
    songs: List<Song>,
    holder: String,
    dacLabel: String?,
    today: LocalDate = LocalDate.now(),
): ReceiptData {
    val shown = songs.take(PLAYLIST_RECEIPT_LIMIT)
    val omitted = (songs.size - shown.size).coerceAtLeast(0)
    val rows = shown.mapIndexed { idx, song ->
        val secs = parseDurationSeconds(song.durationText)
        val amount = secs?.let(::formatDurationSeconds) ?: "--:--"
        ReceiptRow(
            index = idx + 1,
            title = song.title.ifBlank { "Untitled" },
            subtitle = song.artist.takeIf { it.isNotBlank() },
            amount = amount,
        )
    }
    val totalSeconds = songs.mapNotNull { parseDurationSeconds(it.durationText) }.sum()
    val totalAmount = if (totalSeconds > 0L) formatDurationSeconds(totalSeconds) else "--:--"

    val cleanTitle = title.trim().ifBlank { "PLAYLIST" }
    val seed = "PLAYLIST|$cleanTitle|${songs.size}|$totalSeconds"
    val orderNum = String.format(Locale.US, "%04d", (abs(seed.hashCode()) % 9000) + 1000)
    val displaySubtitle = buildString {
        append(cleanTitle.uppercase(Locale.US))
        val sub = subtitle.trim()
        if (sub.isNotEmpty() && !sub.equals(cleanTitle, ignoreCase = true)) {
            append(" · ")
            append(sub.uppercase(Locale.US))
        }
    }
    return ReceiptData(
        headerTitle = "RECHORD RECEIPT",
        subtitle = displaySubtitle,
        orderNumber = orderNum,
        dateText = today.format(RECEIPT_DATE_FORMAT).uppercase(Locale.US),
        rows = rows,
        totalItems = songs.size,
        omittedCount = omitted,
        totalLabel = "TOTAL RUNTIME",
        totalAmount = totalAmount,
        dacLabel = dacLabel?.takeIf { it.isNotBlank() },
        cardholder = holder.trim().ifBlank { "RECHORD LISTENER" }.uppercase(Locale.US),
        authCode = "RECHORD-PLAYLIST",
        barcodeSeed = seed,
        fileSlug = sanitizeFileSlug(cleanTitle),
    )
}

/** Strips path-unsafe characters (`/` `:`, etc.) before passing to MediaStore DISPLAY_NAME. */
internal fun sanitizeFileSlug(raw: String): String = raw
    .lowercase(Locale.ROOT)
    .replace(Regex("[^a-z0-9]+"), "-")
    .trim('-')
    .take(48)
    .ifBlank { "receipt" }

private fun formatReplayAmount(ms: Long, plays: Int, metric: ReplayReceiptMetric): String =
    when (metric) {
        ReplayReceiptMetric.LISTEN_TIME -> formatListenTime(ms)
        ReplayReceiptMetric.PLAYS -> "${plays}x"
    }

/** Minimal crisp thermal-receipt icon used in Replay and Playlist menus. */
internal val ReceiptIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ReceiptIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // Outer receipt with serrated bottom edge
            moveTo(5.5f, 3.5f)
            lineTo(18.5f, 3.5f)
            curveTo(19.05f, 3.5f, 19.5f, 3.95f, 19.5f, 4.5f)
            lineTo(19.5f, 20.5f)
            lineTo(17f, 18.8f)
            lineTo(14.5f, 20.5f)
            lineTo(12f, 18.8f)
            lineTo(9.5f, 20.5f)
            lineTo(7f, 18.8f)
            lineTo(4.5f, 20.5f)
            lineTo(4.5f, 4.5f)
            curveTo(4.5f, 3.95f, 4.95f, 3.5f, 5.5f, 3.5f)
            close()
            // Three receipt text lines
            moveTo(8f, 8.5f)
            lineTo(16f, 8.5f)
            moveTo(8f, 12f)
            lineTo(16f, 12f)
            moveTo(8f, 15.5f)
            lineTo(13f, 15.5f)
        }
    }.build()
}
