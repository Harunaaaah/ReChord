package com.music.bitchord.download

import com.music.bitchord.data.Http
import com.music.bitchord.rust.ReChordNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.io.OutputStream

/**
 * Joins a CMAF DASH or HLS manifest's segments back into a single `.flac` or
 * `.m4a` file.
 *
 * Segment fetching stays on OkHttp; all HLS parsing, CMAF box stripping, and
 * streaming `.flac` STREAMINFO assembly run in Rust (`rechord-download`) as
 * the sole source of truth.
 */
internal object ManifestFile {

    /** The extensions this can produce; a manifest bound for anything else stays declined. */
    val EXTENSIONS = setOf("flac", "m4a")

    private const val STREAM_CHUNK_BYTES = 64 * 1024

    suspend fun write(
        cacheDir: File,
        url: String,
        headers: Map<String, String>,
        dash: Boolean,
        extension: String,
        sink: OutputStream,
        onProgress: (Long, Long) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        fun fetch(target: String): ByteArray {
            val request = Request.Builder().url(target).apply {
                headers.forEach { (name, value) -> header(name, value) }
            }.build()
            return Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Segment failed (HTTP ${response.code})")
                response.body?.bytes() ?: error("Empty segment")
            }
        }

        val base = url.toHttpUrlOrNull() ?: error("Invalid manifest URL")
        val index = String(fetch(url), Charsets.UTF_8)
        val (initRef, mediaRefs) = if (dash) {
            OfflineDash.parse(index).let { it.initialization to it.media }
        } else {
            hlsSegments(index)
        }
        fun resolve(ref: String) = base.resolve(ref)?.toString() ?: error("Invalid segment URL")
        val total = mediaRefs.size + 1L

        val init = fetch(resolve(initRef))
        onProgress(1, total)
        // Lazy, so a hi-res track is never more than one segment in memory.
        val scope = coroutineContext
        val media = mediaRefs.asSequence().mapIndexed { i, ref ->
            scope.ensureActive()
            fetch(resolve(ref)).also { onProgress(i + 2L, total) }
        }

        assemble(cacheDir, extension, init, media, sink)
        sink.flush()
    }

    /** Everything after the fetching: [init] and [media] in, one [extension] file out. */
    internal fun assemble(
        cacheDir: File,
        extension: String,
        init: ByteArray,
        media: Sequence<ByteArray>,
        sink: OutputStream,
    ) {
        when (extension) {
            "flac" -> {
                ReChordNative.openCmafFlacSession(init, cacheDir.absolutePath).use { session ->
                    try {
                        media.forEach { segment ->
                            ReChordNative.unwrapDownload { session.pushSegment(segment) }
                        }
                        val header = ReChordNative.unwrapDownload { session.finishHeader() }
                        sink.write(header)
                        while (true) {
                            val chunk = ReChordNative.unwrapDownload {
                                session.readFramesChunk(STREAM_CHUNK_BYTES)
                            }
                            if (chunk.isEmpty()) break
                            sink.write(chunk)
                        }
                    } finally {
                        session.releaseTemp()
                    }
                }
            }
            "m4a" -> {
                sink.write(init)
                media.forEach { segment ->
                    val stripped = ReChordNative.stripM4aSegment(segment)
                    if (stripped.isNotEmpty()) sink.write(stripped)
                }
            }
            else -> error("Can't save a .$extension from a manifest")
        }
    }

    /** The init segment and media segments of an HLS media playlist, parsed in Rust. */
    internal fun hlsSegments(playlist: String): Pair<String, List<String>> {
        val parsed = ReChordNative.parseHls(playlist, requireInit = true)
        val init = parsed.initUri ?: error("HLS playlist has no initialisation segment")
        return init to parsed.mediaUris
    }
}
