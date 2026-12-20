package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Patches a Xiaomi .mrc (ZIP) module archive in-memory:
 * - Preserves all existing assets (MAML manifest.xml, drawables, fonts, 9-patch PNGs) untouched.
 * - Merges Vietnamese <string> entries into theme_values.xml (LightTemplate).
 * - Optionally merges or creates nightmode/theme_values.xml (DarkTemplate) so Dark Mode stays localized.
 */
object MrcArchivePatcher {

    private const val LIGHT_THEME_VALUES = "theme_values.xml"
    private const val DARK_THEME_VALUES = "nightmode/theme_values.xml"

    data class MrcPatchOutcome(
        val patchedZipBytes: ByteArray,
        val addedStrings: Int,
        val updatedStrings: Int,
        val skippedKeys: List<String>,
        val preservedNonStringCount: Int,
        val darkModePatched: Boolean,
        val totalEntriesPreserved: Int
    )

    fun patchMrcBytes(
        originalMrcBytes: ByteArray,
        entries: List<LocalizationEntry>,
        includeDarkMode: Boolean = true,
        referenceChinaStrings: Map<String, String> = emptyMap()
    ): MrcPatchOutcome {
        val archiveEntries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(originalMrcBytes)).use { zis ->
            var zipEntry = zis.nextEntry
            while (zipEntry != null) {
                val name = zipEntry.name
                if (!zipEntry.isDirectory && !name.contains("..")) {
                    archiveEntries[name] = zis.readBytes()
                }
                zis.closeEntry()
                zipEntry = zis.nextEntry
            }
        }

        val existingLightXml = archiveEntries[LIGHT_THEME_VALUES]?.toString(StandardCharsets.UTF_8)
        val lightMerge = ThemeXmlMerger.merge(
            existingXml = existingLightXml,
            incomingEntries = entries,
            templateName = ThemeXmlMerger.TEMPLATE_LIGHT,
            referenceChinaStrings = referenceChinaStrings
        )
        archiveEntries[LIGHT_THEME_VALUES] = lightMerge.mergedXml.toByteArray(StandardCharsets.UTF_8)

        var darkPatched = false
        if (includeDarkMode) {
            val existingDarkXml = archiveEntries[DARK_THEME_VALUES]?.toString(StandardCharsets.UTF_8)
            val darkMerge = ThemeXmlMerger.merge(
                existingXml = existingDarkXml,
                incomingEntries = entries,
                templateName = ThemeXmlMerger.TEMPLATE_DARK,
                referenceChinaStrings = referenceChinaStrings
            )
            archiveEntries[DARK_THEME_VALUES] = darkMerge.mergedXml.toByteArray(StandardCharsets.UTF_8)
            darkPatched = true
        }

        val outBytes = ByteArrayOutputStream()
        ZipOutputStream(outBytes).use { zos ->
            for ((name, bytes) in archiveEntries) {
                val entry = ZipEntry(name).apply {
                    time = 0L
                }
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }

        return MrcPatchOutcome(
            patchedZipBytes = outBytes.toByteArray(),
            addedStrings = lightMerge.addedCount,
            updatedStrings = lightMerge.updatedCount,
            skippedKeys = lightMerge.skippedPlaceholderMismatch,
            preservedNonStringCount = lightMerge.preservedNonStringCount,
            darkModePatched = darkPatched,
            totalEntriesPreserved = archiveEntries.size
        )
    }

    fun readEntryText(mrcBytes: ByteArray, entryPath: String): String? {
        ZipInputStream(ByteArrayInputStream(mrcBytes)).use { zis ->
            var zipEntry = zis.nextEntry
            while (zipEntry != null) {
                if (zipEntry.name == entryPath) {
                    return zis.readBytes().toString(StandardCharsets.UTF_8)
                }
                zis.closeEntry()
                zipEntry = zis.nextEntry
            }
        }
        return null
    }
}
