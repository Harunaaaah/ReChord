package com.music.bitchord.download

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.Http
import com.music.bitchord.rust.ReChordNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import uniffi.rechord_core.FfiDashPlan
import java.io.File

/**
 * An offline copy of an MPEG-DASH audio manifest, saved as an HLS package.
 *
 * Manifest parsing, lossless rendition selection, segment timeline expansion,
 * and VOD HLS playlist generation run in Rust (`rechord-download::dash`) as
 * the sole source of truth.
 */
internal object OfflineDash {

    /** Whether [url] is a manifest this can save, judged on the extension. */
    fun handles(url: String): Boolean =
        url.substringBefore('?').endsWith(".mpd", ignoreCase = true)

    suspend fun save(
        context: Context,
        id: String,
        url: String,
        headers: Map<String, String>,
        onProgress: (Long, Long) -> Unit,
        lyrics: LyricsTag.Embeddable?,
        artwork: MediaTagger.Artwork?,
    ): Uri = withContext(Dispatchers.IO) {
        val root = File(File(context.filesDir, "offline-hls"), offlinePackageDirName(id))
        root.deleteRecursively()
        if (!root.mkdirs()) error("Could not create offline package")
        try {
            fun request(target: String) = Request.Builder().url(target).apply {
                headers.forEach { (name, value) -> header(name, value) }
            }.build()
            val manifest = Http.client.newCall(request(url)).execute().use { response ->
                if (!response.isSuccessful) error("DASH manifest failed (HTTP ${response.code})")
                response.body?.string() ?: error("Empty DASH manifest")
            }
            val plan = parse(manifest)
            val base = url.toHttpUrlOrNull() ?: error("Invalid DASH URL")

            val remotes = listOf(plan.initialization) + plan.media
            remotes.forEachIndexed { index, remote ->
                coroutineContext.ensureActive()
                val target = base.resolve(remote)?.toString() ?: error("Invalid DASH segment")
                Http.client.newCall(request(target)).execute().use { response ->
                    if (!response.isSuccessful) error("DASH segment failed (HTTP ${response.code})")
                    val body = response.body?.byteStream() ?: error("Empty DASH segment")
                    body.use { input -> File(root, localName(index)).outputStream().use(input::copyTo) }
                }
                onProgress((index + 1).toLong(), remotes.size.toLong())
                DownloadStore.requireTransferSpace(context, null)
            }

            File(root, "playlist.m3u8").writeText(playlist(plan))
            lyrics?.let { File(root, "lyrics.lrc").writeText(it.enhanced ?: it.plain.orEmpty()) }
            artwork?.let { File(root, "cover.${if (it.mime.contains("png")) "png" else "jpg"}").writeBytes(it.bytes) }
            Uri.fromFile(File(root, "playlist.m3u8"))
        } catch (e: Throwable) {
            root.deleteRecursively()
            throw e
        }
    }

    private fun localName(index: Int) = "segment-${index.toString().padStart(5, '0')}.m4s"

    /** One audio rendition's segments, resolved from the template into plain URLs. */
    internal class Plan(
        val initialization: String,
        val media: List<String>,
        val seconds: List<Double>,
    )

    internal fun parse(manifest: String): Plan {
        val parsed = ReChordNative.parseDash(manifest)
        return Plan(parsed.initialization, parsed.media, parsed.seconds)
    }

    /** The playlist Media3 will read back, pointing at the files just written. */
    internal fun playlist(plan: Plan): String = ReChordNative.buildDashPlaylist(
        FfiDashPlan(
            initialization = plan.initialization,
            media = plan.media,
            seconds = plan.seconds,
        ),
    )
}
