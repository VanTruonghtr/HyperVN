package com.hypervi.app.engine

import android.content.Context
import com.hypervi.app.model.LocalizationModulePack
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 3-layer HyperOS Theme & MAML translator (comparable to ToolProMax and beyond):
 * 1) Translates Chinese literals inside MAML XMLs (lockstyle, clock_2x4, clock_3x4, aod)
 *    using a fault-tolerant scanner that safely handles duplicate XML attributes created by
 *    Chinese theme authors without breaking #var/@var expressions or image src paths.
 * 2) Translates .mrm JSON metadata (titles & descriptions) while keeping IDs/hashes intact.
 * 3) Translates standalone .mtz bundles directly in memory.
 */
class MamlThemeTranslator(dictionary: Map<String, String>) {

    private val sortedEntries: List<Pair<String, String>> = dictionary.entries
        .sortedByDescending { it.key.length }
        .map { it.key to it.value }
    private val exactMap: Map<String, String> = dictionary

    data class MamlPatchResult(
        val patchedZipBytes: ByteArray,
        val xmlFilesPatched: Int,
        val stringsTranslated: Int,
        val skippedNonZip: Boolean = false
    )

    data class MtzTranslateResult(
        val outputBytes: ByteArray,
        val mamlStringsTranslated: Int,
        val systemStringsInjected: Int,
        val patchedModuleCount: Int
    )

    fun translateLiteral(
        input: String,
        extraTranslations: Map<String, String> = emptyMap()
    ): Pair<String, Int> {
        if (input.isEmpty() || !containsChinese(input)) return input to 0
        extraTranslations[input]?.let { return it to 1 }
        exactMap[input]?.let { return it to 1 }

        var out = input
        var hits = 0
        if (extraTranslations.isNotEmpty()) {
            for ((k, v) in extraTranslations.entries.sortedByDescending { it.key.length }) {
                if (out.contains(k)) {
                    out = out.replace(k, v)
                    hits++
                }
            }
        }
        for ((k, v) in sortedEntries) {
            if (out.contains(k)) {
                out = out.replace(k, v)
                hits++
            }
        }
        return out to hits
    }

    /**
     * Collects Chinese text literals inside an XML document that still contain CJK characters
     * after applying the offline dictionary, so OnlineZhViTranslator can translate them in 1 batch.
     */
    fun collectUnmatchedChineseFromXml(xmlText: String): Set<String> {
        if (!containsChinese(xmlText)) return emptySet()
        val unmatched = LinkedHashSet<String>()
        val noComments = COMMENT_REGEX.replace(xmlText, "")

        ATTR_REGEX.findAll(noComments).forEach { m ->
            val attrName = m.groupValues[1]
            val rawVal = m.groupValues[3]
            if (!containsChinese(rawVal)) return@forEach
            if (attrName == "textExp" || attrName == "expression") {
                SINGLE_QUOTED_REGEX.findAll(rawVal).forEach { sq ->
                    val decoded = unescapeXml(sq.groupValues[1])
                    val (tr, _) = translateLiteral(decoded)
                    if (containsChinese(tr) && decoded.length in 1..120) {
                        unmatched.add(decoded)
                    }
                }
            } else {
                val decoded = unescapeXml(rawVal)
                val (tr, _) = translateLiteral(decoded)
                if (containsChinese(tr) && decoded.length in 1..120) {
                    unmatched.add(decoded)
                }
            }
        }

        ELEMENT_TEXT_REGEX.findAll(noComments).forEach { m ->
            val txt = m.groupValues[1].trim()
            if (containsChinese(txt) && !txt.contains("<![CDATA[")) {
                val decoded = unescapeXml(txt)
                val (tr, _) = translateLiteral(decoded)
                if (containsChinese(tr) && decoded.length in 1..120) {
                    unmatched.add(decoded)
                }
            }
        }
        return unmatched
    }

    fun collectUnmatchedChineseFromMrc(mrcBytes: ByteArray): Set<String> {
        if (!looksLikeZip(mrcBytes)) return emptySet()
        val out = LinkedHashSet<String>()
        runCatching {
            ZipInputStream(ByteArrayInputStream(mrcBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".xml", ignoreCase = true) && !entry.name.contains("..")) {
                        val txt = zis.readBytes().toString(StandardCharsets.UTF_8)
                        out.addAll(collectUnmatchedChineseFromXml(txt))
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return out
    }

    fun collectUnmatchedChineseFromMtz(mtzBytes: ByteArray): Set<String> {
        if (!looksLikeZip(mtzBytes)) return emptySet()
        val out = LinkedHashSet<String>()
        runCatching {
            ZipInputStream(ByteArrayInputStream(mtzBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && !entry.name.contains("..")) {
                        val bytes = zis.readBytes()
                        if (entry.name.equals("description.xml", ignoreCase = true)) {
                            out.addAll(collectUnmatchedChineseFromXml(bytes.toString(StandardCharsets.UTF_8)))
                        } else if (entry.name.substringAfterLast('/') in MAML_MODULE_CODES && looksLikeZip(bytes)) {
                            out.addAll(collectUnmatchedChineseFromMrc(bytes))
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return out
    }

    /**
     * Translates Chinese literals inside an XML document while preserving comments,
     * XML structure, #var/@var expressions, and malformed duplicate attributes safely.
     */
    fun translateXml(
        xmlText: String,
        extraTranslations: Map<String, String> = emptyMap()
    ): Pair<String, Int> {
        if (!containsChinese(xmlText)) return xmlText to 0

        var changes = 0
        // Split around XML comments so comments stay untouched
        val tokens = COMMENT_SPLIT_REGEX.split(xmlText)
        val comments = COMMENT_REGEX.findAll(xmlText).map { it.value }.toList()
        val rebuilt = StringBuilder(xmlText.length + 128)

        for (i in tokens.indices) {
            var segment = tokens[i]
            if (containsChinese(segment)) {
                segment = ATTR_REGEX.replace(segment) { m ->
                    val name = m.groupValues[1]
                    val quote = m.groupValues[2]
                    val rawVal = m.groupValues[3]
                    if (!containsChinese(rawVal)) return@replace m.value

                    val newRawVal = if (name == "textExp" || name == "expression") {
                        SINGLE_QUOTED_REGEX.replace(rawVal) { sq ->
                            val decoded = unescapeXml(sq.groupValues[1])
                            val (tr, h) = translateLiteral(decoded, extraTranslations)
                            if (h > 0) {
                                changes += h
                                "'${escapeXmlAttr(tr).replace("'", "")}'"
                            } else {
                                sq.value
                            }
                        }
                    } else {
                        val decoded = unescapeXml(rawVal)
                        val (tr, h) = translateLiteral(decoded, extraTranslations)
                        if (h > 0) {
                            changes += h
                            escapeXmlAttr(tr)
                        } else {
                            rawVal
                        }
                    }
                    "$name=$quote$newRawVal$quote"
                }

                segment = ELEMENT_TEXT_REGEX.replace(segment) { m ->
                    val inner = m.groupValues[1]
                    if (!containsChinese(inner) || inner.contains("<![CDATA[")) {
                        return@replace m.value
                    }
                    val trimmed = inner.trim()
                    val decoded = unescapeXml(trimmed)
                    val (tr, h) = translateLiteral(decoded, extraTranslations)
                    if (h > 0) {
                        changes += h
                        val leading = inner.substringBefore(trimmed)
                        val trailing = inner.substringAfter(trimmed)
                        ">$leading${escapeXmlText(tr)}$trailing<"
                    } else {
                        m.value
                    }
                }
            }
            rebuilt.append(segment)
            if (i < comments.size) {
                rebuilt.append(comments[i])
            }
        }
        return rebuilt.toString() to changes
    }

    fun patchMamlMrcBytes(
        originalMrcBytes: ByteArray,
        extraTranslations: Map<String, String> = emptyMap()
    ): MamlPatchResult {
        if (!looksLikeZip(originalMrcBytes)) {
            return MamlPatchResult(
                patchedZipBytes = originalMrcBytes,
                xmlFilesPatched = 0,
                stringsTranslated = 0,
                skippedNonZip = true
            )
        }

        val archiveEntries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(originalMrcBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && !entry.name.contains("..")) {
                    archiveEntries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        var xmlPatched = 0
        var totalTranslated = 0
        for (name in archiveEntries.keys.toList()) {
            if (!name.endsWith(".xml", ignoreCase = true)) continue
            val origBytes = archiveEntries[name] ?: continue
            val origText = origBytes.toString(StandardCharsets.UTF_8)
            val (newText, count) = translateXml(origText, extraTranslations)
            if (count > 0) {
                archiveEntries[name] = newText.toByteArray(StandardCharsets.UTF_8)
                xmlPatched++
                totalTranslated += count
            }
        }

        if (totalTranslated == 0) {
            return MamlPatchResult(
                patchedZipBytes = originalMrcBytes,
                xmlFilesPatched = 0,
                stringsTranslated = 0
            )
        }

        val outBytes = ByteArrayOutputStream()
        ZipOutputStream(outBytes).use { zos ->
            for ((name, bytes) in archiveEntries) {
                val entry = ZipEntry(name).apply { time = 0L }
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return MamlPatchResult(
            patchedZipBytes = outBytes.toByteArray(),
            xmlFilesPatched = xmlPatched,
            stringsTranslated = totalTranslated
        )
    }

    fun translateMrmMetadata(
        mrmBytes: ByteArray,
        extraTranslations: Map<String, String> = emptyMap()
    ): Pair<ByteArray, Boolean> {
        val text = mrmBytes.toString(StandardCharsets.UTF_8).trimStart('\uFEFF')
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return mrmBytes to false
        var changed = false

        val titles = obj.optJSONObject("titles")
        if (titles != null) {
            val rawTitle = titles.optString("vi_VN").takeIf { it.isNotBlank() && !containsChinese(it) }
                ?: titles.optString("zh_CN").takeIf { it.isNotBlank() }
                ?: titles.optString("fallback").takeIf { it.isNotBlank() }
            if (rawTitle != null && containsChinese(rawTitle)) {
                val (tr, h) = translateLiteral(rawTitle, extraTranslations)
                if (h > 0 && tr != rawTitle) {
                    titles.put("vi_VN", tr)
                    titles.put("en_US", tr)
                    titles.put("zh_CN", tr)
                    titles.put("fallback", tr)
                    changed = true
                }
            }
        }

        val descriptions = obj.optJSONObject("descriptions")
        if (descriptions != null) {
            val rawDesc = descriptions.optString("zh_CN").takeIf { it.isNotBlank() }
                ?: descriptions.optString("fallback").takeIf { it.isNotBlank() }
            if (rawDesc != null && containsChinese(rawDesc)) {
                val (tr, h) = translateLiteral(rawDesc, extraTranslations)
                if (h > 0 && tr != rawDesc) {
                    descriptions.put("vi_VN", tr)
                    descriptions.put("zh_CN", tr)
                    descriptions.put("fallback", tr)
                    changed = true
                }
            }
        }

        return if (changed) {
            obj.toString(2).toByteArray(StandardCharsets.UTF_8) to true
        } else {
            mrmBytes to false
        }
    }

    /**
     * Translates a standalone Xiaomi .mtz package:
     * - description.xml title/description
     * - Nested MAML modules (lockstyle, clock_2x4, clock_3x4, aod)
     * - Injects system Vietnamese strings into nested system modules
     */
    fun translateMtzBytes(
        mtzBytes: ByteArray,
        systemPacks: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        extraTranslations: Map<String, String> = emptyMap()
    ): MtzTranslateResult {
        val packByPkg = systemPacks.associateBy { it.packageName }
        val packByCode = systemPacks.associateBy { it.resourceCode }
        val archiveEntries = LinkedHashMap<String, ByteArray>()

        ZipInputStream(ByteArrayInputStream(mtzBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && !entry.name.contains("..")) {
                    archiveEntries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        var mamlStrings = 0
        var systemStrings = 0
        var patchedModules = 0

        for (name in archiveEntries.keys.toList()) {
            val bytes = archiveEntries[name] ?: continue
            if (name.equals("description.xml", ignoreCase = true)) {
                val (newXml, count) = translateXml(bytes.toString(StandardCharsets.UTF_8), extraTranslations)
                if (count > 0) {
                    archiveEntries[name] = newXml.toByteArray(StandardCharsets.UTF_8)
                    mamlStrings += count
                }
                continue
            }

            val base = name.substringAfterLast('/')
            if (base in MAML_MODULE_CODES && looksLikeZip(bytes)) {
                val res = patchMamlMrcBytes(bytes, extraTranslations)
                if (res.stringsTranslated > 0) {
                    archiveEntries[name] = res.patchedZipBytes
                    mamlStrings += res.stringsTranslated
                    patchedModules++
                }
                continue
            }

            val matchedPack = packByPkg[base] ?: packByCode[base]
            if (matchedPack != null && looksLikeZip(bytes)) {
                val res = MrcArchivePatcher.patchMrcBytes(bytes, matchedPack.entries, includeDarkMode)
                archiveEntries[name] = res.patchedZipBytes
                systemStrings += res.addedStrings
                patchedModules++
            }
        }

        val outBytes = ByteArrayOutputStream()
        ZipOutputStream(outBytes).use { zos ->
            for ((name, bytes) in archiveEntries) {
                val entry = ZipEntry(name).apply { time = 0L }
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return MtzTranslateResult(
            outputBytes = outBytes.toByteArray(),
            mamlStringsTranslated = mamlStrings,
            systemStringsInjected = systemStrings,
            patchedModuleCount = patchedModules
        )
    }

    companion object {
        val MAML_MODULE_CODES = setOf("lockstyle", "clock_2x4", "clock_3x4", "aod")
        private val ZH_REGEX = Regex("[\\u4E00-\\u9FFF]")
        private val COMMENT_REGEX = Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL))
        private val COMMENT_SPLIT_REGEX = Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL))
        private val ATTR_REGEX = Regex(
            """\b(text|format|title|summary|label|default|value|values|textExp|expression|contentDescription)\s*=\s*(["'])(.*?)\2""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        private val SINGLE_QUOTED_REGEX = Regex("'([^']*)'")
        private val ELEMENT_TEXT_REGEX = Regex(""">([^<]+)<""")

        fun containsChinese(text: String?): Boolean {
            return !text.isNullOrEmpty() && ZH_REGEX.containsMatchIn(text)
        }

        fun looksLikeZip(bytes: ByteArray): Boolean {
            return bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        }

        fun fromAssets(context: Context): MamlThemeTranslator {
            val dict = LinkedHashMap<String, String>()
            runCatching {
                val jsonText = context.assets.open("vi/maml_zh_vi.json")
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
                val obj = JSONObject(jsonText)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotEmpty()) {
                        dict[k] = v
                    }
                }
            }
            return MamlThemeTranslator(dict)
        }

        private fun unescapeXml(s: String): String {
            return s
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
        }

        private fun escapeXmlText(s: String): String {
            return s
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
        }

        private fun escapeXmlAttr(s: String): String {
            return escapeXmlText(s).replace("\"", "&quot;")
        }
    }
}
