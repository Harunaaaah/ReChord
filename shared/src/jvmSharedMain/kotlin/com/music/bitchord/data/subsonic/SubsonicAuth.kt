package com.music.bitchord.data.subsonic

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * In-memory credentials for [com.music.bitchord.data.Http]'s Subsonic
 * interceptor and Coil cover loads.
 *
 * Held outside SharedPreferences so the network layer never touches storage:
 * [com.music.bitchord.data.settings.AppSettings] publishes here on init and
 * on every Subsonic edit. Stored as a single immutable snapshot so concurrent
 * server switches can never pair one server's origin with another's password.
 *
 * Credentials are scoped to `scheme + host + port + basePath/rest/` so sibling
 * apps behind the same reverse proxy origin never receive Subsonic auth params.
 *
 * Implements standard Subsonic/OpenSubsonic salted MD5 token authentication
 * (`t = md5(password + salt)` with a fresh cryptographically random salt per
 * request) so plaintext passwords are never sent over the wire or baked into
 * stored stream/artwork URIs.
 */
object SubsonicAuth {

    const val API_VERSION = "1.16.1"
    const val CLIENT_NAME = "ReChord"

    private const val SALT_BYTES = 12
    private val secureRandom = SecureRandom()

    /** Per-request Subsonic query authentication parameters. */
    data class AuthParams(
        val username: String,
        val token: String,
        val salt: String,
        val apiVersion: String = API_VERSION,
        val clientName: String = CLIENT_NAME,
    )

    private data class Credentials(
        val isHttps: Boolean,
        val host: String,
        val port: Int,
        val basePath: String,
        val username: String,
        val password: String,
    )

    @Volatile private var state: Credentials? = null

    fun update(
        host: String?,
        port: Int?,
        isHttps: Boolean = true,
        username: String?,
        password: String?,
        basePath: String = "",
    ) {
        val cleanHost = host?.trim()?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotEmpty() }
        val cleanUser = username?.trim()?.takeIf { it.isNotEmpty() }
        val cleanPass = password?.takeIf { it.isNotEmpty() }
        val cleanBasePath = normalizeBasePath(basePath)
        state = if (cleanHost != null && port != null && port in 1..65535 && cleanUser != null && cleanPass != null) {
            Credentials(
                isHttps = isHttps,
                host = cleanHost,
                port = port,
                basePath = cleanBasePath,
                username = cleanUser,
                password = cleanPass,
            )
        } else {
            null
        }
    }

    /** Generates a 24-character lowercase hex cryptographic salt (12 random bytes). */
    fun generateSalt(): String {
        val bytes = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(bytes)
        return bytes.toHexString()
    }

    /** Computes the lowercase hex MD5 digest of [input] encoded as UTF-8. */
    fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.toHexString()
    }

    /**
     * Computes Subsonic API v1.13+ token authentication parameters (`t = md5(password + salt)`).
     * Accepts an explicit [salt] for deterministic unit testing.
     */
    fun computeAuthParams(
        username: String,
        password: String,
        salt: String = generateSalt(),
    ): AuthParams = AuthParams(
        username = username,
        token = md5Hex(password + salt),
        salt = salt,
    )

    /**
     * Atomically checks `scheme + host + port` (and optional [requestEncodedPath]
     * against `<basePath>/rest/`) and returns fresh salted auth parameters, or
     * `null` if the target does not match the configured server.
     */
    fun authParamsFor(
        requestHost: String,
        requestPort: Int,
        requestIsHttps: Boolean,
        requestEncodedPath: String? = null,
    ): AuthParams? {
        val current = state ?: return null
        if (!matches(current, requestHost, requestPort, requestIsHttps)) return null
        if (requestEncodedPath != null && !matchesRestPath(current.basePath, requestEncodedPath)) return null
        return computeAuthParams(current.username, current.password)
    }

    /** Returns true when [requestHost]/[requestPort]/[requestIsHttps] matches the configured origin. */
    fun shouldAuthorize(requestHost: String, requestPort: Int, requestIsHttps: Boolean): Boolean {
        val current = state ?: return false
        return matches(current, requestHost, requestPort, requestIsHttps)
    }

    /**
     * Returns true when a redirect target stays within the original request's
     * `<basePath>/rest/` mount prefix so sibling apps on the same reverse-proxy
     * origin never receive Subsonic auth query parameters on redirect.
     */
    fun isSameRestMount(originalEncodedPath: String, targetEncodedPath: String): Boolean {
        val restIdx = originalEncodedPath.lastIndexOf("/rest/")
        if (restIdx < 0) return true
        val mountPrefix = originalEncodedPath.substring(0, restIdx + "/rest/".length)
        return targetEncodedPath.startsWith(mountPrefix, ignoreCase = false)
    }

    private fun normalizeBasePath(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty() || trimmed == "/") return ""
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    private fun matchesRestPath(basePath: String, encodedPath: String): Boolean {
        val expectedPrefix = "$basePath/rest/"
        return encodedPath.startsWith(expectedPrefix, ignoreCase = false)
    }

    private fun matches(
        current: Credentials,
        requestHost: String,
        requestPort: Int,
        requestIsHttps: Boolean,
    ): Boolean {
        if (current.isHttps != requestIsHttps) return false
        val normalizedHost = requestHost.removePrefix("[").removeSuffix("]")
        return normalizedHost.equals(current.host, ignoreCase = true) && requestPort == current.port
    }

    private fun ByteArray.toHexString(): String {
        val chars = CharArray(size * 2)
        val digits = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(chars)
    }
}
