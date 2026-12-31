package com.music.bitchord.data.settings

import com.music.bitchord.data.jellyfin.updateFromUrl
import com.music.bitchord.data.subsonic.updateFromUrl as updateSubsonicFromUrl
import com.music.bitchord.data.webdav.update
import com.music.bitchord.ui.components.VideoThumbnails
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.media3.common.Player
import com.music.bitchord.BuildConfig
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.data.local.FavoriteLocalArtist
import com.music.bitchord.data.SecureDns
import com.music.bitchord.data.SecureDnsMode
import com.music.bitchord.data.local.parseFavoriteLocalArtists
import com.music.bitchord.data.local.serializeFavoriteLocalArtists
import com.music.bitchord.data.local.toggleFavoriteLocalArtistList
import com.music.bitchord.data.scrobbling.ScrobbleRetry
import com.music.bitchord.data.canvas.SpotifyToken
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.download.DownloadPathTemplate
import com.music.bitchord.playback.AutoMixVisualFeed
import com.music.bitchord.playback.EqLayout
import com.music.bitchord.playback.EqualizerPreset
import com.music.bitchord.ui.player.automix.AutoMixArtworkPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File


/**
 * Whether a stream started under this ceiling may be served by [kind].
 *
 * Asked per stream rather than written into
 * [SourceConfig.enabled][com.music.bitchord.data.sources.SourceConfig.enabled],
 * which is what this used to do — an `applyQualityPreset` call flipped the
 * module and JioSaavn switches the moment a rung was picked. Two things
 * were wrong with that and both were reported together: picking a rung for
 * *mobile data* turned the sources off while sitting on Wi-Fi, and nothing
 * turned them back on when the connection changed, so a Wi-Fi ceiling of
 * Lossless still had no lossless source to reach. A ceiling is a property
 * of the connection in force; the switches on the Sources screen are the
 * user's standing choice. Storing the first in the second lost the second.
 *
 * [SourceKind.YOUTUBE] is permitted on every rung: it is what [maxKbps]
 * caps, and it is the only source that can answer at all when the ones
 * above it are skipped.
 */
fun AudioQuality.permits(kind: SourceKind): Boolean = when (this) {
    AudioQuality.LOSSLESS -> true
    // No lossless answer is wanted here, and a source that can serve one is
    // the slow half of the list: an addon fronting several catalogues walks
    // all of them before it answers, which is seconds spent to land on a
    // transcode JioSaavn already has at 320.
    AudioQuality.HIGH -> !kind.canServeLossless
    AudioQuality.MEDIUM, AudioQuality.LOW -> kind == SourceKind.YOUTUBE
}

enum class DownloadSaveMode {
    MUSIC,
    CUSTOM,
    PRIVATE,
}

/**
 * PCM format requested from Media3's AudioTrack sink.
 *
 * FLOAT_32 is not a cosmetic "hi-res" switch: it makes Media3 convert
 * high-resolution integer PCM to IEEE-754 float and configure AudioTrack for
 * PCM_FLOAT. Android may still route/resample it according to the selected
 * output device, which is why the player exposes the negotiated format.
 */
enum class OutputPcmMode(val label: String) {
    AUTO("Auto"),
    PCM_16("16-bit PCM"),
    FLOAT_32("32-bit float"),
}

/**
 * Which exclusive output, if any, a track is sent to unchanged. Declared in
 * the order the settings picker lists them; persisted by name, so the order
 * can change freely.
 *
 * Bit-perfect output bypasses the equalizer, loudness normalization,
 * crossfade, Automix, playback speed and software volume: any of them would
 * change the samples. Volume belongs to the DAC.
 *
 * See [com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput].
 */
/** Preferred output driver for wired headphone / DAP built-in jacks. */
enum class WiredHiResDriver {
    /** Automatically uses AAudio Exclusive or Direct PCM when supported. */
    AUTO,

    /** Android 10+: skips AAudio Exclusive and opens Direct PCM directly (LG Quad DAC / FiiO DAPs). */
    DIRECT_PCM,

    /** Skips exclusive/direct and uses standard AudioTrack with full 32-bit float precision. */
    STANDARD_AUDIO_TRACK,
}

/** How ReChord classifies the device's built-in audio output when no explicit wired jack is listed. */
enum class BuiltInDacMode {
    /** Automatically detects known speakerless DAPs and standalone built-in DAC buses. */
    AUTO,

    /** Treats the built-in output as a wired headphone jack (for DAPs whose jack reports as Phone Speaker). */
    BUILT_IN_DAC,

    /** Always treats the built-in output as a regular speaker when no headphones are plugged in. */
    PHONE_SPEAKER,
}

/** How DSF/DFF/DST DSD tracks are delivered when a Direct USB DAC is active. */
enum class UsbDsdMode {
    /** Uses Native DSD when the DAC advertises a matching native DSD alternate; else safe 176.4 kHz PCM. */
    AUTO,

    /** Requests Native DSD; falls back to 176.4 kHz PCM if the DAC rejects the rate. */
    NATIVE,

    /** Uses DSD over PCM (DoP) for DACs known to decode DoP markers; falls back to PCM if unsupported. */
    DOP,

    /** Always decimates DSD to 176.4 kHz PCM. */
    PCM,
}

/** Which ALSA quirk rules usbdac may apply on Direct USB DACs. */
enum class UsbCompatibilityMode {
    /** Safe built-in rules plus proven ALSA delay and UAC1 rate-readback flags. */
    STANDARD,

    /** Enables all 222 source-backed ALSA quirk rows and legacy native DSD layouts. */
    EXTENDED,
}

/** USB isochronous transfer queue profile for Direct USB DACs. */
enum class UsbBufferProfile {
    /** 30 ms bus queue, 15 transfers: about the most a DAC can have in flight. */
    BALANCED,

    /** Shorter 8 ms bus queue for faster seek/pause response. */
    LOW_LATENCY,

    /** Fewer, larger transfers (7x4 ms) for lower CPU wakeups and battery use. */
    LOW_CPU,
}

enum class BitPerfectMode {
    OFF,

    /**
     * BitChord's own USB Audio Class driver on libusb: any Android version,
     * volume set on the DAC itself. Requires USB permission.
     */
    USB_DIRECT,

    /** An AAudio exclusive stream to a built-in DAC, for digital audio players. */
    DAP_EXCLUSIVE,

    /** Android 14's bit-perfect mixer for a USB DAC. */
    USB_ANDROID,
}

/**
 * What to keep when a track is saved to the device.
 *
 * Deliberately not [AudioQuality]. That enum budgets a *stream*, and is priced
 * per hour because the same bytes are spent again on every replay. A download is
 * the opposite trade — paid for once, kept, played from disk forever after — so
 * the figure that decides it is what one track costs, and the rung worth
 * defaulting to is the top one rather than the cheap one.
 *
 * The rungs themselves differ too. On the YouTube fallback path a download is
 * Opus-in-WebM (see
 * [StreamResolver.resolveForDownload][com.music.bitchord.data.innertube.StreamResolver.resolveForDownload]),
 * while configured sources can supply their own AAC or lossless copy. And
 * [LOSSLESS] has no streaming counterpart at all: it is the only rung that lets
 * a configured source's bit-exact file end up as a file on disk.
 */
enum class DownloadQuality(
    /** Ceiling for the YouTube Opus ladder. [Int.MAX_VALUE] means "whichever rung is best". */
    val maxKbps: Int,
    val label: String,
    val detail: String,
    /** Roughly what one four-minute track costs at this rung, sans unit context. */
    val perTrack: String,
    /** Whether a source's bit-exact file is worth keeping, or a transcode will do. */
    val keepsLossless: Boolean,
) {
    STANDARD(128, "Standard", "~128 kbps · smallest download", "~4 MB", false),
    HIGH(Int.MAX_VALUE, "High", "Best lossy (up to 320 kbps sources, 256 kbps YouTube Premium)", "~8 MB", false),
    LOSSLESS(
        Int.MAX_VALUE,
        "Lossless",
        "Bit-exact FLAC if a source has it, best lossy copy if not",
        "~35 MB",
        true,
    ),
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark"), AMOLED("AMOLED")
}

/** Whether ReChord holds the screen awake beyond Android's normal display timeout. */
enum class KeepScreenOnMode {
    OFF, NOW_PLAYING, ALWAYS
}

/**
 * How the app's type is set. [DEFAULT] is SF Pro Display with Apple Music
 * weights, each weight one cut lighter and spaced to Apple Music's own
 * screens; [LEGACY] is the original heavier SF Pro Display cut, every weight
 * its own and spaced tight; [SIGLO] is the separate Siglo typeface.
 */
enum class AppFont { DEFAULT, LEGACY, SIGLO }

/**
 * Which of the equaliser's two tabs is driving the sound.
 *
 * One at a time rather than both at once: they are two ways of describing the
 * same curve, and summing them would mean a tone pad sitting at dead centre
 * still quietly altering whatever the sliders said.
 */
enum class EqualizerMode {
    /** The tone pad: tilt, contour, and how wide each is. */
    DYNAMIC,

    /** Twelve sliders and a preset list. */
    MANUAL,

    /** Imported parametric EQ profile (AutoEQ / Equalizer APO / Poweramp). */
    PARAMETRIC,
}

/** Stable persisted ordering for each on-device music library. */
enum class LocalMusicSort {
    TITLE_ASC,
    TITLE_DESC,
    DATE_ADDED,
    DATE_ADDED_OLDEST,
    DATE_MODIFIED,
    DATE_MODIFIED_OLDEST,
    ARTIST_ASC,
    ARTIST_DESC,
    ALBUM_ASC,
    ALBUM_DESC,
    GENRE_ASC,
    GENRE_DESC,
    YEAR_DESC,
    YEAR_ASC,
    DURATION_DESC,
    DURATION_ASC,
    FILENAME_ASC,
    FILENAME_DESC,
    FOLDER_PATH_ASC,
    FOLDER_PATH_DESC,
    FILE_SIZE_DESC,
    FILE_SIZE_ASC,
    SAMPLE_RATE_DESC,
    SAMPLE_RATE_ASC,
    TRACK_NUMBER_ASC,
    TRACK_NUMBER_DESC,
    TRACK_COUNT_DESC,
    TRACK_COUNT_ASC,
}

/** How leading articles ("The", "A", "An") are handled when sorting Local Music alphabetically. */
enum class LocalIgnoreArticles {
    OFF,
    THE,
    THE_A_AN,
}

/** Whether Local Music uses the A–Z letter index rail or a continuous fast scroll bar. */
enum class LibraryScrollStyle {
    ALPHABET,
    SCROLL_BAR,
}

/** Whether Local Music's root view shows the 2-column category menu or classic horizontal tab pills. */
enum class LocalMusicLayout {
    HUB,
    TABS,
}

/** ReplayGain normalization strategy for local files carrying RG tags (bypassed during Bit-Perfect output). */
enum class ReplayGainMode {
    OFF,
    TRACK,
    ALBUM,
    SMART,
}

/** Whether Local Music has been configured and how it scans storage. */
enum class LocalMusicScanMode {
    NOT_CONFIGURED,
    ALL_FOLDERS,
    SPECIFIC_FOLDERS,
}

/** Whether direct legacy/external filesystem scanning runs alongside MediaStore and SAF. */
enum class LocalLegacyScanMode {
    AUTO,
    ENABLED,
    DISABLED,
}

/** Top-level app experience mode: combined online + local or strictly local-only. */
enum class AppMode {
    ONLINE_AND_LOCAL,
    LOCAL_ONLY,
}

/** One user-selected or excluded folder for Local Music scanning. */
@Serializable
data class LocalScanFolder(
    /** SAF tree URI string when [isTreeUri] is true, or canonical absolute path otherwise. */
    val id: String,
    val isTreeUri: Boolean,
    val label: String,
    val includeSubfolders: Boolean = true,
)

/** App-only metadata override for split `.cue` tracks or explicit read-only fallbacks. */
@Serializable
data class LocalTagOverride(
    val title: String? = null,
    val artist: String? = null,
    val albumName: String? = null,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val genre: String? = null,
    val year: Int? = null,
    val customArtworkPath: String? = null,
    val preferEmbeddedCover: Boolean = false,
    /** Explicit field names cleared by the user so optional tags never snap back on rescan. */
    val clearedFields: Set<String> = emptySet(),
) {
    companion object {
        const val FIELD_ALBUM = "album"
        const val FIELD_ALBUM_ARTIST = "albumArtist"
        const val FIELD_TRACK_NUMBER = "trackNumber"
        const val FIELD_DISC_NUMBER = "discNumber"
        const val FIELD_GENRE = "genre"
        const val FIELD_YEAR = "year"
    }
}

/**
 * Ordering for the track list on an album or playlist page — the same idea as
 * the Downloads folder's sort, with a date option for the one thing a
 * catalogue row can still be dated by: the position it sits at. A playlist's
 * running order is the order songs were added in — YouTube Music appends each
 * addition at the foot — so read backwards it *is* a date order, newest first.
 * DetailScreen.kt holds the sort itself. Persisted app-wide rather than per
 * page: one choice, kept until the user makes another.
 */
enum class SongSort {
    DEFAULT,

    /**
     * By the file's own track-number tag — only offered on a page whose rows
     * carry one, which in practice means an album off the device's files.
     */
    TRACK_NUMBER,
    TRACK_NUMBER_DESC,
    TITLE_ASC,
    TITLE_DESC,
    ARTIST_ASC,
    ARTIST_DESC,
    ALBUM_ASC,
    ALBUM_DESC,
    GENRE_ASC,
    GENRE_DESC,
    YEAR_DESC,
    YEAR_ASC,
    DATE_ADDED_ASC,
    DATE_ADDED_DESC,
    DATE_MODIFIED_ASC,
    DATE_MODIFIED_DESC,
    DURATION_DESC,
    DURATION_ASC,
    FILENAME_ASC,
    FILENAME_DESC,
    FOLDER_PATH_ASC,
    FOLDER_PATH_DESC,
    FILE_SIZE_DESC,
    FILE_SIZE_ASC,
    SAMPLE_RATE_DESC,
    SAMPLE_RATE_ASC,
    TRACK_COUNT_DESC,
    TRACK_COUNT_ASC,
}

