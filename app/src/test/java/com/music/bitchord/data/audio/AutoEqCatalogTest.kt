package com.music.bitchord.data.audio

import com.music.bitchord.playback.FilterKind
import com.music.bitchord.playback.MAX_PARAMETRIC_BANDS
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEqCatalogTest {

    private fun bundledAssetFile(): File {
        val candidates = listOf(
            File("src/main/assets/autoeq_profiles.bin"),
            File("app/src/main/assets/autoeq_profiles.bin"),
        )
        return candidates.first { it.isFile }
    }

    @Test
    fun `bundled AutoEq gzip asset parses thousands of valid real measured profiles`() {
        val asset = bundledAssetFile()
        assertTrue("Bundled AutoEq asset missing: ${asset.absolutePath}", asset.isFile)
        assertTrue("Bundled AutoEq asset unexpectedly large (${asset.length()} B)", asset.length() < 512 * 1024)

        val entries = asset.inputStream().use { AutoEqCatalog.parseGzipCatalogStream(it) }
        assertTrue("Expected >= 1000 real AutoEq entries, got ${entries.size}", entries.size >= 1_000)

        val ids = HashSet<String>(entries.size)
        for (entry in entries) {
            assertTrue("Duplicate entry ID: ${entry.id}", ids.add(entry.id))
            assertTrue("Blank model name for ${entry.id}", entry.name.isNotBlank())
            assertTrue("Blank source for ${entry.id}", entry.source.isNotBlank())
            assertTrue("Bundled entry must carry bands: ${entry.name}", entry.isBundledOffline)
            assertTrue("Preamp out of bounds on ${entry.name}", entry.preampDb in -24f..24f)
            assertTrue("Band count out of bounds on ${entry.name}", entry.bands.size in 1..MAX_PARAMETRIC_BANDS)
            for (band in entry.bands) {
                assertTrue("Freq out of bounds on ${entry.name}", band.frequencyHz in 20f..20_000f)
                assertTrue("Gain out of bounds on ${entry.name}", band.gainDb in -24f..24f)
                assertTrue("Q out of bounds on ${entry.name}", band.q in 0.1f..20f)
            }
        }

        // Verify iconic real measured benchmark headphones and IEMs are present with real curves.
        val hd600 = entries.firstOrNull { it.name.equals("Sennheiser HD 600", ignoreCase = true) }
        assertNotNull("Expected Sennheiser HD 600 in bundled AutoEq catalog", hd600)
        assertEquals(AutoEqCategory.OVER_EAR, hd600!!.category)
        val hd600Peq = hd600.toPeqProfile()
        assertEquals(hd600.id, hd600Peq.id)
        assertEquals(hd600.bands.size, hd600Peq.bands.size)
        assertTrue(hd600Peq.bands.any { it.kind == FilterKind.LOW_SHELF || it.kind == FilterKind.BELL })

        val xm5 = entries.firstOrNull { it.name.contains("WH-1000XM5", ignoreCase = true) }
        assertNotNull("Expected Sony WH-1000XM5 in bundled AutoEq catalog", xm5)

        val blessing3 = entries.firstOrNull { it.name.contains("Blessing 3", ignoreCase = true) }
        assertNotNull("Expected Moondrop Blessing 3 in bundled AutoEq catalog", blessing3)
        assertEquals(AutoEqCategory.IN_EAR, blessing3!!.category)
    }

    @Test
    fun `filterCatalog supports multi-token compact and category queries`() {
        val entries = bundledAssetFile().inputStream().use { AutoEqCatalog.parseGzipCatalogStream(it) }

        val hd600Compact = AutoEqCatalog.filterCatalog(entries, "hd600", AutoEqCategory.OVER_EAR)
        assertTrue("Expected compact query 'hd600' to match HD 600", hd600Compact.any { it.name.contains("HD 600") })
        assertTrue("Category filter leaked non over-ear", hd600Compact.all { it.category == AutoEqCategory.OVER_EAR })

        val multiToken = AutoEqCatalog.filterCatalog(entries, "moondrop blessing", AutoEqCategory.IN_EAR)
        assertTrue("Expected multi-token match for Moondrop Blessing", multiToken.any { it.name.contains("Blessing") })
        assertTrue(multiToken.all { it.category == AutoEqCategory.IN_EAR })

        val bySource = AutoEqCatalog.filterCatalog(entries, "oratory1990 hd 600", AutoEqCategory.ALL)
        assertTrue(bySource.any { it.source == "oratory1990" && it.name.contains("HD 600") })
    }

    @Test
    fun `parseAutoEqIndexMarkdown handles balanced parentheses and merges cleanly with bundled baseline`() {
        val sampleIndex = """
            # Index
            - [1MORE Aero (ANC On)](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20On)) by HypetheSonics on GRAS RA0045
            - [1MORE Fit Open Earbuds S50](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Fit%20Open%20Earbuds%20S50) by HypetheSonics on GRAS RA0045
            - [Sennheiser HD 600](./oratory1990/over-ear/Sennheiser%20HD%20600) by oratory1990
            - [Future Bud 2027 (Pro)](./SquigSite/earbud/Future%20Bud%202027%20(Pro)) by SquigSite
        """.trimIndent()

        val parsed = AutoEqCatalog.parseAutoEqIndexMarkdown(sampleIndex)
        assertEquals(4, parsed.size)

        val s50 = parsed.first { it.name == "1MORE Fit Open Earbuds S50" }
        assertEquals(AutoEqCategory.IN_EAR, s50.category)

        val aero = parsed.first { it.name == "1MORE Aero (ANC On)" }
        assertEquals(AutoEqCategory.IN_EAR, aero.category)
        assertEquals("HypetheSonics", aero.source)
        assertFalse(aero.isBundledOffline)
        assertEquals(
            "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20On)/1MORE%20Aero%20(ANC%20On)%20ParametricEQ.txt",
            AutoEqCatalog.buildRemoteParametricUrl(aero.remotePath!!),
        )
        assertNull(AutoEqCatalog.buildRemoteParametricUrl("../secret/path"))

        val bundled = bundledAssetFile().inputStream().use { AutoEqCatalog.parseGzipCatalogStream(it) }
        val merged = AutoEqCatalog.mergeCatalogs(bundled, parsed)
        // Bundled HD 600 stays offline-instant (not overwritten by remote-only stub).
        val mergedHd600 = merged.first { it.name.equals("Sennheiser HD 600", ignoreCase = true) }
        assertTrue(mergedHd600.isBundledOffline)
        // New remote-only model is appended cleanly.
        val futureBud = merged.firstOrNull { it.name == "Future Bud 2027 (Pro)" }
        assertNotNull(futureBud)
        assertEquals(AutoEqCategory.EARBUD, futureBud!!.category)
        assertFalse(futureBud.isBundledOffline)
    }
}
