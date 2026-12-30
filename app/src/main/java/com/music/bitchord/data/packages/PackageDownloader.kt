package com.music.bitchord.data.packages

import com.music.bitchord.data.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** More was sent than is allowed. */
internal class TooLargeException : IOException("Too large")

/**
 * Fetches a file the user pasted a link to.
 *
 * HTTPS from end to end: a plain link is refused, and so is a redirect to one, which is never followed rather
 * than checked afterwards. The client carries no WebDAV credential, whatever host the link names.
 */
internal class PackageDownloader(client: OkHttpClient = Http.transportClient) {

    private val client = client.newBuilder().followSslRedirects(false).build()

    /** Blocking. Throws [IOException] for a link that can't be used, doesn't answer, or runs past [maxBytes]. */
    fun download(link: String, maxBytes: Long, into: OutputStream) {
        val url = link.trim().toHttpUrlOrNull()?.takeIf { it.isHttps } ?: throw IOException("Not an HTTPS link")
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.byteStream().use { it.copyAtMost(maxBytes, into) }
        }
    }
}

/** Counts what really arrives, whatever size was announced. */
internal fun InputStream.copyAtMost(maxBytes: Long, into: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        total += read
        if (total > maxBytes) throw TooLargeException()
        into.write(buffer, 0, read)
    }
}
