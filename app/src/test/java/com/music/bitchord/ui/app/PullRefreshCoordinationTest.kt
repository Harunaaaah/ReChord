package com.music.bitchord.ui.app

import com.music.bitchord.ui.navigation.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PullRefreshCoordinationTest {

    @Test
    fun `resolveActivePullSlot maps all 10 valid refreshable pages and excludes non-feed screens`() {
        assertEquals(
            PullRefreshSlot.HOME,
            resolveActivePullSlot(null, null, false, TAB_HOME, false, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.LIBRARY,
            resolveActivePullSlot(null, null, false, TAB_LIBRARY, false, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.LOCAL_LIBRARY,
            resolveActivePullSlot(null, null, false, TAB_LOCAL, false, false, false, true, true),
        )
        assertNull(
            resolveActivePullSlot(null, null, false, TAB_LOCAL, false, false, false, false, true),
        )
        assertNull(
            resolveActivePullSlot(null, null, false, TAB_SEARCH, false, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.EXPLORE,
            resolveActivePullSlot(AppRoute.Explore, null, false, TAB_HOME, false, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.MOOD_GENRE,
            resolveActivePullSlot(AppRoute.Explore, null, false, TAB_HOME, true, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.MIXES,
            resolveActivePullSlot(AppRoute.Radio, null, false, TAB_HOME, false, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.HISTORY,
            resolveActivePullSlot(AppRoute.History, null, false, TAB_LIBRARY, false, false, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.SPOTIFY_LIBRARY,
            resolveActivePullSlot(AppRoute.Spotify, null, false, TAB_LIBRARY, false, false, false, true, true),
        )
        assertNull(
            resolveActivePullSlot(AppRoute.Spotify, null, false, TAB_LIBRARY, false, false, false, true, false),
        )
        assertEquals(
            PullRefreshSlot.DETAIL_PLAYLIST,
            resolveActivePullSlot(null, "VLPL123", false, TAB_LIBRARY, false, true, false, true, true),
        )
        assertEquals(
            PullRefreshSlot.DETAIL_ONLINE,
            resolveActivePullSlot(null, "UCartist123", false, TAB_HOME, false, false, true, true, true),
        )
        assertEquals(
            PullRefreshSlot.LOCAL_LIBRARY,
            resolveActivePullSlot(null, "local:all", true, TAB_LOCAL, false, false, false, true, true),
        )
        assertNull(
            resolveActivePullSlot(null, "local:dir:music", true, TAB_LOCAL, false, false, false, true, true),
        )
        assertNull(
            resolveActivePullSlot(AppRoute.Replay, null, false, TAB_LIBRARY, false, false, false, true, true),
        )
        assertNull(
            resolveActivePullSlot(AppRoute.Settings, null, false, TAB_HOME, false, false, false, true, true),
        )
    }

    @Test
    fun `isOnlineRefreshableDetail allows online albums and artists while excluding local and playlists`() {
        assertTrue(isOnlineRefreshableDetail("MPREb_album123", isLocalDetail = false))
        assertTrue(isOnlineRefreshableDetail("UCartist123", isLocalDetail = false))
        assertFalse(isOnlineRefreshableDetail("MPREb_album123", isLocalDetail = true))
        assertFalse(isOnlineRefreshableDetail("local:all", isLocalDetail = false))
        assertFalse(isOnlineRefreshableDetail("remote:smb:1", isLocalDetail = false))
        assertFalse(isOnlineRefreshableDetail("offline:1", isLocalDetail = false))
        assertFalse(isOnlineRefreshableDetail("VLPL12345", isLocalDetail = false))
        assertFalse(isOnlineRefreshableDetail("spotify:playlist:abc", isLocalDetail = false))
    }

    @Test
    fun `DetailPullRefreshLatch stays active on frame 1, tracks sync completion, and bounds offline no-op`() {
        val triggered = DetailPullRefreshLatch.trigger(nowMs = 1_000L)
        assertTrue(triggered.active)
        assertFalse(triggered.observedSync)

        // Frame 1 before async syncingBrowseIds emits: must NOT drop immediately.
        val frame1 = DetailPullRefreshLatch.onSyncState(triggered, syncing = false, nowMs = 1_050L)
        assertTrue(frame1.active)

        // Sync begins: latch marks observedSync = true and stays active.
        val syncing = DetailPullRefreshLatch.onSyncState(frame1, syncing = true, nowMs = 1_150L)
        assertTrue(syncing.active)
        assertTrue(syncing.observedSync)

        // Sync completes: clears immediately.
        val done = DetailPullRefreshLatch.onSyncState(syncing, syncing = false, nowMs = 2_400L)
        assertFalse(done.active)

        // Offline / fast no-op: clears cleanly after MIN_PULSE_MS.
        val offlineReleased = DetailPullRefreshLatch.onSyncState(
            triggered,
            syncing = false,
            nowMs = 1_000L + DetailPullRefreshLatch.MIN_PULSE_MS,
        )
        assertFalse(offlineReleased.active)

        // Stuck sync safety ceiling: clears after MAX_TIMEOUT_MS.
        val timedOut = DetailPullRefreshLatch.onSyncState(
            syncing,
            syncing = true,
            nowMs = 1_000L + DetailPullRefreshLatch.MAX_TIMEOUT_MS,
        )
        assertFalse(timedOut.active)
    }

    @Test
    fun `resolveRefreshPuckFraction floors active refresh to 1f and preserves drag fraction`() {
        assertEquals(0.45f, resolveRefreshPuckFraction(0.45f, refreshing = false), 0.0001f)
        assertEquals(1f, resolveRefreshPuckFraction(0f, refreshing = true), 0.0001f)
        assertEquals(1.4f, resolveRefreshPuckFraction(1.4f, refreshing = true), 0.0001f)
        assertEquals(2f, resolveRefreshPuckFraction(3.5f, refreshing = false), 0.0001f)
    }

    @Test
    fun `architecture guard - no screen allocates a disconnected local PullToRefreshState or bypasses ShelfRow snapping`() {
        val repoRoot = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
            ?: error("Could not locate repo root from ${System.getProperty("user.dir")}")

        val appUiRoot = File(repoRoot, "app/src/main/java/com/music/bitchord/ui")
        val sharedUiRoot = File(repoRoot, "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui")

        val privatePullCallers = appUiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "AppShellBundles.kt" }
            .filter { it.readText().contains("rememberPullToRefreshState(") }
            .map { it.relativeTo(repoRoot).path }
            .toList()
        assertEquals(
            "All PullToRefreshState instances must be hoisted in AppShellBundles.kt so FrostedTopBar draws RefreshPuck",
            emptyList<String>(),
            privatePullCallers,
        )

        val directSnapCallers = listOf(appUiRoot, sharedUiRoot)
            .flatMap { root ->
                root.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" && it.name != "ShelfRow.kt" }
                    .filter { it.readText().contains("rememberSnapFlingBehavior(") }
                    .map { it.relativeTo(repoRoot).path }
                    .toList()
            }
        assertEquals(
            "Horizontal snapped carousels must use shared ShelfRow (SnapPosition.Start) instead of raw rememberSnapFlingBehavior",
            emptyList<String>(),
            directSnapCallers,
        )
    }
}
