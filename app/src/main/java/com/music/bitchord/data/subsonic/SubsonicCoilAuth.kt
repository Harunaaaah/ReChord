package com.music.bitchord.data.subsonic

import coil3.intercept.Interceptor
import coil3.request.ImageResult
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/**
 * Attaches Subsonic/OpenSubsonic salted token authentication query parameters
 * to cover loads aimed at the configured server origin.
 *
 * Preserves the credential-free URL as Coil's memory and disk cache keys so
 * per-request random salts never defeat cover caching and credentials never
 * leak into cache keys.
 */
class SubsonicCoilAuth : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val originalUrl = extractHttpUrl(request.data) ?: return chain.proceed()
        val authedUrl = authorizeUrl(originalUrl) ?: return chain.proceed()
        val updated = request.newBuilder()
            .data(authedUrl)
            .apply {
                if (request.memoryCacheKey == null) memoryCacheKey(originalUrl)
                if (request.diskCacheKey == null) diskCacheKey(originalUrl)
            }
            .build()
        return chain.withRequest(updated).proceed()
    }

    companion object {
        internal fun extractHttpUrl(data: Any?): String? = when (data) {
            is String -> data
            is coil3.Uri -> data.toString()
            is android.net.Uri -> data.toString()
            is URI -> data.toString()
            else -> null
        }?.takeIf {
            it.startsWith("http://", ignoreCase = true) ||
                it.startsWith("https://", ignoreCase = true)
        }

        /**
         * Returns [url] with Subsonic auth query params attached if it targets the
         * configured server's `<basePath>/rest/` prefix and does not already carry
         * a `t` parameter; returns `null` otherwise.
         */
        fun authorizeUrl(url: String): String? {
            val httpUrl = url.toHttpUrlOrNull() ?: return null
            if (httpUrl.queryParameter("t") != null) return null
            val params = SubsonicAuth.authParamsFor(
                requestHost = httpUrl.host,
                requestPort = httpUrl.port,
                requestIsHttps = httpUrl.isHttps,
                requestEncodedPath = httpUrl.encodedPath,
            ) ?: return null
            return httpUrl.newBuilder()
                .setQueryParameter("u", params.username)
                .setQueryParameter("t", params.token)
                .setQueryParameter("s", params.salt)
                .setQueryParameter("v", params.apiVersion)
                .setQueryParameter("c", params.clientName)
                .build()
                .toString()
        }
    }
}
