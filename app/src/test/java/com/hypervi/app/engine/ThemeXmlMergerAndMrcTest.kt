package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ThemeXmlMergerAndMrcTest {

    @Test
    fun mergePreservesOriginalColorAndDimenWhileInjectingEscapedVietnameseStrings() {
        val existingXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <MIUI_Theme_Values>
                <color name="accent_color">#FF0D84FF</color>
                <dimen name="card_radius">16dp</dimen>
                <bool name="dark_status_bar">true</bool>
                <string name="storage_summary_format">已使用 %1${'$'}s / %2${'$'}s</string>
                <string name="conflict_key">共 %1${'$'}s 和 %2${'$'}d 项</string>
            </MIUI_Theme_Values>
        """.trimIndent()

        val incoming = listOf(
            LocalizationEntry("display_settings_title", "Hiển thị & độ sáng"),
            LocalizationEntry("quote_label", "Cài đặt 'nhanh' <VIP>"),
            LocalizationEntry("storage_summary_format", "Đã dùng %1\$s / %2\$s"),
            // Mismatched placeholder count -> MUST be skipped to prevent SystemUI/Settings crash!
            LocalizationEntry("conflict_key", "Tổng %s mục")
        )

        val result = ThemeXmlMerger.merge(
            existingXml = existingXml,
            incomingEntries = incoming,
            templateName = ThemeXmlMerger.TEMPLATE_LIGHT
        )

        assertEquals(2, result.addedCount)
        assertEquals(1, result.updatedCount)
        assertEquals(3, result.preservedNonStringCount)
        assertEquals(listOf("conflict_key"), result.skippedPlaceholderMismatch)

        assertTrue(result.mergedXml.contains("<color name=\"accent_color\">#FF0D84FF</color>"))
        assertTrue(result.mergedXml.contains("<dimen name=\"card_radius\">16dp</dimen>"))
        assertTrue(result.mergedXml.contains("<bool name=\"dark_status_bar\">true</bool>"))
        assertTrue(result.mergedXml.contains("Hiển thị &amp; độ sáng"))
        assertTrue(result.mergedXml.contains("Cài đặt \\'nhanh\\' &lt;VIP&gt;"))

        // Re-parse merged XML to verify it is 100% well-formed XML
        val parsedBack = ThemeXmlMerger.parseEntries(result.mergedXml).associateBy { it.name }
        assertEquals("Hiển thị & độ sáng", parsedBack["display_settings_title"]?.value)
        assertEquals("Đã dùng %1\$s / %2\$s", parsedBack["storage_summary_format"]?.value)
        // Original Chinese conflict_key must remain untouched
        assertEquals("共 %1\$s 和 %2\$d 项", parsedBack["conflict_key"]?.value)
    }

    @Test
    fun mrcPatcherPreservesMamlManifestAndPatchesLightAndDarkTemplates() {
        val mamlContent = "<Lockscreen version=\"1\"><Text text=\"@time\"/></Lockscreen>"
        val lightXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <MIUI_Theme_Values>
                <color name="accent_color">#FF0D84FF</color>
            </MIUI_Theme_Values>
        """.trimIndent()

        val origZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("theme_values.xml"))
                zos.write(lightXml.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("lockscreen/advance/manifest.xml"))
                zos.write(mamlContent.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()

        val entries = listOf(
            LocalizationEntry("wifi_settings", "Wi-Fi"),
            LocalizationEntry("display_settings_title", "Hiển thị & độ sáng")
        )

        val outcome = MrcArchivePatcher.patchMrcBytes(
            originalMrcBytes = origZip,
            entries = entries,
            includeDarkMode = true
        )

        assertEquals(2, outcome.addedStrings)
        assertEquals(1, outcome.preservedNonStringCount)
        assertTrue(outcome.darkModePatched)

        val outLight = MrcArchivePatcher.readEntryText(outcome.patchedZipBytes, "theme_values.xml")
        val outDark = MrcArchivePatcher.readEntryText(outcome.patchedZipBytes, "nightmode/theme_values.xml")
        val outMaml = MrcArchivePatcher.readEntryText(outcome.patchedZipBytes, "lockscreen/advance/manifest.xml")

        assertNotNull(outLight)
        assertNotNull(outDark)
        assertEquals(mamlContent, outMaml)
        assertTrue(outLight!!.contains("#FF0D84FF"))
        assertTrue(outLight.contains("Hiển thị &amp; độ sáng"))
        assertTrue(outDark!!.contains("DarkTemplate"))
        assertTrue(outDark.contains("Hiển thị &amp; độ sáng"))
    }
}
