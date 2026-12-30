package com.music.bitchord.data.innertube

import com.music.bitchord.data.MonotonicClock

/**
 * Session-level cooldowns for InnerTubeX CDN probe refusals (HTTP 403) and
 * signed-in non-Premium probes.
 *
 * Keeps IP-refused profiles (e.g. WEB_REMIX / WEB_CREATOR) from burning 3x 403
 * round trips on every track, and keeps non-Premium signed-in accounts from
 * re-probing Premium quality on every track. All state resets automatically on
 * cookie/session change or explicit [reset].
 */
internal class StreamProbeCooldown(
    private val nowMs: () -> Long = { MonotonicClock.nowMs() },
) {
    private var lastCookieHash: Int? = null
    private val refusalStreaks = mutableMapOf<String, Int>()
    private val cooledUntilMs = mutableMapOf<String, Long>()
    private var nonPremiumStreak = 0
    private var nonPremiumUntilMs = Long.MIN_VALUE
    private var verifiedPremiumInSession = false

    @Synchronized
    fun activeCooledProfiles(cookieHash: Int): Set<String> {
        syncSession(cookieHash)
        val now = nowMs()
        val active = mutableSetOf<String>()
        val it = cooledUntilMs.entries.iterator()
        while (it.hasNext()) {
            val (profileId, until) = it.next()
            if (now < until) {
                active += profileId
            } else {
                it.remove()
                refusalStreaks.remove(profileId)
            }
        }
        return active
    }

    @Synchronized
    fun recordProbeOk(profileId: String, cookieHash: Int) {
        syncSession(cookieHash)
        refusalStreaks.remove(profileId)
        cooledUntilMs.remove(profileId)
    }

    @Synchronized
    fun recordProbeRefused(profileId: String, cookieHash: Int) {
        syncSession(cookieHash)
        val streak = (refusalStreaks[profileId] ?: 0) + 1
        refusalStreaks[profileId] = streak
        if (streak >= REFUSAL_THRESHOLD) {
            cooledUntilMs[profileId] = nowMs() + PROFILE_COOLDOWN_MS
        }
    }

    @Synchronized
    fun clearProfileCooldowns() {
        refusalStreaks.clear()
        cooledUntilMs.clear()
    }

    @Synchronized
    fun shouldSkipPremiumProbe(cookieHash: Int): Boolean {
        syncSession(cookieHash)
        if (nonPremiumUntilMs == Long.MIN_VALUE) return false
        if (nowMs() < nonPremiumUntilMs) return true
        nonPremiumUntilMs = Long.MIN_VALUE
        nonPremiumStreak = 0
        return false
    }

    @Synchronized
    fun recordPremiumOutcome(isPremium: Boolean, cookieHash: Int) {
        syncSession(cookieHash)
        if (isPremium) {
            verifiedPremiumInSession = true
            nonPremiumStreak = 0
            nonPremiumUntilMs = Long.MIN_VALUE
            return
        }
        if (verifiedPremiumInSession) return
        nonPremiumStreak++
        if (nonPremiumStreak >= NON_PREMIUM_THRESHOLD) {
            nonPremiumUntilMs = nowMs() + NON_PREMIUM_COOLDOWN_MS
        }
    }

    @Synchronized
    fun reset() {
        lastCookieHash = null
        refusalStreaks.clear()
        cooledUntilMs.clear()
        nonPremiumStreak = 0
        nonPremiumUntilMs = Long.MIN_VALUE
        verifiedPremiumInSession = false
    }

    private fun syncSession(cookieHash: Int) {
        if (lastCookieHash != null && lastCookieHash != cookieHash) {
            refusalStreaks.clear()
            cooledUntilMs.clear()
            nonPremiumStreak = 0
            nonPremiumUntilMs = Long.MIN_VALUE
            verifiedPremiumInSession = false
        }
        lastCookieHash = cookieHash
    }

    companion object {
        const val REFUSAL_THRESHOLD = 2
        const val PROFILE_COOLDOWN_MS = 10 * 60_000L
        const val NON_PREMIUM_THRESHOLD = 2
        const val NON_PREMIUM_COOLDOWN_MS = 30 * 60_000L
    }
}
