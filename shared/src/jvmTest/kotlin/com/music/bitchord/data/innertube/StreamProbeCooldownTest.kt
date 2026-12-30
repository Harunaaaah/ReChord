package com.music.bitchord.data.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamProbeCooldownTest {

    @Test
    fun profileEntersCooldownAfterTwoConsecutiveRefusalsAndExpiresAfterTtl() {
        var now = 1_000L
        val cooldown = StreamProbeCooldown(nowMs = { now })
        val cookie = "cookie-a".hashCode()

        cooldown.recordProbeRefused("WEB_REMIX", cookie)
        assertTrue(cooldown.activeCooledProfiles(cookie).isEmpty())

        cooldown.recordProbeRefused("WEB_REMIX", cookie)
        assertEquals(setOf("WEB_REMIX"), cooldown.activeCooledProfiles(cookie))

        now += StreamProbeCooldown.PROFILE_COOLDOWN_MS - 1
        assertEquals(setOf("WEB_REMIX"), cooldown.activeCooledProfiles(cookie))

        now += 1
        assertTrue(cooldown.activeCooledProfiles(cookie).isEmpty())
    }

    @Test
    fun probeOkResetsRefusalStreakAndCooldown() {
        var now = 1_000L
        val cooldown = StreamProbeCooldown(nowMs = { now })
        val cookie = "cookie-a".hashCode()

        cooldown.recordProbeRefused("WEB_CREATOR", cookie)
        cooldown.recordProbeOk("WEB_CREATOR", cookie)
        cooldown.recordProbeRefused("WEB_CREATOR", cookie)
        assertTrue(cooldown.activeCooledProfiles(cookie).isEmpty())
    }

    @Test
    fun cookieChangeClearsProfileAndNonPremiumCooldowns() {
        var now = 1_000L
        val cooldown = StreamProbeCooldown(nowMs = { now })
        val cookieA = "cookie-a".hashCode()
        val cookieB = "cookie-b".hashCode()

        repeat(StreamProbeCooldown.REFUSAL_THRESHOLD) {
            cooldown.recordProbeRefused("WEB_REMIX", cookieA)
        }
        repeat(StreamProbeCooldown.NON_PREMIUM_THRESHOLD) {
            cooldown.recordPremiumOutcome(isPremium = false, cookieHash = cookieA)
        }
        assertEquals(setOf("WEB_REMIX"), cooldown.activeCooledProfiles(cookieA))
        assertTrue(cooldown.shouldSkipPremiumProbe(cookieA))

        assertTrue(cooldown.activeCooledProfiles(cookieB).isEmpty())
        assertFalse(cooldown.shouldSkipPremiumProbe(cookieB))
    }

    @Test
    fun clearProfileCooldownsPreventsExhaustingLastClient() {
        val cooldown = StreamProbeCooldown(nowMs = { 1_000L })
        val cookie = "cookie-a".hashCode()

        repeat(StreamProbeCooldown.REFUSAL_THRESHOLD) {
            cooldown.recordProbeRefused("WEB_REMIX", cookie)
            cooldown.recordProbeRefused("VISIONOS", cookie)
        }
        assertEquals(setOf("WEB_REMIX", "VISIONOS"), cooldown.activeCooledProfiles(cookie))

        cooldown.clearProfileCooldowns()
        assertTrue(cooldown.activeCooledProfiles(cookie).isEmpty())
    }

    @Test
    fun nonPremiumCooldownActivatesAfterTwoStandardResultsAndClearsOnPremium() {
        var now = 5_000L
        val cooldown = StreamProbeCooldown(nowMs = { now })
        val cookie = "signed-in".hashCode()

        cooldown.recordPremiumOutcome(isPremium = false, cookieHash = cookie)
        assertFalse(cooldown.shouldSkipPremiumProbe(cookie))

        cooldown.recordPremiumOutcome(isPremium = false, cookieHash = cookie)
        assertTrue(cooldown.shouldSkipPremiumProbe(cookie))

        now += StreamProbeCooldown.NON_PREMIUM_COOLDOWN_MS
        assertFalse(cooldown.shouldSkipPremiumProbe(cookie))

        cooldown.recordPremiumOutcome(isPremium = false, cookieHash = cookie)
        cooldown.recordPremiumOutcome(isPremium = true, cookieHash = cookie)
        // Once verified Premium in this session, low-bitrate tracks never suppress Premium probing.
        repeat(5) {
            cooldown.recordPremiumOutcome(isPremium = false, cookieHash = cookie)
        }
        assertFalse(cooldown.shouldSkipPremiumProbe(cookie))
    }
}
