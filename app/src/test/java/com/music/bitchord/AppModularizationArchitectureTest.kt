package com.music.bitchord

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the line-count budgets established by the app-shell modularization so
 * [MainActivity], [SettingsSheet], [DetailScreen], and [MainViewModel] never
 * silently regress back into monoliths or reintroduce DEX register exceptions.
 */
class AppModularizationArchitectureTest {

    @Test
    fun mainActivityStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/MainActivity.kt",
            maxLines = MAX_MAIN_ACTIVITY_LINES,
        )
    }

    @Test
    fun settingsSheetStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/ui/screens/settings/SettingsSheet.kt",
            maxLines = MAX_SETTINGS_SHEET_LINES,
        )
    }

    @Test
    fun detailScreenStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/ui/screens/detail/DetailScreen.kt",
            maxLines = MAX_DETAIL_SCREEN_LINES,
        )
    }

    @Test
    fun mainViewModelStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/ui/MainViewModel.kt",
            maxLines = MAX_MAIN_VIEW_MODEL_LINES,
        )
    }

    @Test
    fun wave2ModularizedFilesStayUnderLineBudgets() {
        assertLineBudget("src/main/java/com/music/bitchord/ui/app/AppPageHost.kt", MAX_APP_PAGE_HOST_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/data/settings/AppSettings.kt", MAX_APP_SETTINGS_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/ui/screens/settings/SettingsAudioSections.kt", MAX_SETTINGS_SECTION_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/ui/screens/settings/SettingsGeneralSections.kt", MAX_SETTINGS_SECTION_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/ui/screens/detail/DetailHeaders.kt", MAX_DETAIL_HEADERS_LINES)
        assertRepoLineBudget("sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/NowPlayingScreen.kt", MAX_NOW_PLAYING_SCREEN_LINES)
        assertRepoLineBudget("sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/lyrics/PlayerLyrics.kt", MAX_PLAYER_LYRICS_LINES)
        assertRepoLineBudget("sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/controls/PlayerControls.kt", MAX_PLAYER_CONTROLS_LINES)
        assertRepoLineBudget("tv/src/main/java/com/music/bitchord/ui/tv/player/TvNowPlayingParts.kt", MAX_TV_NOW_PLAYING_PARTS_LINES)
        assertRepoLineBudget("tv/src/main/java/com/music/bitchord/ui/tv/dialogs/TvDialogs.kt", MAX_TV_DIALOGS_LINES)
    }

    @Test
    fun wave3ModularizedFilesStayUnderLineBudgets() {
        assertLineBudget("src/main/java/com/music/bitchord/playback/PlaybackService.kt", MAX_PLAYBACK_SERVICE_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/playback/crossfade/CrossfadeController.kt", MAX_CROSSFADE_CONTROLLER_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/playback/audio/bitperfect/BitPerfectOutput.kt", MAX_BITPERFECT_OUTPUT_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/playback/cache/AudioCache.kt", MAX_AUDIO_CACHE_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/download/Downloads.kt", MAX_DOWNLOADS_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/data/local/LocalGroups.kt", MAX_LOCAL_GROUPS_LINES)
        assertLineBudget("src/main/java/com/music/bitchord/data/playlists/PlaylistSnapshotCache.kt", MAX_PLAYLIST_SNAPSHOT_CACHE_LINES)
        assertRepoLineBudget(
            "shared/src/commonMain/kotlin/com/music/bitchord/playback/smart/TransitionPlanner.kt",
            MAX_TRANSITION_PLANNER_LINES,
        )
    }

    @Test
    fun allKotlinMainFilesMatchPackageToDirectory() {
        val roots = listOf(
            "app/src/main/java",
            "app/src/debug/java",
            "rustCore/src/main/java",
            "shared/src/commonMain/kotlin",
            "shared/src/jvmSharedMain/kotlin",
            "sharedUi/src/jvmSharedMain/kotlin",
            "sharedUi/src/androidMain/kotlin",
            "sharedUi/src/jvmMain/kotlin",
            "tv/src/main/java",
            "wearos/src/main/java",
        )
        val pkgRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""")
        val importRegex = Regex("""^\s*import\s+""")
        val mismatches = mutableListOf<String>()
        for (relRoot in roots) {
            val root = resolveRepoDir(relRoot)
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val pkg = file.useLines { lines ->
                        var found: String? = null
                        for (raw in lines) {
                            val clean = raw.removePrefix("\uFEFF")
                            val m = pkgRegex.find(clean)
                            if (m != null) {
                                found = m.groupValues[1]
                                break
                            }
                            if (importRegex.containsMatchIn(clean)) break
                        }
                        found
                    } ?: return@forEach
                    val expectedDir = pkg.replace('.', '/')
                    val actualDir = file.parentFile.relativeTo(root).invariantSeparatorsPath
                    if (actualDir != expectedDir) {
                        mismatches += "${file.relativeTo(root).invariantSeparatorsPath} declares package $pkg"
                    }
                }
        }
        assertTrue(
            "Kotlin main files must keep directory == package. Mismatches:\n${mismatches.joinToString("\n")}",
            mismatches.isEmpty(),
        )
    }

    @Test
    fun bitPerfectOutputDelegatesAllSharedPreferencesToDacCapabilityStore() {
        val file = resolveAppFile("src/main/java/com/music/bitchord/playback/audio/bitperfect/BitPerfectOutput.kt")
        val content = file.readText()
        assertFalse(
            "BitPerfectOutput must route all SharedPreferences lookups through DacCapabilityStore.",
            content.contains("getSharedPreferences("),
        )
    }

    @Test
    fun settingsPrimitivesHasNoGodPrefsCollector() {
        val file = resolveAppFile("src/main/java/com/music/bitchord/ui/screens/settings/SettingsPrimitives.kt")
        val content = file.readText()
        assertFalse(
            "SettingsPrimitives must not reintroduce rememberSettingsPrefs() god-object collecting all app settings at root.",
            content.contains("rememberSettingsPrefs("),
        )
    }

    @Test
    fun dexRegisterBudgetTestHasNoLegacyExceptions() {
        val testFile = resolveAppFile("src/test/java/com/music/bitchord/DexRegisterBudgetTest.kt")
        val content = testFile.readText()
        assertFalse(
            "DexRegisterBudgetTest must enforce universal <= 240 register budget without legacyBudgetFor exceptions.",
            content.contains("legacyBudgetFor"),
        )
    }

    @Test
    fun modularizedDelegatesAndShellModulesExist() {
        val expectedFiles = listOf(
            "src/main/java/com/music/bitchord/ui/app/AppFrostedMenus.kt",
            "src/main/java/com/music/bitchord/ui/app/AppShellState.kt",
            "src/main/java/com/music/bitchord/ui/app/AppShellBundles.kt",
            "src/main/java/com/music/bitchord/ui/app/AppPlaybackActions.kt",
            "src/main/java/com/music/bitchord/ui/app/AppPageHost.kt",
            "src/main/java/com/music/bitchord/ui/app/AppRoutePages.kt",
            "src/main/java/com/music/bitchord/ui/app/AppReleaseDetailHost.kt",
            "src/main/java/com/music/bitchord/ui/app/AppTabPages.kt",
            "src/main/java/com/music/bitchord/ui/app/AppChromeBars.kt",
            "src/main/java/com/music/bitchord/ui/app/AppNowPlayingHost.kt",
            "src/main/java/com/music/bitchord/ui/app/AppActionMenus.kt",
            "src/main/java/com/music/bitchord/ui/app/AppOverlaysHost.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsPrimitives.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsChoicePages.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsAudioSections.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsDownloadsSection.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsPlaybackSection.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsUsbDacSection.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsGeneralSections.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsAppearanceSection.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsLocalAndPerfSection.kt",
            "src/main/java/com/music/bitchord/ui/screens/settings/SettingsDialogsHost.kt",
            "src/main/java/com/music/bitchord/ui/screens/detail/DetailHeaders.kt",
            "src/main/java/com/music/bitchord/ui/screens/detail/DetailReleaseHeader.kt",
            "src/main/java/com/music/bitchord/ui/screens/detail/DetailArtistHeader.kt",
            "src/main/java/com/music/bitchord/ui/screens/detail/DetailHeaderComponents.kt",
            "src/main/java/com/music/bitchord/ui/screens/detail/DetailRowsAndShelves.kt",
            "src/main/java/com/music/bitchord/ui/screens/detail/DetailContentList.kt",
            "src/main/java/com/music/bitchord/ui/MainViewModelEngagement.kt",
            "src/main/java/com/music/bitchord/ui/MainViewModelPlaylists.kt",
            "src/main/java/com/music/bitchord/ui/MainViewModelDetailLoader.kt",
            "src/main/java/com/music/bitchord/data/settings/AppSettingsModels.kt",
            "src/main/java/com/music/bitchord/data/settings/AppSettingsKeys.kt",
            "src/main/java/com/music/bitchord/data/settings/BackupSyncPrefs.kt",
            "src/main/java/com/music/bitchord/data/settings/AppSettingsReader.kt",
            "src/main/java/com/music/bitchord/data/settings/AudioAndPlaybackPrefs.kt",
            "src/main/java/com/music/bitchord/data/settings/AppearanceAndLyricsPrefs.kt",
            "src/main/java/com/music/bitchord/data/settings/LibraryAndNetworkPrefs.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/LyricsViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/SearchViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/FeedViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/LocalLibraryViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/AccountSessionViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/playback/crossfade/CrossfadeHost.kt",
            "src/main/java/com/music/bitchord/playback/crossfade/CrossfadePolicyHelpers.kt",
            "src/main/java/com/music/bitchord/playback/crossfade/CrossfadeAutoMixCoordinator.kt",
            "src/main/java/com/music/bitchord/playback/crossfade/CrossfadeRampEngine.kt",
            "src/main/java/com/music/bitchord/playback/crossfade/CrossfadeLoopMixBridge.kt",
            "src/main/java/com/music/bitchord/playback/crossfade/CrossfadeFilterRiders.kt",
            "src/main/java/com/music/bitchord/playback/PlaybackServiceListeners.kt",
            "src/main/java/com/music/bitchord/playback/PlaybackCrossfadeHost.kt",
            "src/main/java/com/music/bitchord/playback/PlaybackServiceSessionWiring.kt",
            "src/main/java/com/music/bitchord/playback/cache/AudioCachePolicy.kt",
            "src/main/java/com/music/bitchord/playback/cache/AudioCachePrefetch.kt",
            "src/main/java/com/music/bitchord/playback/cache/NextTrackPrefetchPolicy.kt",
            "src/main/java/com/music/bitchord/playback/audio/bitperfect/DacCapabilityStore.kt",
            "src/main/java/com/music/bitchord/playback/audio/bitperfect/BitPerfectStateHelpers.kt",
            "src/main/java/com/music/bitchord/playback/audio/bitperfect/BitPerfectVolumePolicy.kt",
            "src/main/java/com/music/bitchord/playback/audio/bitperfect/BitPerfectParkingAndLifecycle.kt",
            "src/main/java/com/music/bitchord/download/DownloadManifestStore.kt",
            "src/main/java/com/music/bitchord/download/DownloadIntegrityVerifier.kt",
            "src/main/java/com/music/bitchord/download/DownloadQueueManager.kt",
            "src/main/java/com/music/bitchord/data/local/LocalGroupPaths.kt",
            "src/main/java/com/music/bitchord/data/playlists/PlaylistSnapshotStore.kt",
            "src/main/java/com/music/bitchord/data/PlaylistSnapshotWorker.kt",
        )
        for (relative in expectedFiles) {
            val file = resolveAppFile(relative)
            assertTrue("Expected modularized file $relative to exist and be non-empty", file.length() > 0L)
        }
    }

    @Test
    fun materialIconsExtendedIsNotBundled() {
        val buildFiles = listOf(
            "app/build.gradle.kts",
            "sharedUi/build.gradle.kts",
            "tv/build.gradle.kts",
        )
        for (path in buildFiles) {
            val content = resolveRepoFile(path).readText()
            assertTrue(
                "$path should use material-icons-core + sharedUi local icons instead of material-icons-extended",
                !content.contains("material-icons-extended"),
            )
        }
    }

    private fun assertLineBudget(relativePath: String, maxLines: Int) {
        val file = resolveAppFile(relativePath)
        val lineCount = file.readLines().size
        assertTrue(
            "$relativePath has $lineCount lines, exceeding modularization budget of $maxLines lines. " +
                "Extract new logic into a focused helper or delegate instead of growing the monolith.",
            lineCount <= maxLines,
        )
    }

    private fun assertRepoLineBudget(relativeToRepo: String, maxLines: Int) {
        val file = resolveRepoFile(relativeToRepo)
        val lineCount = file.readLines().size
        assertTrue(
            "$relativeToRepo has $lineCount lines, exceeding modularization budget of $maxLines lines. " +
                "Extract new logic into a focused sibling file instead of growing the monolith.",
            lineCount <= maxLines,
        )
    }

    private fun resolveAppFile(relativeToApp: String): File {
        val candidates = listOf(
            File(relativeToApp),
            File("app/$relativeToApp"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativeToApp from working directory ${File(".").absolutePath}")
    }

    private fun resolveRepoFile(relativeToRepo: String): File {
        val candidates = listOf(
            File(relativeToRepo),
            File("../$relativeToRepo"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativeToRepo from working directory ${File(".").absolutePath}")
    }

    private fun resolveRepoDir(relativeToRepo: String): File {
        val candidates = listOf(
            File(relativeToRepo),
            File("../$relativeToRepo"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate directory $relativeToRepo from working directory ${File(".").absolutePath}")
    }

    private companion object {
        const val MAX_MAIN_ACTIVITY_LINES = 680
        const val MAX_SETTINGS_SHEET_LINES = 830
        const val MAX_DETAIL_SCREEN_LINES = 1_700
        const val MAX_MAIN_VIEW_MODEL_LINES = 1_500
        const val MAX_APP_PAGE_HOST_LINES = 600
        const val MAX_APP_SETTINGS_LINES = 1_500
        const val MAX_SETTINGS_SECTION_LINES = 700
        const val MAX_DETAIL_HEADERS_LINES = 750
        const val MAX_NOW_PLAYING_SCREEN_LINES = 700
        const val MAX_PLAYER_LYRICS_LINES = 1_150
        const val MAX_PLAYER_CONTROLS_LINES = 400
        const val MAX_TV_NOW_PLAYING_PARTS_LINES = 600
        const val MAX_TV_DIALOGS_LINES = 500
        const val MAX_PLAYBACK_SERVICE_LINES = 1_950
        const val MAX_CROSSFADE_CONTROLLER_LINES = 1_900
        const val MAX_BITPERFECT_OUTPUT_LINES = 2_350
        const val MAX_AUDIO_CACHE_LINES = 1_900
        const val MAX_DOWNLOADS_LINES = 2_050
        const val MAX_LOCAL_GROUPS_LINES = 1_300
        const val MAX_PLAYLIST_SNAPSHOT_CACHE_LINES = 1_650
        const val MAX_TRANSITION_PLANNER_LINES = 950
    }
}
