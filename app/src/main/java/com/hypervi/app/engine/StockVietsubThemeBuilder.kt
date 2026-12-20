package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.model.LocalizationProfile
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the built-in "HyperVN — Việt hóa Gốc HyperOS" stock-look theme package.
 * Intentionally emits ONLY theme_values.xml (LightTemplate) and optional nightmode/theme_values.xml
 * (DarkTemplate) with zero icon/wallpaper/font/lockstyle overrides so the phone keeps 100% of its
 * native HyperOS appearance while translating Settings, SystemUI, Control Center, Launcher, and
 * 16 more system applications into Vietnamese.
 *
 * Matches real HyperOS Theme Manager .data schema:
 * - Parent .mrm has onlineId = null (pure local resource, prevents online lookup "can't load rsc").
 * - No circular "theme" self-entry in subResources.
 * - Every subResource gets a unique deterministic UUID localId plus its own meta/<code>/<uuid>.mrm
 *   alongside content/<code>/<uuid>.mrc so Theme Manager loads every module cleanly.
 */
object StockVietsubThemeBuilder {

    const val STOCK_LOCAL_ID = "hypervn_stock_vietsub_v1"
    const val STOCK_TITLE_VI = "HyperVN — Việt hóa Gốc HyperOS"
    const val STOCK_AUTHOR = "htr / HyperVN"
    const val STOCK_VERSION = "2.9.1"
    const val STOCK_MTZ_FILENAME = "HyperVN_Stock_Vietsub.mtz"

    data class StagedSubModule(
        val resourceCode: String,
        val subLocalId: String,
        val mrcFile: File,
        val mrmFile: File,
        val mrcSize: Long,
        val mrcSha1: String
    )

    data class StagedThemeBundle(
        val localId: String,
        val title: String,
        val author: String,
        val version: String,
        val uiVersion: Int,
        val adapterVersion: String,
        val mrmFile: File,
        val mrmSha1: String,
        val totalMrcSize: Long,
        val totalStrings: Int,
        val mamlStringsTranslated: Int = 0,
        val subModules: List<StagedSubModule>
    )

    data class BuiltSubModule(
        val resourceCode: String,
        val subLocalId: String,
        val mrcBytes: ByteArray,
        val mrmJsonBytes: ByteArray
    )

    data class StockThemeBuildResult(
        val localId: String,
        val title: String,
        val mrmJsonBytes: ByteArray,
        val mrcModulesByCode: Map<String, ByteArray>,
        val subModules: List<BuiltSubModule>,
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

    fun deterministicSubLocalId(parentLocalId: String, resourceCode: String): String {
        return UUID.nameUUIDFromBytes("$parentLocalId:$resourceCode".toByteArray(StandardCharsets.UTF_8)).toString()
    }

    fun buildSubResourceMrmBytes(
        parentLocalId: String,
        subLocalId: String,
        resourceCode: String,
        mrcBytes: ByteArray,
        title: String,
        author: String = STOCK_AUTHOR,
        version: String = STOCK_VERSION,
        uiVersion: Int = 16,
        adapterVersion: String = "3.2",
        updatedTime: Long = System.currentTimeMillis()
    ): ByteArray {
        return buildSubResourceMrmBytes(
            parentLocalId = parentLocalId,
            subLocalId = subLocalId,
            resourceCode = resourceCode,
            mrcSize = mrcBytes.size.toLong(),
            mrcSha1 = sha1Hex(mrcBytes),
            title = title,
            author = author,
            version = version,
            uiVersion = uiVersion,
            adapterVersion = adapterVersion,
            updatedTime = updatedTime
        )
    }

    fun buildSubResourceMrmBytes(
        parentLocalId: String,
        subLocalId: String,
        resourceCode: String,
        mrcSize: Long,
        mrcSha1: String,
        title: String,
        author: String = STOCK_AUTHOR,
        version: String = STOCK_VERSION,
        uiVersion: Int = 16,
        adapterVersion: String = "3.2",
        updatedTime: Long = System.currentTimeMillis()
    ): ByteArray {
        val parentResources = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("localId", parentLocalId)
                    put("resourceCode", "theme")
                    put("extraMeta", JSONObject())
                    put("metaPath", JSONObject.NULL)
                    put("contentPath", JSONObject.NULL)
                }
            )
        }
        val obj = JSONObject().apply {
            put("localId", subLocalId)
            put("onlineId", JSONObject.NULL)
            put("assemblyId", parentLocalId)
            put("productId", JSONObject.NULL)
            put("hash", mrcSha1)
            put("platform", uiVersion)
            put("uiVersion", uiVersion)
            put("size", mrcSize)
            put("updatedTime", updatedTime)
            put("version", version)
            put("authors", localizedMap(author))
            put("designers", localizedMap(author))
            put("titles", localizedMap("$title ($resourceCode)"))
            put("descriptions", localizedMap(""))
            put("builtInThumbnails", JSONObject().apply { put("fallback", JSONArray()) })
            put("builtInPreviews", JSONObject().apply { put("fallback", JSONArray()) })
            put("thumbnails", JSONArray())
            put("previews", JSONArray())
            put("parentResources", parentResources)
            put("subResources", JSONArray())
            put("extraMeta", JSONObject())
            put("metaPath", JSONObject.NULL)
            put("contentPath", JSONObject.NULL)
            put("rightsPath", JSONObject.NULL)
            put("screenRatio", JSONObject.NULL)
            put("supportHomeSearchBar", false)
            put("packageVersion", JSONObject.NULL)
            put("packageName", JSONObject.NULL)
            put("officialIcons", false)
            put("iconsCount", JSONObject.NULL)
            put("fontWeight", JSONObject.NULL)
            put("price", 0)
            put("isBackUpVersion", false)
            put("themeType", 0)
            put("bought", true)
            put("check_bought", true)
            put("miuiAdapterVersion", adapterVersion)
        }
        return obj.toString(2).toByteArray(StandardCharsets.UTF_8)
    }

    fun buildDataBundle(
        modules: List<LocalizationModulePack>,
        profile: LocalizationProfile?,
        includeDarkMode: Boolean = true
    ): StockThemeBuildResult {
        val activeModules = modules.filter { it.entries.isNotEmpty() && it.resourceCode != "theme" }
        val mrcByCode = LinkedHashMap<String, ByteArray>()
        val subModules = mutableListOf<BuiltSubModule>()
        var totalStrings = 0

        val uiVersion = profile?.uiVersion ?: 16
        val adapterVersion = profile?.adapterVersion ?: "3.2"
        val profileLabel = profile?.label ?: "HyperOS"
        val now = System.currentTimeMillis()

        for (pack in activeModules) {
            val outcome = MrcArchivePatcher.patchMrcBytes(
                originalMrcBytes = createEmptyZipBytes(),
                entries = pack.entries,
                includeDarkMode = includeDarkMode
            )
            val subId = deterministicSubLocalId(STOCK_LOCAL_ID, pack.resourceCode)
            val subMrmBytes = buildSubResourceMrmBytes(
                parentLocalId = STOCK_LOCAL_ID,
                subLocalId = subId,
                resourceCode = pack.resourceCode,
                mrcBytes = outcome.patchedZipBytes,
                title = STOCK_TITLE_VI,
                author = STOCK_AUTHOR,
                version = STOCK_VERSION,
                uiVersion = uiVersion,
                adapterVersion = adapterVersion,
                updatedTime = now
            )
            mrcByCode[pack.resourceCode] = outcome.patchedZipBytes
            subModules.add(
                BuiltSubModule(
                    resourceCode = pack.resourceCode,
                    subLocalId = subId,
                    mrcBytes = outcome.patchedZipBytes,
                    mrmJsonBytes = subMrmBytes
                )
            )
            totalStrings += outcome.addedStrings
        }

        val totalSize = subModules.sumOf { it.mrcBytes.size.toLong() }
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
            for (sub in subModules) {
                put(
                    JSONObject().apply {
                        put("localId", sub.subLocalId)
                        put("resourceCode", sub.resourceCode)
                        put("extraMeta", JSONObject())
                        put("metaPath", JSONObject.NULL)
                        put("contentPath", JSONObject.NULL)
                    }
                )
            }
        }

        val mrmObj = JSONObject().apply {
            put("localId", STOCK_LOCAL_ID)
            put("onlineId", JSONObject.NULL)
            put("assemblyId", STOCK_LOCAL_ID)
            put("productId", JSONObject.NULL)
            put("hash", sha1Hex("$STOCK_LOCAL_ID|$STOCK_VERSION|$totalSize|$totalStrings"))
            put("platform", uiVersion)
            put("uiVersion", uiVersion)
            put("size", totalSize)
            put("updatedTime", now)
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
            subModules = subModules,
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

    fun writeStockBundleToStageDir(
        bundle: StockThemeBuildResult,
        stageDir: File,
        uiVersion: Int = 16,
        adapterVersion: String = "3.2"
    ): StagedThemeBundle {
        stageDir.mkdirs()
        val mrmFile = File(stageDir, "${bundle.localId}.mrm")
        mrmFile.writeBytes(bundle.mrmJsonBytes)
        val stagedSubs = bundle.subModules.map { sub ->
            val subDir = File(stageDir, sub.resourceCode).apply { mkdirs() }
            val mrcFile = File(subDir, "${sub.subLocalId}.mrc")
            val subMrmFile = File(subDir, "${sub.subLocalId}.mrm")
            mrcFile.writeBytes(sub.mrcBytes)
            subMrmFile.writeBytes(sub.mrmJsonBytes)
            StagedSubModule(
                resourceCode = sub.resourceCode,
                subLocalId = sub.subLocalId,
                mrcFile = mrcFile,
                mrmFile = subMrmFile,
                mrcSize = sub.mrcBytes.size.toLong(),
                mrcSha1 = sha1Hex(sub.mrcBytes)
            )
        }
        return StagedThemeBundle(
            localId = bundle.localId,
            title = bundle.title,
            author = STOCK_AUTHOR,
            version = STOCK_VERSION,
            uiVersion = uiVersion,
            adapterVersion = adapterVersion,
            mrmFile = mrmFile,
            mrmSha1 = sha1Hex(bundle.mrmJsonBytes),
            totalMrcSize = stagedSubs.sumOf { it.mrcSize },
            totalStrings = bundle.totalStrings,
            mamlStringsTranslated = 0,
            subModules = stagedSubs
        )
    }

    fun buildMtzFileFromStagedBundle(staged: StagedThemeBundle, outMtzFile: File): File {
        outMtzFile.parentFile?.mkdirs()
        val descText = "Chủ đề Việt hóa (${staged.title}) — ${staged.subModules.size} thành phần (${staged.totalStrings} chuỗi tiếng Việt)."
        val descXml = buildDescriptionXml(
            title = staged.title,
            author = staged.author,
            version = staged.version,
            uiVersion = staged.uiVersion,
            adapterVersion = staged.adapterVersion,
            description = descText
        )
        val buf = ByteArray(64 * 1024)
        val writtenEntries = HashSet<String>()
        ZipOutputStream(BufferedOutputStream(outMtzFile.outputStream(), 64 * 1024)).use { zos ->
            zos.putNextEntry(ZipEntry("description.xml").apply { time = 0L })
            zos.write(descXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            writtenEntries.add("description.xml")

            for (sub in staged.subModules) {
                if (!sub.mrcFile.isFile || sub.mrcFile.length() == 0L) continue
                val head = readFileHeader(sub.mrcFile, 8)
                val entryName = resolveMtzEntryName(sub.resourceCode, looksLikeZipHeader(head), head) ?: continue
                if (!writtenEntries.add(entryName)) continue
                zos.putNextEntry(ZipEntry(entryName).apply { time = 0L })
                sub.mrcFile.inputStream().use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        zos.write(buf, 0, r)
                    }
                }
                zos.closeEntry()
            }
        }
        return outMtzFile
    }

    internal fun resolveMtzEntryName(resourceCode: String, isZip: Boolean, headerBytes: ByteArray): String? {
        val code = resourceCode.trim()
        if (code.isEmpty() || code == "theme") return null
        return when (code) {
            "wallpaper" -> if (!isZip) {
                if (isPngHeader(headerBytes)) "wallpaper/default_wallpaper.png" else "wallpaper/default_wallpaper.jpg"
            } else null
            "lockwallpaper" -> if (!isZip) {
                if (isPngHeader(headerBytes)) "wallpaper/default_lock_wallpaper.png" else "wallpaper/default_lock_wallpaper.jpg"
            } else null
            "boots", "bootanimation" -> if (isZip) "boots/bootanimation.zip" else null
            "bootaudio" -> "boots/bootaudio.mp3"
            "clock_2x4", "clock_1x2", "clock_2x2", "clock_3x4",
            "photoframe_2x2", "photoframe_2x4", "photoframe_4x4" -> if (isZip) "gadgets/$code.mtz" else null
            "icons" -> if (isZip) "icons" else null
            "lockscreen", "lockstyle" -> if (isZip) "lockscreen" else null
            else -> {
                val mapped = MrmFileParser.RESOURCE_CODE_TO_PACKAGE[code]
                if (isZip && (mapped != null || code.contains('.'))) {
                    mapped ?: code
                } else {
                    null
                }
            }
        }
    }

    private fun readFileHeader(file: File, maxLen: Int): ByteArray {
        val buf = ByteArray(maxLen)
        return runCatching {
            file.inputStream().use { input ->
                val r = input.read(buf)
                if (r <= 0) ByteArray(0) else if (r == maxLen) buf else buf.copyOf(r)
            }
        }.getOrDefault(ByteArray(0))
    }

    private fun looksLikeZipHeader(header: ByteArray): Boolean {
        return header.size >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    private fun isPngHeader(header: ByteArray): Boolean {
        return header.size >= 4 &&
            header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte()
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
                <platform>$uiVersion</platform>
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
        return sha1Hex(input.toByteArray(StandardCharsets.UTF_8))
    }

    internal fun sha1Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
