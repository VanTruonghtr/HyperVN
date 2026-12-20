package com.hypervi.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.hypervi.app.engine.ThemeXmlMerger
import com.hypervi.app.model.LocalizationEntry
import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.model.LocalizationProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

class LocalizationPackRepository(private val context: Context) {

    private val customPacksDir: File
        get() = File(context.filesDir, "custom_vi_packs")

    data class LoadedCatalog(
        val packVersion: String,
        val profiles: List<LocalizationProfile>,
        val modulesByProfile: Map<String, List<LocalizationModulePack>>,
        val customOverlayCount: Int = 0
    )

    data class ImportResult(
        val importedModules: Int,
        val importedStrings: Int
    )

    suspend fun loadCatalog(): LoadedCatalog = withContext(Dispatchers.IO) {
        val manifestText = readAssetText("vi/packs_manifest.json")
        val root = JSONObject(manifestText)
        val version = root.optString("version", "1.0.0")

        val profiles = mutableListOf<LocalizationProfile>()
        val profilesArray = root.optJSONArray("profiles")
        if (profilesArray != null) {
            for (i in 0 until profilesArray.length()) {
                val obj = profilesArray.getJSONObject(i)
                profiles.add(
                    LocalizationProfile(
                        id = obj.getString("id"),
                        label = obj.getString("label"),
                        uiVersion = obj.optInt("uiVersion", 16),
                        adapterVersion = obj.optString("adapterVersion", "3.2"),
                        description = obj.optString("description", "")
                    )
                )
            }
        }

        // Load any user-imported custom XML packs from filesDir/custom_vi_packs
        val customEntriesByPkg = LinkedHashMap<String, List<LocalizationEntry>>()
        if (customPacksDir.isDirectory) {
            customPacksDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".xml", ignoreCase = true) }
                ?.forEach { file ->
                    val pkg = file.name.removeSuffix(".xml")
                    val parsed = runCatching {
                        ThemeXmlMerger.parseEntries(file.readText(StandardCharsets.UTF_8))
                    }.getOrDefault(emptyList())
                    if (parsed.isNotEmpty()) {
                        customEntriesByPkg[pkg] = parsed
                    }
                }
        }

        val modulesArray = root.optJSONArray("modules")
        val modulesByProfile = LinkedHashMap<String, List<LocalizationModulePack>>()

        for (profile in profiles) {
            val profileModules = mutableListOf<LocalizationModulePack>()
            val seenPackages = HashSet<String>()
            if (modulesArray != null) {
                for (i in 0 until modulesArray.length()) {
                    val mObj = modulesArray.getJSONObject(i)
                    val pkg = mObj.getString("packageName")
                    val resourceCode = mObj.getString("resourceCode")
                    val fallbackSlot = mObj.optString("fallbackSlot", resourceCode)
                    val displayName = mObj.getString("displayName")
                    val baseAsset = mObj.getString("baseAsset")

                    val mergedMap = LinkedHashMap<String, String>()
                    parseAssetEntries(baseAsset).forEach { mergedMap[it.name] = it.value }

                    val overlays = mObj.optJSONObject("profileOverlays")
                    val overlayAsset = overlays?.optString(profile.id, "")?.trim().orEmpty()
                    if (overlayAsset.isNotEmpty()) {
                        parseAssetEntries(overlayAsset).forEach { mergedMap[it.name] = it.value }
                    }

                    // Merge custom user strings on top of built-in strings
                    customEntriesByPkg[pkg]?.forEach { mergedMap[it.name] = it.value }
                    customEntriesByPkg[resourceCode]?.forEach { mergedMap[it.name] = it.value }
                    seenPackages.add(pkg)
                    seenPackages.add(resourceCode)

                    profileModules.add(
                        LocalizationModulePack(
                            packageName = pkg,
                            resourceCode = resourceCode,
                            fallbackSlot = fallbackSlot,
                            displayName = displayName,
                            entries = mergedMap.map { (k, v) -> LocalizationEntry(k, v) }
                        )
                    )
                }
            }

            // Append any brand-new custom modules not in built-in manifest
            for ((customPkg, entries) in customEntriesByPkg) {
                if (customPkg in seenPackages) continue
                profileModules.add(
                    LocalizationModulePack(
                        packageName = customPkg,
                        resourceCode = customPkg,
                        fallbackSlot = customPkg,
                        displayName = "Gói ngoài ($customPkg)",
                        entries = entries
                    )
                )
            }

            modulesByProfile[profile.id] = profileModules
        }

        LoadedCatalog(
            packVersion = version,
            profiles = profiles,
            modulesByProfile = modulesByProfile,
            customOverlayCount = customEntriesByPkg.size
        )
    }

    /**
     * Imports a user-supplied Vietnamese XML file (e.g., com.android.settings.xml or theme_values.xml)
     * or a .zip bundle containing multiple module XML files.
     */
    suspend fun importCustomPack(uri: Uri): Result<ImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = resolveDisplayName(uri) ?: "com.android.settings.xml"
            val maxBytes = 25 * 1024 * 1024 // 25 MB safety cap against OOM
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    require(total <= maxBytes) { "Tệp gói ngôn ngữ vượt quá giới hạn an toàn 25 MB" }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: throw IllegalStateException("Không đọc được tệp gói ngôn ngữ đã chọn")
            importCustomPackBytes(rawBytes = rawBytes, fileName = fileName).getOrThrow()
        }
    }

    /**
     * Imports a custom Vietnamese XML or ZIP bundle directly from memory bytes
     * (shared by local document picker and OTA URL updater).
     */
    suspend fun importCustomPackBytes(rawBytes: ByteArray, fileName: String): Result<ImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            customPacksDir.mkdirs()
            var moduleCount = 0
            var stringCount = 0

            val looksLikeZip = fileName.endsWith(".zip", ignoreCase = true) ||
                (rawBytes.size >= 2 && rawBytes[0] == 0x50.toByte() && rawBytes[1] == 0x4B.toByte())

            if (looksLikeZip) {
                ZipInputStream(rawBytes.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".xml", ignoreCase = true) && !entry.name.contains("..")) {
                            val xmlText = zis.readBytes().toString(StandardCharsets.UTF_8)
                            val parsed = ThemeXmlMerger.parseEntries(xmlText)
                            if (parsed.isNotEmpty()) {
                                val pkg = inferPackageNameFromPath(entry.name)
                                File(customPacksDir, "$pkg.xml").writeText(xmlText, StandardCharsets.UTF_8)
                                moduleCount++
                                stringCount += parsed.size
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } else {
                val xmlText = rawBytes.toString(StandardCharsets.UTF_8)
                val parsed = ThemeXmlMerger.parseEntries(xmlText)
                require(parsed.isNotEmpty()) {
                    "Tệp XML không chứa thẻ <string name=\"...\"> hợp lệ"
                }
                val pkg = inferPackageNameFromPath(fileName)
                File(customPacksDir, "$pkg.xml").writeText(xmlText, StandardCharsets.UTF_8)
                moduleCount = 1
                stringCount = parsed.size
            }

            require(moduleCount > 0) {
                "Không tìm thấy tệp XML Việt hóa hợp lệ nào trong gói đã chọn"
            }
            ImportResult(importedModules = moduleCount, importedStrings = stringCount)
        }
    }

    suspend fun clearCustomPacks(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (customPacksDir.exists()) customPacksDir.deleteRecursively() else true
        }.getOrDefault(false)
    }

    private fun inferPackageNameFromPath(path: String): String {
        val norm = path.replace('\\', '/')
        val fileName = norm.substringAfterLast('/')
        val base = fileName.removeSuffix(".xml")
        if (base.equals("theme_values", ignoreCase = true)) {
            val parent = norm.substringBeforeLast('/', "").substringAfterLast('/')
            if (parent.isNotBlank() && parent != "nightmode") {
                return sanitizePkg(parent)
            }
            return "com.android.settings"
        }
        return sanitizePkg(base)
    }

    private fun sanitizePkg(raw: String): String {
        return raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "com.android.settings" }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment
        }.getOrNull()
    }

    private fun parseAssetEntries(assetPath: String): List<LocalizationEntry> {
        val xml = readAssetText(assetPath)
        return ThemeXmlMerger.parseEntries(xml)
    }

    private fun readAssetText(assetPath: String): String {
        return context.assets.open(assetPath).use { stream ->
            stream.readBytes().toString(StandardCharsets.UTF_8)
        }
    }
}
