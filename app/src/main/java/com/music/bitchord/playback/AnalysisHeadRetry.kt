package com.music.bitchord.playback

/**
 * Gives a track whose analysis download failed another try later. The download is asked for
 * several times a second but runs once per session, so without this one bad moment on the
 * network leaves Automix waiting until the song is over.
 */
internal class AnalysisHeadRetry {
    /** [retrying] is true while a retry handed out here is running, as opposed to a caller's own round. */
    private class Entry(val dueAtMs: Long?, val used: Int, val retrying: Boolean = false)

    private val entries = HashMap<String, Entry>()

    /** The download for [id] did not get enough. A retry that ended [offline] is given back. */
    @Synchronized
    fun failed(id: String, nowMs: Long, offline: Boolean = false) {
        val last = entries[id]
        val spent = last?.used ?: 0
        val used = if (offline && last?.retrying == true) spent - 1 else spent
        entries[id] = Entry(DELAYS_MS.getOrNull(used)?.let { nowMs + it }, used)
    }

    /** True once per retry, when it is due. [online] is only asked then: without a connection the retry is kept. */
    @Synchronized
    fun takeDue(id: String, nowMs: Long, online: () -> Boolean = { true }): Boolean {
        val entry = entries[id] ?: return false
        if (entry.dueAtMs == null || nowMs < entry.dueAtMs) return false
        if (!online()) {
            entries[id] = Entry(nowMs + OFFLINE_RECHECK_MS, entry.used)
            return false
        }
        entries[id] = Entry(dueAtMs = null, used = entry.used + 1, retrying = true)
        return true
    }

    @Synchronized
    fun forget(id: String) {
        entries.remove(id)
    }

    @Synchronized
    fun clear() = entries.clear()

    companion object {
        /** How long after each failure the next try is due; there are no more tries than delays. */
        internal val DELAYS_MS = longArrayOf(30_000L, 120_000L)

        /** Asking the system about the connection is too slow to do on every request. */
        internal const val OFFLINE_RECHECK_MS = 5_000L
    }
}
