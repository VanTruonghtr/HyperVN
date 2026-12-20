package com.hypervi.app.engine

import java.io.BufferedInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Converts Xiaomi MIUI Backup (.bak) theme archives into standard .mtz ZIP archives.
 * Streams from disk and supports POSIX USTAR `prefix`, GNU `@LongLink`, and PAX headers.
 */
object BakToMtzConverter {

    private val MIUI_HEADER = "MIUI BACKUP".toByteArray(StandardCharsets.US_ASCII)
    private const val MAX_BAK_BYTES = 250L * 1024L * 1024L
    private const val MAX_HEADER_SCAN_BYTES = 65_536
    private const val MAX_ENTRY_BYTES = 64L * 1024L * 1024L

    data class ConvertResult(
        val outputFile: File,
        val title: String,
        val extractedModules: Int
    )

    fun isMiuiBackup(file: File): Boolean {
        if (!file.isFile || file.length() < 64) return false
        val head = ByteArray(64)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(head)
        }
        return indexOf(head, MIUI_HEADER) >= 0
    }

    fun convert(bakFile: File, outMtz: File): ConvertResult {
        require(bakFile.isFile) { "Không tìm thấy tệp .bak nguồn" }
        require(bakFile.length() <= MAX_BAK_BYTES) { "Tệp .bak vượt quá giới hạn an toàn 250 MB" }

        val probeLen = bakFile.length().coerceAtMost(MAX_HEADER_SCAN_BYTES.toLong()).toInt()
        val headProbe = ByteArray(probeLen)
        RandomAccessFile(bakFile, "r").use { raf ->
            raf.readFully(headProbe)
        }
        val tarStart = BakArchivePatcher.locateTarStart(headProbe)

        val slotEntries = LinkedHashMap<String, ByteArray>()
        var title = bakFile.nameWithoutExtension

        BufferedInputStream(bakFile.inputStream(), 64 * 1024).use { input ->
            var skip = tarStart.toLong()
            while (skip > 0L) {
                val s = input.skip(skip)
                if (s > 0L) skip -= s else if (input.read() < 0) break else skip--
            }

            while (true) {
                val meta = BakArchivePatcher.readNextTarEntryMeta(input) ?: break
                val normalized = BakArchivePatcher.normalizeTarPath(meta.fullName)
                val isRegular = BakArchivePatcher.isRegularFile(meta.typeFlag) && !normalized.contains("..")

                val contentIdx = if (isRegular) normalized.indexOf(".data/content/") else -1
                if (contentIdx >= 0 && normalized.endsWith(".mrc", ignoreCase = true) && meta.size in 1L..MAX_ENTRY_BYTES) {
                    val payload = BakArchivePatcher.readExactBytes(input, meta.size.toInt()) ?: break
                    if (!BakArchivePatcher.skipPadding(input, meta.size)) break
                    val rest = normalized.substring(contentIdx + ".data/content/".length)
                    val slot = rest.substringBefore('/')
                    if (slot.isNotBlank() && slot != "theme") {
                        slotEntries[slot] = payload
                    }
                } else if (isRegular && normalized.contains(".data/meta/theme/") && normalized.endsWith(".mrm", ignoreCase = true) && meta.size in 1L..(512L * 1024L)) {
                    val payload = BakArchivePatcher.readExactBytes(input, meta.size.toInt()) ?: break
                    if (!BakArchivePatcher.skipPadding(input, meta.size)) break
                    val parsed = MrmFileParser.parse(
                        jsonText = payload.toString(StandardCharsets.UTF_8),
                        mrmPath = normalized,
                        dataRoot = ".data",
                        fileSizeResolver = { 0L }
                    )
                    if (parsed != null) title = parsed.title
                } else {
                    if (!BakArchivePatcher.skipEntryDataAndPadding(input, meta.size)) break
                }
            }
        }

        require(slotEntries.isNotEmpty()) {
            "Không tìm thấy thành phần theme (.data/content/<slot>/<id>.mrc) trong tệp .bak"
        }

        outMtz.parentFile?.mkdirs()
        ZipOutputStream(outMtz.outputStream()).use { zos ->
            val descXml = buildDescriptionXml(title = title)
            zos.putNextEntry(ZipEntry("description.xml"))
            zos.write(descXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            for ((slot, payload) in slotEntries) {
                zos.putNextEntry(ZipEntry(slot))
                zos.write(payload)
                zos.closeEntry()
            }
        }

        return ConvertResult(
            outputFile = outMtz,
            title = title,
            extractedModules = slotEntries.size
        )
    }

    private fun buildDescriptionXml(title: String, author: String = "htr / HyperVN", version: String = "1.0"): String {
        val escTitle = FormatPlaceholderValidator.escapeXmlEntities(title)
        val escAuthor = FormatPlaceholderValidator.escapeXmlEntities(author)
        val escVersion = FormatPlaceholderValidator.escapeXmlEntities(version)
        return """
            <?xml version="1.0" encoding="utf-8"?>
            <theme>
                <title>$escTitle</title>
                <author>$escAuthor</author>
                <designer>$escAuthor</designer>
                <version>$escVersion</version>
                <uiVersion>17</uiVersion>
                <miuiAdapterVersion>3.3</miuiAdapterVersion>
            </theme>
        """.trimIndent() + "\n"
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
