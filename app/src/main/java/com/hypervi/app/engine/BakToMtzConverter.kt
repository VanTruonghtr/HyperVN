package com.hypervi.app.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Converts Xiaomi MIUI Backup (.bak) theme archives into standard .mtz ZIP archives.
 * MIUI .bak files start with a "MIUI BACKUP" header followed by a standard POSIX ustar TAR stream.
 */
object BakToMtzConverter {

    private val MIUI_HEADER = "MIUI BACKUP".toByteArray(StandardCharsets.US_ASCII)
    private val USTAR_MAGIC = "ustar".toByteArray(StandardCharsets.US_ASCII)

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

    private const val MAX_BAK_BYTES = 150L * 1024L * 1024L // 150 MB safety cap against OOM

    fun convert(bakFile: File, outMtz: File): ConvertResult {
        require(bakFile.isFile) { "Không tìm thấy tệp .bak nguồn" }
        require(bakFile.length() <= MAX_BAK_BYTES) { "Tệp .bak vượt quá giới hạn an toàn 150 MB" }
        val bytes = bakFile.readBytes()
        val ustarMagicOffset = indexOf(bytes, USTAR_MAGIC)
        require(ustarMagicOffset >= 257) { "Tệp không đúng định dạng MIUI Backup (.bak)" }

        var offset = ustarMagicOffset - 257
        val slotEntries = LinkedHashMap<String, ByteArray>()
        var title = bakFile.nameWithoutExtension

        while (offset >= 0 && offset + 512 <= bytes.size) {
            val header = bytes.copyOfRange(offset, offset + 512)
            if (header.all { it == 0.toByte() }) break

            val rawName = readCString(header, 0, 100)
            val prefix = readCString(header, 345, 155)
            val fullName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            val size = parseOctal(header, 124, 12)
            if (size < 0L || size > (bytes.size - offset - 512).toLong()) break

            val dataStart = offset + 512
            val dataEnd = (dataStart.toLong() + size).toInt().coerceAtMost(bytes.size)

            if (size > 0 && !fullName.contains("..")) {
                val payload = bytes.copyOfRange(dataStart, dataEnd)
                val normalized = fullName.replace('\\', '/')
                val contentIdx = normalized.indexOf(".data/content/")
                if (contentIdx >= 0 && normalized.endsWith(".mrc")) {
                    val rest = normalized.substring(contentIdx + ".data/content/".length)
                    val slot = rest.substringBefore('/')
                    if (slot.isNotBlank() && slot != "theme") {
                        slotEntries[slot] = payload
                    }
                } else if (normalized.contains(".data/meta/theme/") && normalized.endsWith(".mrm")) {
                    val parsed = MrmFileParser.parse(
                        jsonText = payload.toString(StandardCharsets.UTF_8),
                        mrmPath = normalized,
                        dataRoot = ".data",
                        fileSizeResolver = { 0L }
                    )
                    if (parsed != null) title = parsed.title
                }
            }

            val paddedSize = ((size + 511L) / 512L) * 512L
            val nextOffset = dataStart.toLong() + paddedSize
            if (nextOffset <= offset.toLong() || nextOffset > bytes.size.toLong()) break
            offset = nextOffset.toInt()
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

    private fun readCString(buf: ByteArray, start: Int, len: Int): String {
        val end = (start + len).coerceAtMost(buf.size)
        val out = ByteArrayOutputStream()
        for (i in start until end) {
            if (buf[i] == 0.toByte()) break
            out.write(buf[i].toInt())
        }
        return out.toString(StandardCharsets.UTF_8.name()).trim()
    }

    private fun parseOctal(buf: ByteArray, start: Int, len: Int): Long {
        val s = readCString(buf, start, len).trim()
        if (s.isEmpty()) return 0L
        return s.toLongOrNull(8) ?: 0L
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
