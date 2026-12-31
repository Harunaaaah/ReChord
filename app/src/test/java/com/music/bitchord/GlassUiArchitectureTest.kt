package com.music.bitchord

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prevents visual regressions back to unstyled Material 3 overlays by enforcing ReChord's
 * 1-file-per-surface-family glass architecture across `:app` and `:sharedUi`.
 */
class GlassUiArchitectureTest {

    @Test
    fun allNonNowPlayingBottomSheetsUseUnifiedGlassBottomSheet() {
        val allowed = setOf(
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassBottomSheet.kt",
            "app/src/main/java/com/music/bitchord/ui/app/AppNowPlayingHost.kt",
        )
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])ModalBottomSheet\s*\("""),
            allowedRelativePaths = allowed,
        )
        assertTrue(
            "Raw ModalBottomSheet( calls found outside GlassBottomSheet.kt:\n${violations.joinToString("\n")}\n" +
                "Use ReChordGlassModalBottomSheet from com.music.bitchord.ui.components.glass instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun allDropdownMenusUseUnifiedGlassDropdownMenu() {
        val allowed = setOf(
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassMenu.kt",
        )
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])DropdownMenu\s*\("""),
            allowedRelativePaths = allowed,
        )
        assertTrue(
            "Raw DropdownMenu( calls found outside GlassMenu.kt:\n${violations.joinToString("\n")}\n" +
                "Use ReChordGlassDropdownMenu from com.music.bitchord.ui.components.glass instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun allAlertDialogsUseUnifiedGlassAlertDialog() {
        val allowed = setOf(
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassDialog.kt",
        )
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])AlertDialog\s*\("""),
            allowedRelativePaths = allowed,
        )
        assertTrue(
            "Raw AlertDialog( calls found outside GlassDialog.kt:\n${violations.joinToString("\n")}\n" +
                "Use ReChordGlassAlertDialog from com.music.bitchord.ui.components.glass instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun allCustomDialogsUseUnifiedGlassDialogContainer() {
        val allowed = setOf(
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassDialog.kt",
        )
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])Dialog\s*\("""),
            allowedRelativePaths = allowed,
        )
        assertTrue(
            "Raw Dialog( calls found outside GlassDialog.kt:\n${violations.joinToString("\n")}\n" +
                "Use ReChordGlassDialogContainer or ReChordGlassOverlayDialog from com.music.bitchord.ui.components.glass instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun allFilterAndAssistChipsUseUnifiedGlassChip() {
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])(FilterChip|AssistChip|SuggestionChip)\s*\("""),
            allowedRelativePaths = emptySet(),
        )
        assertTrue(
            "Raw Material chip calls found:\n${violations.joinToString("\n")}\n" +
                "Use ReChordGlassChip from com.music.bitchord.ui.components.glass instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun allButtonsUseUnifiedGlassButtons() {
        val allowed = setOf(
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassButtons.kt",
        )
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])(Button|OutlinedButton|TextButton|FilledTonalButton|ElevatedButton)\s*\("""),
            allowedRelativePaths = allowed,
        )
        assertTrue(
            "Raw Material button calls found outside GlassButtons.kt:\n${violations.joinToString("\n")}\n" +
                "Use ReChordPrimaryButton, ReChordGlassButton, or ReChordTextButton from com.music.bitchord.ui.components.glass instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun allInputsTogglesAndSlidersUseUnifiedGlassControls() {
        val allowed = setOf(
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassControls.kt",
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/glass/GlassToggles.kt",
        )
        val violations = findDisallowedCalls(
            pattern = Regex("""(?<![A-Za-z0-9_])(OutlinedTextField|TextField|Slider|Switch|Checkbox|RadioButton)\s*\("""),
            allowedRelativePaths = allowed,
        )
        assertTrue(
            "Raw Material input/toggle/slider calls found outside sharedUi/.../glass/:\n${violations.joinToString("\n")}\n" +
                "Use ReChordGlassTextField, IosSwitch, ReChordGlassCheckbox, or ReChordGlassSlider instead.",
            violations.isEmpty(),
        )
    }

    private fun findDisallowedCalls(
        pattern: Regex,
        allowedRelativePaths: Set<String>,
    ): List<String> {
        val repoRoot = resolveRepoRoot()
        val roots = listOf(
            "app/src/main/java",
            "sharedUi/src/jvmSharedMain/kotlin",
            "sharedUi/src/androidMain/kotlin",
            "sharedUi/src/jvmMain/kotlin",
        )
        val violations = mutableListOf<String>()
        var scannedFiles = 0
        for (relRoot in roots) {
            val dir = File(repoRoot, relRoot)
            if (!dir.exists()) continue
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    scannedFiles++
                    val relPath = file.relativeTo(repoRoot).path.replace(File.separatorChar, '/')
                    if (relPath in allowedRelativePaths) return@forEach
                    var state = LexState()
                    file.readLines().forEachIndexed { idx, raw ->
                        val (codeOnly, nextState) = stripCommentsAndStrings(raw, state)
                        state = nextState
                        if (pattern.containsMatchIn(codeOnly)) {
                            violations.add("$relPath:${idx + 1}: ${raw.trim()}")
                        }
                    }
                }
        }
        assertTrue("Expected GlassUiArchitectureTest to scan Kotlin source files", scannedFiles > 0)
        return violations.sorted()
    }

    private data class LexState(
        val inBlockComment: Boolean = false,
        val inTripleQuote: Boolean = false,
    )

    private fun stripCommentsAndStrings(line: String, start: LexState): Pair<String, LexState> {
        val out = StringBuilder(line.length)
        var i = 0
        var inBlock = start.inBlockComment
        var inTriple = start.inTripleQuote
        var inQuote = false
        while (i < line.length) {
            when {
                inBlock -> {
                    val end = line.indexOf("*/", i)
                    if (end < 0) return out.toString() to LexState(inBlockComment = true, inTripleQuote = false)
                    inBlock = false
                    i = end + 2
                }
                inTriple -> {
                    val end = line.indexOf("\"\"\"", i)
                    if (end < 0) return out.toString() to LexState(inBlockComment = false, inTripleQuote = true)
                    inTriple = false
                    i = end + 3
                }
                inQuote -> {
                    if (line[i] == '\\' && i + 1 < line.length) {
                        i += 2
                    } else if (line[i] == '"') {
                        inQuote = false
                        i++
                    } else {
                        i++
                    }
                }
                line[i] == '\'' -> {
                    i++
                    while (i < line.length) {
                        if (line[i] == '\\' && i + 1 < line.length) {
                            i += 2
                        } else if (line[i] == '\'') {
                            i++
                            break
                        } else {
                            i++
                        }
                    }
                }
                i + 2 < line.length && line[i] == '"' && line[i + 1] == '"' && line[i + 2] == '"' -> {
                    inTriple = true
                    i += 3
                }
                line[i] == '"' -> {
                    inQuote = true
                    i++
                }
                i + 1 < line.length && line[i] == '/' && line[i + 1] == '/' -> break
                i + 1 < line.length && line[i] == '/' && line[i + 1] == '*' -> {
                    inBlock = true
                    i += 2
                }
                else -> {
                    out.append(line[i])
                    i++
                }
            }
        }
        return out.toString() to LexState(inBlockComment = inBlock, inTripleQuote = inTriple)
    }

    @Test
    fun selectionBarsAvoidRecursiveLiquidGlass() {
        val repoRoot = resolveRepoRoot()
        val guardedFiles = listOf(
            "app/src/main/java/com/music/bitchord/ui/screens/detail/DetailTrackSelection.kt",
            "app/src/main/java/com/music/bitchord/ui/screens/local/LocalFolderChrome.kt",
        )
        val violations = mutableListOf<String>()
        for (rel in guardedFiles) {
            val file = File(repoRoot, rel)
            if (!file.isFile) continue
            var state = LexState()
            file.readLines().forEachIndexed { idx, line ->
                val (code, next) = stripCommentsAndStrings(line, state)
                state = next
                if (Regex("""\.liquidGlass\s*\(""").containsMatchIn(code)) {
                    violations += "$rel:${idx + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Selection bars live inside AppPageHost's layerBackdrop(appBackdrop) and must use " +
                "lightweightLiquidGlass instead of recursive Modifier.liquidGlass:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun songRowAndStickyHeadersStayTransparentOverAppAmbientBackdrop() {
        val repoRoot = resolveRepoRoot()
        val commonFile = File(
            repoRoot,
            "sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/components/Common.kt",
        )
        assertTrue("Expected Common.kt to exist", commonFile.isFile)
        val commonCode = stripFileCommentsAndStrings(commonFile)
        val songRowHeader = extractFunctionSignature(commonCode, "fun SongRow(")
        assertTrue(
            "SongRow must default rowBackground to Color.Transparent so History, Search, and other list " +
                "pages never paint opaque black bars over AppAmbientBackdrop.",
            Regex("""rowBackground\s*:\s*Color\s*=\s*Color\.Transparent""").containsMatchIn(songRowHeader),
        )
        val swipeBody = extractFunctionBody(commonCode, "fun SwipeToQueueBox(")
        assertTrue(
            "SwipeToQueueBox must not paint MaterialTheme.colorScheme.background over AppAmbientBackdrop " +
                "(QueueSwipeBackground already clips strictly to the exposed reveal strip).",
            !swipeBody.contains("colorScheme.background"),
        )

        val playbackSectionFile = File(
            repoRoot,
            "app/src/main/java/com/music/bitchord/ui/screens/settings/SettingsPlaybackSection.kt",
        )
        assertTrue("Expected SettingsPlaybackSection.kt to exist", playbackSectionFile.isFile)
        val playbackCode = stripFileCommentsAndStrings(playbackSectionFile)
        val pinnedBody = extractFunctionBody(playbackCode, "fun PinnedAudioFidelityScaffold(")
        assertTrue(
            "PinnedAudioFidelityScaffold is stacked in a Column (not overlaid) and must stay transparent " +
                "over AppAmbientBackdrop with no colorScheme.background or drawRect band.",
            !pinnedBody.contains("colorScheme.background") &&
                !pinnedBody.contains(".background(") &&
                !pinnedBody.contains("drawRect("),
        )
    }

    private fun extractFunctionSignature(code: String, marker: String): String {
        val start = code.indexOf(marker)
        assertTrue("Expected $marker in source file", start >= 0)
        var i = start + marker.length - 1 // points at '('
        var depth = 0
        while (i < code.length) {
            when (code[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return code.substring(start, i + 1)
                }
            }
            i++
        }
        error("Unbalanced parentheses for $marker")
    }

    private fun extractFunctionBody(code: String, marker: String): String {
        val sig = extractFunctionSignature(code, marker)
        val afterSig = code.indexOf(marker) + sig.length
        val openBrace = code.indexOf('{', startIndex = afterSig)
        assertTrue("Expected function body '{' for $marker", openBrace >= 0)
        var i = openBrace
        var depth = 0
        while (i < code.length) {
            when (code[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return code.substring(openBrace, i + 1)
                }
            }
            i++
        }
        error("Unbalanced braces for $marker")
    }

    private fun stripFileCommentsAndStrings(file: File): String {
        val out = StringBuilder()
        var state = LexState()
        for (raw in file.readLines()) {
            val (code, next) = stripCommentsAndStrings(raw, state)
            state = next
            out.append(code).append('\n')
        }
        return out.toString()
    }

    private fun resolveRepoRoot(): File {
        val cwd = File(System.getProperty("user.dir")).canonicalFile
        return if (File(cwd, "settings.gradle.kts").exists()) cwd else cwd.parentFile
    }
}
