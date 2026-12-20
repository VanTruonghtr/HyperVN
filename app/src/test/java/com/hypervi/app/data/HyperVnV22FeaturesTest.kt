package com.hypervi.app.data

import com.hypervi.app.engine.FormatPlaceholderValidator
import com.hypervi.app.engine.ThemeXmlMerger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class HyperVnV22FeaturesTest {

    @Test
    fun semverComparisonDetectsNewerReleasesCorrectly() {
        assertTrue(AppUpdateChecker.isNewerVersion("2.2.0", "2.1.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("v2.2.1", "2.2.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("2.10.0", "2.2.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("3.0.0-beta1", "2.9.9"))
        assertFalse(AppUpdateChecker.isNewerVersion("2.2.0", "2.2.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("2.1.9", "2.2.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("v2.2.0", "2.2.0"))
    }

    @Test
    fun otaSha256VerificationMatchesCaseInsensitivelyAndRejectsMismatch() {
        val sample = "hypervn-vi-pack-test".toByteArray(StandardCharsets.UTF_8)
        val expected = OtaPackUpdater.sha256Hex(sample)
        assertEquals(64, expected.length)
        assertTrue(OtaPackUpdater.verifySha256(sample, expected))
        assertTrue(OtaPackUpdater.verifySha256(sample, expected.uppercase()))
        assertTrue(OtaPackUpdater.verifySha256(sample, null))
        assertTrue(OtaPackUpdater.verifySha256(sample, "   "))
        assertFalse(OtaPackUpdater.verifySha256(sample, "0".repeat(64)))
    }

    @Test
    fun allBundledVietnameseXmlPacksParseCleanlyWithExpandedCoverage() {
        val candidates = listOf(
            File("src/main/assets/vi"),
            File("app/src/main/assets/vi")
        )
        val viRoot = candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate assets/vi directory from ${File(".").absolutePath}")

        val xmlFiles = viRoot.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".xml") }
            .sortedBy { it.path }
            .toList()

        assertEquals("Expected 22 bundled Vietnamese XML files", 22, xmlFiles.size)

        var totalStrings = 0
        var settingsStrings = 0
        for (file in xmlFiles) {
            val content = file.readText(StandardCharsets.UTF_8)
            val entries = ThemeXmlMerger.parseEntries(content)
            assertTrue("XML file ${file.name} should not be empty", entries.isNotEmpty())
            val uniqueNames = entries.map { it.name }.toSet()
            assertEquals("Duplicate keys found in ${file.path}", entries.size, uniqueNames.size)
            for (entry in entries) {
                assertTrue(
                    "Invalid format placeholder in ${file.name}:${entry.name} -> ${entry.value}",
                    FormatPlaceholderValidator.isValidStandalone(entry.value)
                )
            }
            if (file.path.replace('\\', '/').endsWith("common/com.android.settings.xml")) {
                settingsStrings = entries.size
            }
            totalStrings += entries.size
        }

        val manifestFile = File(viRoot, "packs_manifest.json")
        val manifest = JSONObject(manifestFile.readText(StandardCharsets.UTF_8))
        val modules = manifest.getJSONArray("modules")
        assertEquals("Expected 20 modules in packs_manifest.json", 20, modules.length())
        for (i in 0 until modules.length()) {
            val m = modules.getJSONObject(i)
            val baseAsset = m.getString("baseAsset").removePrefix("vi/")
            assertTrue("Missing baseAsset $baseAsset", File(viRoot, baseAsset).isFile)
            val overlays = m.optJSONObject("profileOverlays")
            if (overlays != null) {
                val keys = overlays.keys()
                while (keys.hasNext()) {
                    val path = overlays.getString(keys.next()).removePrefix("vi/")
                    assertTrue("Missing overlay $path", File(viRoot, path).isFile)
                }
            }
        }

        assertTrue("Expected com.android.settings.xml >= 480 strings, got $settingsStrings", settingsStrings >= 480)
        assertTrue("Expected expanded dictionary >= 1500 strings, got $totalStrings", totalStrings >= 1500)
    }
}
