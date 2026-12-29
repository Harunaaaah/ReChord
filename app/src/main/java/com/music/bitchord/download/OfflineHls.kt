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
import java.io.File
import java.security.MessageDigest

/**
 * An offline copy of an unencrypted HLS media playlist.
 *
 * Playlist validation, reference extraction, and local-path URI rewriting run
 * in Rust (`rechord-download::hls`) as the sole source of truth.
 */
internal object OfflineHls {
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
        if (!root.mkdirs()) error("Could not create offline HLS package")
        try {
            fun request(target: String) = Request.Builder().url(target).apply {
                headers.forEach { (name, value) -> header(name, value) }
            }.build()
            val playlist = Http.client.newCall(request(url)).execute().use { response ->
                if (!response.isSuccessful) error("HLS playlist failed (HTTP ${response.code})")
                response.body?.string() ?: error("Empty HLS playlist")
            }
            val parsed = ReChordNative.parseHls(playlist, requireInit = false)
            val base = url.toHttpUrlOrNull() ?: error("Invalid HLS URL")
            val distinctRefs = parsed.distinctUris
            val localNames = linkedMapOf<String, String>()
            distinctRefs.forEachIndexed { index, remote ->
                coroutineContext.ensureActive()
                val target = base.resolve(remote)?.toString() ?: error("Invalid HLS fragment")
                val local = "segment-${index.toString().padStart(5, '0')}.m4s"
                Http.client.newCall(request(target)).execute().use { response ->
                    if (!response.isSuccessful) error("HLS fragment failed (HTTP ${response.code})")
                    response.body?.byteStream()?.use { input -> File(root, local).outputStream().use(input::copyTo) }
                        ?: error("Empty HLS fragment")
                }
                localNames[remote] = local
                onProgress((index + 1).toLong(), distinctRefs.size.toLong())
                DownloadStore.requireTransferSpace(context, null)
            }
            val localPlaylist = ReChordNative.rewriteHlsLocal(playlist, localNames)
            File(root, "playlist.m3u8").writeText(localPlaylist)
            lyrics?.let { File(root, "lyrics.lrc").writeText(it.enhanced ?: it.plain.orEmpty()) }
            artwork?.let { File(root, "cover.${if (it.mime.contains("png")) "png" else "jpg"}").writeBytes(it.bytes) }
            Uri.fromFile(File(root, "playlist.m3u8"))
        } catch (e: Throwable) {
            root.deleteRecursively()
            throw e
        }
    }
}

/** Collision-resistant offline package directory name, unlike a 32-bit hashCode. */
internal fun offlinePackageDirName(id: String): String = MessageDigest.getInstance("SHA-256")
    .digest(id.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }
    .take(16)
