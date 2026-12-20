package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.model.LocalizationProfile
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the built-in "HyperVN — Việt hóa Gốc HyperOS" stock-look theme package.
 * Intentionally emits ONLY theme_values.xml (LightTemplate) and optional nightmode/theme_values.xml
 * (DarkTemplate) with zero icon/wallpaper/font/lockstyle overrides so the phone keeps 100% of its
 * native HyperOS appearance while translating Settings, SystemUI, Control Center, Launcher, and
 * 16 more system applications into Vietnamese.
 */
object StockVietsubThemeBuilder {

    const val STOCK_LOCAL_ID = "hypervn_stock_vietsub_v1"
    const val STOCK_TITLE_VI = "HyperVN — Việt hóa Gốc HyperOS"
    const val STOCK_AUTHOR = "htr / HyperVN"
    const val STOCK_VERSION = "2.8.1"
    const val STOCK_MTZ_FILENAME = "HyperVN_Stock_Vietsub.mtz"

    data class StockThemeBuildResult(
        val localId: String,
        val title: String,
        val mrmJsonBytes: ByteArray,
        val mrcModulesByCode: Map<String, ByteArray>,
        val moduleCount: Int,
        val totalStrings: Int,
        val darkModeIncluded: Boolean
    )

    data class StockMtzBuildResult(
        val mtzBytes: ByteArray,
        val moduleCount: Int,
        val totalStrings: Int,
        val darkModeIncluded: Boolean
    )

    fun buildDataBundle(
        modules: List<LocalizationModulePack>,
        profile: LocalizationProfile?,
        includeDarkMode: Boolean = true
    ): StockThemeBuildResult {
        val activeModules = modules.filter { it.entries.isNotEmpty() }
        val mrcByCode = LinkedHashMap<String, ByteArray>()
        var totalStrings = 0

        for (pack in activeModules) {
            val outcome = MrcArchivePatcher.patchMrcBytes(
                originalMrcBytes = createEmptyZipBytes(),
                entries = pack.entries,
                includeDarkMode = includeDarkMode
            )
            mrcByCode[pack.resourceCode] = outcome.patchedZipBytes
            totalStrings += outcome.addedStrings
        }

        // Also populate the "theme" fallback slot with Settings strings so every HyperOS loader picks it up
        val settingsPack = activeModules.firstOrNull { it.packageName == "com.android.settings" }
        if (settingsPack != null && !mrcByCode.containsKey("theme")) {
            val fallbackOutcome = MrcArchivePatcher.patchMrcBytes(
                originalMrcBytes = createEmptyZipBytes(),
                entries = settingsPack.entries,
                includeDarkMode = includeDarkMode
            )
            mrcByCode["theme"] = fallbackOutcome.patchedZipBytes
        }

        val totalSize = mrcByCode.values.sumOf { it.size.toLong() }
        val uiVersion = profile?.uiVersion ?: 16
        val adapterVersion = profile?.adapterVersion ?: "3.2"
        val profileLabel = profile?.label ?: "HyperOS"
        val description = buildString {
            append("Chủ đề Việt hóa Gốc giữ nguyên 100% giao diện, biểu tượng, hình nền và phông chữ gốc của ")
            append(profileLabel)
            append(". Đã tích hợp sẵn ")
            append(activeModules.size)
            append(" ứng dụng hệ thống (")
            append(totalStrings)
            append(" chuỗi tiếng Việt, trọng tâm Cài đặt, SystemUI, Trung tâm điều khiển, Launcher")
            if (includeDarkMode) append(", hỗ trợ cả Sáng & Tối")
            append(").")
        }

        val subResources = JSONArray().apply {
            for (code in mrcByCode.keys) {
                put(
                    JSONObject().apply {
                        put("localId", STOCK_LOCAL_ID)
                        put("resourceCode", code)
                        put("extraMeta", JSONObject())
                        put("metaPath", JSONObject.NULL)
                        put("contentPath", JSONObject.NULL)
                    }
                )
            }
        }

        val mrmObj = JSONObject().apply {
            put("localId", STOCK_LOCAL_ID)
            put("onlineId", STOCK_LOCAL_ID)
            put("assemblyId", STOCK_LOCAL_ID)
            put("productId", STOCK_LOCAL_ID)
            put("hash", sha1Hex("$STOCK_LOCAL_ID|$STOCK_VERSION|$totalSize|$totalStrings"))
            put("platform", uiVersion)
            put("uiVersion", uiVersion)
            put("size", totalSize)
            put("updatedTime", System.currentTimeMillis())
            put("version", STOCK_VERSION)
            put("authors", localizedMap(STOCK_AUTHOR))
            put("designers", localizedMap(STOCK_AUTHOR))
            put("titles", localizedMap(STOCK_TITLE_VI))
            put("descriptions", localizedMap(description))
            put("builtInThumbnails", JSONObject().apply { put("fallback", JSONArray()) })
            put("builtInPreviews", JSONObject().apply { put("fallback", JSONArray()) })
            put("thumbnails", JSONArray())
            put("previews", JSONArray())
            put("parentResources", JSONArray())
            put("subResources", subResources)
            put("extraMeta", JSONObject())
            put("metaPath", JSONObject.NULL)
            put("contentPath", JSONObject.NULL)
            put("rightsPath", JSONObject.NULL)
            put("screenRatio", JSONObject.NULL)
            put("supportHomeSearchBar", false)
            put("packageVersion", JSONObject.NULL)
            put("packageName", JSONObject.NULL)
            put("officialIcons", true)
            put("iconsCount", JSONObject.NULL)
            put("fontWeight", JSONObject.NULL)
            put("price", 0)
            put("isBackUpVersion", false)
            put("themeType", 0)
            put("bought", true)
            put("check_bought", true)
            put("miuiAdapterVersion", adapterVersion)
        }

        return StockThemeBuildResult(
            localId = STOCK_LOCAL_ID,
            title = STOCK_TITLE_VI,
            mrmJsonBytes = mrmObj.toString(2).toByteArray(StandardCharsets.UTF_8),
            mrcModulesByCode = mrcByCode,
            moduleCount = activeModules.size,
            totalStrings = totalStrings,
            darkModeIncluded = includeDarkMode
        )
    }

    fun buildMtzBytes(
        modules: List<LocalizationModulePack>,
        profile: LocalizationProfile?,
        includeDarkMode: Boolean = true
    ): StockMtzBuildResult {
        val activeModules = modules.filter { it.entries.isNotEmpty() }
        val uiVersion = profile?.uiVersion ?: 16
        val adapterVersion = profile?.adapterVersion ?: "3.2"
        val profileLabel = profile?.label ?: "HyperOS"
        var totalStrings = 0

        val outBytes = ByteArrayOutputStream()
        ZipOutputStream(outBytes).use { zos ->
            val moduleArchives = LinkedHashMap<String, ByteArray>()
            for (pack in activeModules) {
                val outcome = MrcArchivePatcher.patchMrcBytes(
                    originalMrcBytes = createEmptyZipBytes(),
                    entries = pack.entries,
                    includeDarkMode = includeDarkMode
                )
                moduleArchives[pack.packageName] = outcome.patchedZipBytes
                totalStrings += outcome.addedStrings
            }

            val descText = "Gói chủ đề Việt hóa Gốc HyperOS ($profileLabel) — giữ nguyên giao diện gốc, " +
                "dịch sẵn ${activeModules.size} ứng dụng ($totalStrings chuỗi tiếng Việt)."
            val descXml = buildDescriptionXml(
                title = STOCK_TITLE_VI,
                author = STOCK_AUTHOR,
                version = STOCK_VERSION,
                uiVersion = uiVersion,
                adapterVersion = adapterVersion,
                description = descText
            )

            zos.putNextEntry(ZipEntry("description.xml").apply { time = 0L })
            zos.write(descXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            for ((pkgName, bytes) in moduleArchives) {
                zos.putNextEntry(ZipEntry(pkgName).apply { time = 0L })
                zos.write(bytes)
                zos.closeEntry()
            }
        }

        return StockMtzBuildResult(
            mtzBytes = outBytes.toByteArray(),
            moduleCount = activeModules.size,
            totalStrings = totalStrings,
            darkModeIncluded = includeDarkMode
        )
    }

    private fun localizedMap(value: String): JSONObject {
        return JSONObject().apply {
            put("vi_VN", value)
            put("en_US", value)
            put("zh_CN", value)
            put("fallback", value)
        }
    }

    private fun buildDescriptionXml(
        title: String,
        author: String,
        version: String,
        uiVersion: Int,
        adapterVersion: String,
        description: String
    ): String {
        val escTitle = FormatPlaceholderValidator.escapeXmlEntities(title)
        val escAuthor = FormatPlaceholderValidator.escapeXmlEntities(author)
        val escVersion = FormatPlaceholderValidator.escapeXmlEntities(version)
        val escAdapter = FormatPlaceholderValidator.escapeXmlEntities(adapterVersion)
        val escDesc = FormatPlaceholderValidator.escapeXmlEntities(description)
        return """
            <?xml version="1.0" encoding="utf-8"?>
            <theme>
                <title>$escTitle</title>
                <author>$escAuthor</author>
                <designer>$escAuthor</designer>
                <version>$escVersion</version>
                <uiVersion>$uiVersion</uiVersion>
                <miuiAdapterVersion>$escAdapter</miuiAdapterVersion>
                <description>$escDesc</description>
            </theme>
        """.trimIndent() + "\n"
    }

    private fun createEmptyZipBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { /* empty valid zip */ }
        return out.toByteArray()
    }

    private fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
