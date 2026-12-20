package com.hypervi.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.hypervi.app.adb.EmbeddedAdbManager
import com.hypervi.app.engine.BakArchivePatcher
import com.hypervi.app.engine.BakToMtzConverter
import com.hypervi.app.engine.MamlThemeTranslator
import com.hypervi.app.engine.MiuiBackupDescriptBuilder
import com.hypervi.app.engine.MrcArchivePatcher
import com.hypervi.app.engine.MrmFileParser
import com.hypervi.app.engine.OnlineZhViTranslator
import com.hypervi.app.engine.StockVietsubThemeBuilder
import com.hypervi.app.model.BackupFileEntry
import com.hypervi.app.model.BackupRecord
import com.hypervi.app.model.DeliveredThemeResult
import com.hypervi.app.model.DeviceHyperOsInfo
import com.hypervi.app.model.LocalizationEntry
import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.model.LocalizationProfile
import com.hypervi.app.model.PatchReport
import com.hypervi.app.model.ThemeRecord
import com.hypervi.app.shizuku.FileAccessBridge
import com.hypervi.app.tools.ShellOutputGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XiaomiThemeRepository(
    private val context: Context,
    private val bridge: FileAccessBridge
) {
    companion object {
        val XIAOMI_DATA_ROOT_CANDIDATES = listOf(
            "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data",
            "/data/user/0/com.android.thememanager/files/MIUI/theme/.data",
            "/data/media/0/Android/data/com.android.thememanager/files/MIUI/theme/.data",
            "/sdcard/Android/data/com.android.thememanager/files/MIUI/theme/.data",
            "/storage/emulated/0/MIUI/theme/.data"
        )
        private const val PREFS_LOCALE = "hypervi_locale_prefs"
        private const val KEY_PREVIOUS_LOCALE = "previous_system_locales"
        private const val MAX_MTZ_BYTES = 120 * 1024 * 1024 // 120 MB safety cap against OOM

        fun findActiveTheme(themes: List<ThemeRecord>): ThemeRecord? {
            return themes.firstOrNull { it.isActiveTheme }
        }

        fun selectBestThemeDataRoot(probes: List<FileAccessBridge.ThemeRootProbe>): String? {
            val bestWithMrms = probes
                .filter { it.mrmCount > 0 }
                .maxByOrNull { it.mrmCount }
            if (bestWithMrms != null) return bestWithMrms.root
            probes.firstOrNull { it.metaExists }?.let { return it.root }
            probes.firstOrNull { it.parentExists }?.let { return it.root }
            return null
        }

        fun suggestHyperOsProfileId(
            osName: String?,
            osVersionCode: Int? = null,
            sdkInt: Int? = null
        ): String? {
            val clean = osName?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            if (clean != null) {
                when {
                    clean.startsWith("OS3", ignoreCase = true) ||
                        clean.startsWith("OS4", ignoreCase = true) ||
                        clean.startsWith("3.") ||
                        clean.startsWith("4.") -> return "hyperos_3_4"
                    clean.startsWith("OS2", ignoreCase = true) ||
                        clean.startsWith("2.") -> return "hyperos_2"
                    clean.startsWith("OS1", ignoreCase = true) ||
                        clean.startsWith("1.") ||
                        clean.startsWith("V816", ignoreCase = true) -> return "hyperos_1"
                }
            }
            if (osVersionCode != null) {
                when {
                    osVersionCode >= 3 -> return "hyperos_3_4"
                    osVersionCode == 2 -> return "hyperos_2"
                    osVersionCode == 1 -> return "hyperos_1"
                }
            }
            // Android 16 (SDK 36) = HyperOS 3; Android 17 (SDK 37) = HyperOS 4
            if (sdkInt != null && sdkInt >= 36) {
                return "hyperos_3_4"
            }
            return null
        }
    }

    private val backupsRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "hypervi_backups")

    private val localePrefs
        get() = context.getSharedPreferences(PREFS_LOCALE, Context.MODE_PRIVATE)

    private val mamlTranslator: MamlThemeTranslator by lazy {
        MamlThemeTranslator.fromAssets(context)
    }

    data class MtzFileTranslateOutcome(
        val outputFile: File,
        val mamlStringsTranslated: Int,
        val systemStringsInjected: Int,
        val patchedModules: Int
    )

    data class StockInstallOutcome(
        val localId: String,
        val title: String,
        val moduleCount: Int,
        val totalStrings: Int,
        val mrmPath: String,
        val darkModeIncluded: Boolean,
        val backupMtzFile: File? = null
    )

    data class StockMtzExportOutcome(
        val outputFile: File,
        val moduleCount: Int,
        val totalStrings: Int
    )

    data class BakPatchReport(
        val bakPath: String,
        val patchedMrcEntries: Int,
        val injectedMrcEntries: Int = 0,
        val systemStringsInjected: Int,
        val mamlStringsTranslated: Int,
        val descriptXmlUpdated: Boolean = false
    )

    data class GlobalBackupBuildReport(
        val newBackupDirPath: String,
        val newBackupFolderName: String,
        val bakPath: String,
        val mtzFile: File,
        val moduleCount: Int,
        val totalStrings: Int,
        val dbTablesUpdated: Int,
        val dbRowsInserted: Int,
        val wasZlibCompressed: Boolean
    )

    suspend fun resolveDataRoot(): String? = withContext(Dispatchers.IO) {
        val probes = bridge.probeThemeDataRoots(XIAOMI_DATA_ROOT_CANDIDATES)
        selectBestThemeDataRoot(probes)?.let { return@withContext it }

        val mockRoot = bridge.getAppMockDataRoot().absolutePath
        if (bridge.isDirectory("$mockRoot/meta/theme")) {
            return@withContext mockRoot
        }
        null
    }

    suspend fun detectDeviceHyperOsInfo(): DeviceHyperOsInfo = withContext(Dispatchers.IO) {
        val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
        val privileged = status == com.hypervi.app.model.ShizukuStatus.EMBEDDED_ADB_READY ||
            status == com.hypervi.app.model.ShizukuStatus.READY
        if (!privileged) {
            return@withContext DeviceHyperOsInfo()
        }
        val cmd = """
            echo "__OS__=${'$'}(getprop ro.mi.os.version.name)"
            echo "__OSCODE__=${'$'}(getprop ro.mi.os.version.code)"
            echo "__SDK__=${'$'}(getprop ro.build.version.sdk)"
            echo "__MIUI__=${'$'}(getprop ro.miui.ui.version.name)"
            echo "__CUR__=${'$'}(settings get secure theme_current_id 2>/dev/null)"
            echo "__PROP__=${'$'}(getprop persist.sys.theme 2>/dev/null)"
            echo "__MAML__=${'$'}(settings get secure maml 2>/dev/null)"
            echo "__SIZES__"
            stat -c '%n|%s' /data/system/theme/* 2>/dev/null || true
            true
        """.trimIndent()
        val (_, raw) = bridge.execShell(cmd)

        var osNameRaw = ""
        var osCodeRaw = ""
        var sdkRaw = ""
        var miuiVerRaw = ""
        var curRaw = ""
        var propRaw = ""
        var mamlRaw = ""
        var inSizes = false
        val activeSizes = HashMap<String, Long>()

        raw.lineSequence().forEach { line ->
            val t = line.trim()
            when {
                t == "__SIZES__" -> inSizes = true
                inSizes -> {
                    val pipe = t.lastIndexOf('|')
                    if (pipe > 0) {
                        val name = t.substring(0, pipe).substringAfterLast('/')
                        val sz = t.substring(pipe + 1).toLongOrNull() ?: 0L
                        if (name.isNotBlank() && sz > 0L) {
                            activeSizes[name] = sz
                        }
                    }
                }
                t.startsWith("__OS__=") -> osNameRaw = t.removePrefix("__OS__=")
                t.startsWith("__OSCODE__=") -> osCodeRaw = t.removePrefix("__OSCODE__=")
                t.startsWith("__SDK__=") -> sdkRaw = t.removePrefix("__SDK__=")
                t.startsWith("__MIUI__=") -> miuiVerRaw = t.removePrefix("__MIUI__=")
                t.startsWith("__CUR__=") -> curRaw = t.removePrefix("__CUR__=")
                t.startsWith("__PROP__=") -> propRaw = t.removePrefix("__PROP__=")
                t.startsWith("__MAML__=") -> mamlRaw = t.removePrefix("__MAML__=")
            }
        }

        val osName = osNameRaw.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            ?: miuiVerRaw.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        val suggestedProfile = suggestHyperOsProfileId(
            osName = osName,
            osVersionCode = osCodeRaw.trim().toIntOrNull(),
            sdkInt = sdkRaw.trim().toIntOrNull()
        )

        var mamlThemeId: String? = null
        var mamlThemeName: String? = null
        if (mamlRaw.startsWith("{")) {
            runCatching {
                val style = JSONObject(mamlRaw).optJSONObject("theme_style_info")
                mamlThemeId = style?.optString("theme_identity")?.takeIf { it.isNotBlank() && !it.equals("null", true) }
                mamlThemeName = style?.optString("theme_name")?.takeIf { it.isNotBlank() && !it.equals("null", true) }
            }
        }

        val activeId = curRaw.trim()
            .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            ?: propRaw.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            ?: mamlThemeId

        DeviceHyperOsInfo(
            osVersionLabel = osName,
            suggestedProfileId = suggestedProfile,
            activeThemeId = activeId?.substringAfterLast('/')?.removeSuffix(".mrm"),
            mamlThemeName = mamlThemeName,
            activeThemeSizes = activeSizes
        )
    }

    suspend fun scanThemes(
        activeThemeId: String? = null,
        deviceInfo: DeviceHyperOsInfo = DeviceHyperOsInfo()
    ): Pair<String?, List<ThemeRecord>> = withContext(Dispatchers.IO) {
        val dataRoot = resolveDataRoot() ?: return@withContext Pair(null, emptyList())
        val metaDir = "$dataRoot/meta/theme"
        val batchedMrms = bridge.batchReadMrmFiles(metaDir)
        if (batchedMrms.isEmpty()) return@withContext Pair(dataRoot, emptyList())

        val sizeMap = bridge.batchMrcFileSizes(dataRoot)
        val existingBackups = listBackups().associateBy { it.themeId }
        val resolvedActiveId = activeThemeId ?: deviceInfo.activeThemeId
        val activeName = deviceInfo.mamlThemeName
        val activeSizes = deviceInfo.activeThemeSizes

        val themes = mutableListOf<ThemeRecord>()
        for (mrmFile in batchedMrms) {
            val parsed = MrmFileParser.parse(
                jsonText = mrmFile.content,
                mrmPath = mrmFile.path,
                dataRoot = dataRoot,
                fileSizeResolver = { path -> sizeMap[path] ?: sizeMap[path.replace('\\', '/')] ?: 0L }
            ) ?: continue

            val resolvedModules = parsed.modules.map { mod ->
                mod.copy(hasBackup = existingBackups.containsKey(parsed.localId))
            }

            val sizeMatchCount = if (activeSizes.isNotEmpty()) {
                resolvedModules.count { mod ->
                    val liveSize = activeSizes[mod.resourceCode] ?: activeSizes[mod.packageName]
                    liveSize != null && liveSize > 1000L && mod.sizeBytes == liveSize
                }
            } else 0

            val isActive = (!resolvedActiveId.isNullOrBlank() &&
                (parsed.localId.equals(resolvedActiveId, ignoreCase = true) ||
                    parsed.title.equals(resolvedActiveId, ignoreCase = true))) ||
                (!activeName.isNullOrBlank() && parsed.title.equals(activeName, ignoreCase = true)) ||
                sizeMatchCount >= 2

            val hasChinese = MamlThemeTranslator.containsChinese(parsed.title) ||
                MamlThemeTranslator.containsChinese(mrmFile.content.substringAfter("\"descriptions\"", "").take(250))
            val hasMaml = resolvedModules.any { it.resourceCode in MamlThemeTranslator.MAML_MODULE_CODES && it.sizeBytes > 0L }

            themes.add(
                parsed.copy(
                    modules = resolvedModules,
                    hasBackup = existingBackups.containsKey(parsed.localId),
                    isActiveTheme = isActive,
                    lastPatchedAtMillis = existingBackups[parsed.localId]?.createdAtMillis,
                    lastModifiedEpochSec = mrmFile.mtimeSec,
                    hasChineseText = hasChinese,
                    hasMamlModules = hasMaml,
                    rawMrmJson = mrmFile.content
                )
            )
        }

        val sorted = themes.sortedWith(
            compareByDescending<ThemeRecord> { it.isActiveTheme }
                .thenByDescending { it.lastModifiedEpochSec }
                .thenBy { it.title.lowercase() }
        )
        Pair(dataRoot, sorted)
    }

    /**
     * Backs up original .mrc and .mrm files BEFORE modifying, merges Vietnamese theme_values.xml
     * (both LightTemplate and DarkTemplate) into existing .mrc modules, and optionally generates
     * missing system module .mrc files (registering them in .mrm subResources) so any downloaded
     * Xiaomi theme localizes Settings, SystemUI, Launcher, Security, and Framework completely.
     */
    suspend fun injectLocalization(
        theme: ThemeRecord,
        selectedModules: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        createMissingModules: Boolean = true,
        translateMamlAndMetadata: Boolean = true,
        useOnlineTranslate: Boolean = false
    ): Result<PatchReport> = withContext(Dispatchers.IO) {
        runCatching {
            val backupDir = File(backupsRootDir, sanitizeId(theme.localId))
            backupDir.mkdirs()

            val backupEntries = mutableListOf<BackupFileEntry>()
            val existingBackupManifest = loadBackupManifest(backupDir)

            var patchedModuleCount = 0
            var createdModuleCount = 0
            var totalAdded = 0
            var totalUpdated = 0
            var totalPreserved = 0
            var mamlStringsTranslated = 0
            var mrmMetaTranslated = false
            val allSkipped = mutableListOf<String>()
            val patchedPackages = HashSet<String>()

            val packByPackage = selectedModules.associateBy { it.packageName }
            val packByResource = selectedModules.associateBy { it.resourceCode }

            // 1. Patch existing .mrc modules (both MAML XMLs and system theme_values.xml)
            for (moduleTarget in theme.modules) {
                val originalBytes = bridge.readFile(moduleTarget.mrcPath) ?: continue

                if (translateMamlAndMetadata && moduleTarget.resourceCode in MamlThemeTranslator.MAML_MODULE_CODES) {
                    if (MamlThemeTranslator.looksLikeZip(originalBytes)) {
                        val extraOnline = if (useOnlineTranslate) {
                            val missing = mamlTranslator.collectUnmatchedChineseFromMrc(originalBytes)
                            if (missing.isNotEmpty()) OnlineZhViTranslator.translateBatch(missing) else emptyMap()
                        } else emptyMap()
                        val mamlOutcome = mamlTranslator.patchMamlMrcBytes(originalBytes, extraOnline)
                        if (mamlOutcome.stringsTranslated > 0) {
                            backupOriginalFileIfNeeded(
                                backupDir = backupDir,
                                existingManifest = existingBackupManifest,
                                resourceCode = "maml_${moduleTarget.resourceCode}",
                                originalPath = moduleTarget.mrcPath,
                                originalBytes = originalBytes,
                                collector = backupEntries
                            )
                            if (bridge.writeFileAtomic(moduleTarget.mrcPath, mamlOutcome.patchedZipBytes)) {
                                updateSubResourceMrmMetadata(
                                    dataRoot = theme.dataRoot,
                                    resourceCode = moduleTarget.resourceCode,
                                    mrcPath = moduleTarget.mrcPath,
                                    patchedBytes = mamlOutcome.patchedZipBytes,
                                    backupDir = backupDir,
                                    existingBackupManifest = existingBackupManifest,
                                    collector = backupEntries
                                )
                                patchedModuleCount++
                                mamlStringsTranslated += mamlOutcome.stringsTranslated
                            }
                        }
                    }
                    continue
                }

                val matchedPack = packByPackage[moduleTarget.packageName]
                    ?: packByResource[moduleTarget.resourceCode]
                val entriesToInject: List<LocalizationEntry> = matchedPack?.entries
                    ?: if (moduleTarget.resourceCode == "theme") {
                        selectedModules.firstOrNull { it.packageName == "com.android.settings" }?.entries
                            ?: selectedModules.flatMap { it.entries }
                    } else {
                        emptyList()
                    }

                if (entriesToInject.isEmpty()) continue

                backupOriginalFileIfNeeded(
                    backupDir = backupDir,
                    existingManifest = existingBackupManifest,
                    resourceCode = moduleTarget.resourceCode,
                    originalPath = moduleTarget.mrcPath,
                    originalBytes = originalBytes,
                    collector = backupEntries
                )

                val outcome = MrcArchivePatcher.patchMrcBytes(
                    originalMrcBytes = originalBytes,
                    entries = entriesToInject,
                    includeDarkMode = includeDarkMode
                )

                val wroteOk = bridge.writeFileAtomic(moduleTarget.mrcPath, outcome.patchedZipBytes)
                if (!wroteOk) {
                    throw IllegalStateException("Không thể ghi tệp ${moduleTarget.mrcPath}. Kiểm tra kết nối ADB tích hợp hoặc Shizuku.")
                }

                updateSubResourceMrmMetadata(
                    dataRoot = theme.dataRoot,
                    resourceCode = moduleTarget.resourceCode,
                    mrcPath = moduleTarget.mrcPath,
                    patchedBytes = outcome.patchedZipBytes,
                    backupDir = backupDir,
                    existingBackupManifest = existingBackupManifest,
                    collector = backupEntries
                )

                patchedModuleCount++
                totalAdded += outcome.addedStrings
                totalUpdated += outcome.updatedStrings
                totalPreserved += outcome.preservedNonStringCount
                allSkipped.addAll(outcome.skippedKeys)
                patchedPackages.add(matchedPack?.packageName ?: moduleTarget.packageName)
            }

            // 2. Auto-create missing system module .mrc + meta .mrm files & register in .mrm subResources
            val newlyAddedSubResources = mutableListOf<Pair<String, String>>()
            val createdMrcPaths = LinkedHashSet<String>().apply {
                existingBackupManifest?.createdPaths?.let { addAll(it) }
            }
            if (createMissingModules && theme.dataRoot.isNotBlank()) {
                for (pack in selectedModules) {
                    if (pack.packageName in patchedPackages || pack.resourceCode == "theme") continue
                    val subLocalId = StockVietsubThemeBuilder.deterministicSubLocalId(theme.localId, pack.resourceCode)
                    val targetPath = "${theme.dataRoot}/content/${pack.resourceCode}/$subLocalId.mrc"
                    val subMrmPath = "${theme.dataRoot}/meta/${pack.resourceCode}/$subLocalId.mrm"
                    val existingBytes = bridge.readFile(targetPath)
                    val baseZipBytes = existingBytes ?: createEmptyZipBytes()

                    if (existingBytes != null) {
                        backupOriginalFileIfNeeded(
                            backupDir = backupDir,
                            existingManifest = existingBackupManifest,
                            resourceCode = pack.resourceCode,
                            originalPath = targetPath,
                            originalBytes = existingBytes,
                            collector = backupEntries
                        )
                    }

                    val outcome = MrcArchivePatcher.patchMrcBytes(
                        originalMrcBytes = baseZipBytes,
                        entries = pack.entries,
                        includeDarkMode = includeDarkMode
                    )
                    if (bridge.writeFileAtomic(targetPath, outcome.patchedZipBytes)) {
                        val subMrmBytes = StockVietsubThemeBuilder.buildSubResourceMrmBytes(
                            parentLocalId = theme.localId,
                            subLocalId = subLocalId,
                            resourceCode = pack.resourceCode,
                            mrcBytes = outcome.patchedZipBytes,
                            title = theme.title,
                            author = theme.author,
                            version = theme.version,
                            uiVersion = theme.uiVersion
                        )
                        if (bridge.writeFileAtomic(subMrmPath, subMrmBytes)) {
                            createdMrcPaths.add(subMrmPath)
                        }
                        patchedModuleCount++
                        if (existingBytes == null) {
                            createdModuleCount++
                            newlyAddedSubResources.add(pack.resourceCode to subLocalId)
                            createdMrcPaths.add(targetPath)
                        }
                        totalAdded += outcome.addedStrings
                        totalUpdated += outcome.updatedStrings
                        totalPreserved += outcome.preservedNonStringCount
                        allSkipped.addAll(outcome.skippedKeys)
                        patchedPackages.add(pack.packageName)
                    }
                }
            }

            // 3. Update .mrm metadata (new subResources and/or Chinese title/description translation)
            if ((newlyAddedSubResources.isNotEmpty() || translateMamlAndMetadata) && theme.mrmPath.isNotBlank()) {
                val origMrmText = bridge.readTextFile(theme.mrmPath) ?: theme.rawMrmJson
                val origMrmBytes = origMrmText?.toByteArray(StandardCharsets.UTF_8)
                if (origMrmBytes != null) {
                    var workingMrm = origMrmBytes
                    var mrmDirty = false

                    if (newlyAddedSubResources.isNotEmpty()) {
                        val updatedSub = appendSubResourcesToMrm(
                            mrmJsonBytes = workingMrm,
                            newSubResources = newlyAddedSubResources
                        )
                        if (updatedSub != null) {
                            workingMrm = updatedSub
                            mrmDirty = true
                        }
                    }

                    if (translateMamlAndMetadata) {
                        val extraMeta = if (useOnlineTranslate && MamlThemeTranslator.containsChinese(theme.title)) {
                            OnlineZhViTranslator.translateBatch(listOf(theme.title))
                        } else emptyMap()
                        val (translatedMrm, metaChanged) = mamlTranslator.translateMrmMetadata(workingMrm, extraMeta)
                        if (metaChanged) {
                            workingMrm = translatedMrm
                            mrmDirty = true
                            mrmMetaTranslated = true
                        }
                    }

                    if (mrmDirty) {
                        backupOriginalFileIfNeeded(
                            backupDir = backupDir,
                            existingManifest = existingBackupManifest,
                            resourceCode = "_mrm_meta",
                            originalPath = theme.mrmPath,
                            originalBytes = origMrmBytes,
                            collector = backupEntries
                        )
                        bridge.writeFileAtomic(theme.mrmPath, workingMrm)
                    }
                }
            }

            if (patchedModuleCount == 0 && !mrmMetaTranslated) {
                throw IllegalStateException("Không tìm thấy tệp .mrc hợp lệ nào trong chủ đề ${theme.title} để tiêm tiếng Việt.")
            }

            saveBackupManifest(
                backupDir = backupDir,
                record = BackupRecord(
                    themeId = theme.localId,
                    themeTitle = theme.title,
                    backupDirPath = backupDir.absolutePath,
                    createdAtMillis = System.currentTimeMillis(),
                    fileCount = backupEntries.size,
                    totalBytes = backupEntries.sumOf { it.sizeBytes },
                    fileEntries = backupEntries,
                    createdPaths = createdMrcPaths.toList()
                )
            )
            syncThemeManagerPermissionsAndStop(theme.dataRoot)

            PatchReport(
                themeId = theme.localId,
                themeTitle = theme.title,
                patchedModules = patchedModuleCount,
                createdModules = createdModuleCount,
                totalStringsInjected = totalAdded,
                totalStringsUpdated = totalUpdated,
                skippedKeys = allSkipped,
                preservedElements = totalPreserved,
                backupPath = backupDir.absolutePath,
                darkModePatched = includeDarkMode,
                mamlStringsTranslated = mamlStringsTranslated,
                mrmMetadataTranslated = mrmMetaTranslated
            )
        }
    }

    suspend fun translateMtzUri(
        uri: Uri,
        selectedModules: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        useOnlineTranslate: Boolean = false
    ): Result<MtzFileTranslateOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val origBytes = context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it, MAX_MTZ_BYTES) }
                ?: throw IllegalStateException("Không đọc được tệp .mtz đã chọn")
            val rawName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: "theme.mtz"

            val extraOnline = if (useOnlineTranslate) {
                val missing = mamlTranslator.collectUnmatchedChineseFromMtz(origBytes)
                if (missing.isNotEmpty()) OnlineZhViTranslator.translateBatch(missing) else emptyMap()
            } else emptyMap()

            val res = mamlTranslator.translateMtzBytes(
                mtzBytes = origBytes,
                systemPacks = selectedModules,
                includeDarkMode = includeDarkMode,
                extraTranslations = extraOnline
            )

            val safeBase = rawName.removeSuffix(".mtz").replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "theme" }
            val outFileName = "${safeBase}_Vietsub.mtz"
            val outFile = writeMtzToDownloads(outFileName, res.outputBytes)

            MtzFileTranslateOutcome(
                outputFile = outFile,
                mamlStringsTranslated = res.mamlStringsTranslated,
                systemStringsInjected = res.systemStringsInjected,
                patchedModules = res.patchedModuleCount
            )
        }
    }

    suspend fun listBackups(): List<BackupRecord> = withContext(Dispatchers.IO) {
        if (!backupsRootDir.isDirectory) return@withContext emptyList()
        backupsRootDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { loadBackupManifest(it) }
            ?.sortedByDescending { it.createdAtMillis }
            .orEmpty()
    }

    suspend fun restoreBackup(backup: BackupRecord): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            var restoredCount = 0
            for (entry in backup.fileEntries) {
                val origFile = File(entry.backupFilePath)
                if (!origFile.isFile) {
                    throw IllegalStateException("Thiếu tệp sao lưu gốc: ${origFile.name}")
                }
                val bytes = origFile.readBytes()
                val actualHash = sha256Hex(bytes)
                if (entry.sha256.isNotEmpty() && actualHash != entry.sha256) {
                    throw IllegalStateException("Mã kiểm tra SHA-256 của bản sao lưu không khớp (${origFile.name})")
                }
                val ok = bridge.writeFileAtomic(entry.originalPath, bytes)
                if (!ok) {
                    throw IllegalStateException("Không thể ghi đè khôi phục ${entry.originalPath}")
                }
                restoredCount++
            }
            // Clean up any synthetic .mrc/.mrm files created by HyperVN during injection/cloning,
            // while never deleting files that were just restored from fileEntries.
            val restoredPaths = backup.fileEntries.map { it.originalPath }.toSet()
            for (createdPath in backup.createdPaths) {
                if (createdPath !in restoredPaths) {
                    bridge.deleteFile(createdPath)
                }
            }
            // If this record only tracked a newly created Stock/Cloned theme, drop its stale manifest dir
            if (backup.fileEntries.isEmpty() && backup.createdPaths.isNotEmpty()) {
                runCatching { File(backup.backupDirPath).deleteRecursively() }
            }
            if (bridge.hasPrivilegedShell()) {
                bridge.execShell("am force-stop com.android.thememanager")
            }
            restoredCount
        }
    }

    suspend fun convertBakUriToMtz(uri: Uri): Result<BakToMtzConverter.ConvertResult> = withContext(Dispatchers.IO) {
        runCatching {
            val baseDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "converted_mtz").apply {
                mkdirs()
            }
            val tmpBak = File(baseDir, "source_${System.currentTimeMillis()}.bak")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmpBak.outputStream().use { out -> input.copyTo(out, bufferSize = 64 * 1024) }
                } ?: throw IllegalStateException("Không đọc được tệp .bak đã chọn")

                val outMtz = File(baseDir, "HyperVN_${System.currentTimeMillis()}.mtz")
                BakToMtzConverter.convert(tmpBak, outMtz)
            } finally {
                runCatching { tmpBak.delete() }
            }
        }
    }

    suspend fun createEmulatorSampleTheme(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = bridge.getAppMockDataRoot()
            val metaDir = File(root, "meta/theme").apply { mkdirs() }
            val contentDir = File(root, "content/theme").apply { mkdirs() }
            File(root, "rights/theme").mkdirs()

            val mrcFile = File(contentDir, "mock_default.mrc")
            val sampleLightXml = """
                <?xml version="1.0" encoding="utf-8"?>
                <MIUI_Theme_Values>
                    <color name="accent_color">#FF0D84FF</color>
                    <dimen name="card_corner_radius">16dp</dimen>
                </MIUI_Theme_Values>
            """.trimIndent() + "\n"

            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("theme_values.xml"))
                zos.write(sampleLightXml.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
            mrcFile.writeBytes(out.toByteArray())

            val mrmFile = File(metaDir, "mock_default.mrm")
            val mrmJson = JSONObject().apply {
                put("localId", "mock_default")
                put("title", "HyperOS Default (Mock)")
                put("author", "Xiaomi")
                put("version", "2.0")
                put("uiVersion", 16)
                put("modulePath", mrcFile.absolutePath)
            }.toString(2)
            mrmFile.writeText(mrmJson, StandardCharsets.UTF_8)

            root.absolutePath
        }
    }

    /**
     * Opens Xiaomi Theme Manager directly at the Local Themes tab instead of deep-linking
     * ThemeDetailActivity with ViewLocalResource://view.local.resource#<localId>, which causes
     * HyperOS Theme Manager to fail with "can't load rsc" when a theme was just written/reloaded.
     */
    @Suppress("UNUSED_PARAMETER")
    fun openXiaomiThemeDetail(localId: String): Boolean {
        val localTabIntent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(
                "com.android.thememanager",
                "com.android.thememanager.activity.ThemeTabActivity"
            )
            putExtra("enter_local_theme", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (tryStartActivity(localTabIntent)) return true

        val launcherFallback = context.packageManager
            .getLaunchIntentForPackage("com.android.thememanager")
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP) }
        if (launcherFallback != null && tryStartActivity(launcherFallback)) return true

        val deepLinkFallback = Intent(Intent.ACTION_VIEW, Uri.parse("theme://zhuti.xiaomi.com/mainpage")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(deepLinkFallback)
    }

    fun openMiuiBackupAndRestore(): Boolean {
        val miuiBackupIntent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName("com.miui.backup", "com.miui.backup.BackupActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(miuiBackupIntent)) return true

        val miuiBackupLauncher = context.packageManager
            .getLaunchIntentForPackage("com.miui.backup")
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (miuiBackupLauncher != null && tryStartActivity(miuiBackupLauncher)) return true

        val settingsFallback = Intent(android.provider.Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(settingsFallback)
    }

    suspend fun findLatestThemeBackupBak(): String? = withContext(Dispatchers.IO) {
        val backupRoot = "/storage/emulated/0/MIUI/backup/AllBackup"
        val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
        val privileged = status == com.hypervi.app.model.ShizukuStatus.EMBEDDED_ADB_READY ||
            status == com.hypervi.app.model.ShizukuStatus.READY
        if (privileged) {
            val q = EmbeddedAdbManager.shellQuote(backupRoot)
            val findByName = fun(patternExpr: String): String? {
                val cmd = "find $q -maxdepth 3 -type f $patternExpr 2>/dev/null | " +
                    "while IFS= read -r f; do [ -f \"\$f\" ] && printf '%s|%s\\n' \"\$(stat -c %Y \"\$f\" 2>/dev/null || echo 0)\" \"\$f\"; done | " +
                    "sort -rn | head -n 1"
                return cmd
            }
            val primaryCmd = findByName("-iname '*thememanager*.bak'")
            if (primaryCmd != null) {
                val (_, out) = bridge.execShell(primaryCmd)
                val path = out.lineSequence().map { it.trim() }.firstOrNull { it.contains('|') }
                    ?.substringAfter('|')?.trim()
                if (!path.isNullOrBlank()) return@withContext path
            }
            val fallbackCmd = findByName("\\( -iname '*theme*.bak' -o -iname '*主题*.bak' \\)")
            if (fallbackCmd != null) {
                val (_, out) = bridge.execShell(fallbackCmd)
                val path = out.lineSequence().map { it.trim() }.firstOrNull { it.contains('|') }
                    ?.substringAfter('|')?.trim()
                if (!path.isNullOrBlank()) return@withContext path
            }
        }
        val localDir = File(backupRoot)
        if (localDir.isDirectory) {
            localDir.walkTopDown()
                .maxDepth(3)
                .filter {
                    it.isFile &&
                        it.name.contains("thememanager", ignoreCase = true) &&
                        it.name.endsWith(".bak", ignoreCase = true)
                }
                .maxByOrNull { it.lastModified() }
                ?.absolutePath
                ?.let { return@withContext it }

            localDir.walkTopDown()
                .maxDepth(3)
                .filter {
                    it.isFile &&
                        it.name.endsWith(".bak", ignoreCase = true) &&
                        (it.name.contains("theme", ignoreCase = true) || it.name.contains("主题"))
                }
                .maxByOrNull { it.lastModified() }
                ?.absolutePath
                ?.let { return@withContext it }
        }
        null
    }

    suspend fun patchLatestThemeBackupBak(
        selectedModules: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        translateMaml: Boolean = true
    ): Result<BakPatchReport> = withContext(Dispatchers.IO) {
        runCatching {
            val bakPath = findLatestThemeBackupBak()
                ?: throw IllegalStateException(
                    "Chưa tìm thấy tệp sao lưu Chủ đề trong MIUI/backup/AllBackup/. " +
                        "Hãy mở Sao lưu → Thiết bị di động → Dữ liệu ứng dụng hệ thống khác → chọn mỗi Chủ đề (Themes) → Sao lưu trước."
                )

            val workDir = File(context.getExternalFilesDir(null) ?: context.cacheDir, "bak_work").apply { mkdirs() }
            val stamp = System.currentTimeMillis()
            val localOrig = File(workDir, "src_$stamp.bak")
            val localPatched = File(workDir, "patched_$stamp.bak")
            try {
                if (!bridge.pullFileToLocal(bakPath, localOrig) || !localOrig.isFile || localOrig.length() == 0L) {
                    throw IllegalStateException("Không đọc được tệp $bakPath. Hãy kiểm tra kết nối ADB tích hợp, Shizuku hoặc quyền bộ nhớ.")
                }
                val origSize = localOrig.length()

                val bakBackupDir = File(backupsRootDir, "bak_orig").apply { mkdirs() }
                val bakName = File(bakPath).name
                val origCopy = File(bakBackupDir, "$bakName.orig")
                if (!origCopy.isFile) {
                    localOrig.inputStream().use { input ->
                        origCopy.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                }

                val patched = BakArchivePatcher.patchBakFile(
                    sourceBak = localOrig,
                    destBak = localPatched,
                    systemPacks = selectedModules,
                    includeDarkMode = includeDarkMode,
                    mamlTranslator = if (translateMaml) mamlTranslator else null,
                    injectMissingModules = true
                )
                if (patched.patchedMrcEntries == 0) {
                    val hint = if (patched.themesDiscovered == 0) {
                        "Bản sao lưu $bakName chưa chứa chủ đề nào (.data/meta/theme/*.mrm). " +
                            "Hãy tải 1 chủ đề miễn phí bất kỳ trong Kho Chủ đề rồi tạo lại bản sao lưu Themes."
                    } else {
                        "Tệp $bakName đã tìm thấy ${patched.themesDiscovered} chủ đề nhưng chưa có module .mrc tương thích để tiêm tiếng Việt."
                    }
                    throw IllegalStateException(hint)
                }
                if (!bridge.pushLocalFileAtomic(localPatched, bakPath)) {
                    throw IllegalStateException("Không ghi lại được tệp $bakPath. Hãy kiểm tra kết nối ADB tích hợp hoặc Shizuku.")
                }
                val descriptUpdated = patchAdjacentDescriptXmlIfPresent(bakPath, origSize, localPatched.length())
                BakPatchReport(
                    bakPath = bakPath,
                    patchedMrcEntries = patched.patchedMrcEntries,
                    injectedMrcEntries = patched.injectedMrcEntries,
                    systemStringsInjected = patched.systemStringsInjected,
                    mamlStringsTranslated = patched.mamlStringsTranslated,
                    descriptXmlUpdated = descriptUpdated
                )
            } finally {
                runCatching { if (localOrig.exists()) localOrig.delete() }
                runCatching { if (localPatched.exists()) localPatched.delete() }
            }
        }
    }

    private suspend fun patchAdjacentDescriptXmlIfPresent(
        bakPath: String,
        origSize: Long,
        newSize: Long
    ): Boolean {
        if (origSize <= 0L || newSize <= 0L || origSize == newSize) return false
        val parent = File(bakPath).parent ?: return false
        val descriptPath = "$parent/descript.xml"
        val size = bridge.fileSize(descriptPath)
        if (size <= 0L || size > 256L * 1024L) return false
        val origText = bridge.readTextFile(descriptPath) ?: return false
        val bytes = origText.toByteArray(StandardCharsets.UTF_8)
        val oldStr = origSize.toString()
        val newStr = newSize.toString()
        val patchedText = origText
            .replace(">$oldStr<", ">$newStr<")
            .replace("=\"$oldStr\"", "=\"$newStr\"")
            .replace("='$oldStr'", "='$newStr'")
        if (patchedText == origText) return false
        val backupDir = File(backupsRootDir, "bak_orig").apply { mkdirs() }
        val backupFile = File(backupDir, "descript.xml.orig")
        if (!backupFile.isFile) backupFile.writeBytes(bytes)
        return bridge.writeFileAtomic(descriptPath, patchedText.toByteArray(StandardCharsets.UTF_8))
    }

    suspend fun createStandaloneVietsubBackupAndExportMtz(
        modules: List<LocalizationModulePack>,
        profile: LocalizationProfile?,
        includeDarkMode: Boolean = true
    ): Result<GlobalBackupBuildReport> = withContext(Dispatchers.IO) {
        runCatching {
            val origBakPath = findLatestThemeBackupBak()
                ?: throw IllegalStateException(
                    "Chưa tìm thấy bản sao lưu Chủ đề gốc trong MIUI/backup/AllBackup/. " +
                        "Hãy bấm '1. Mở Sao lưu' → Thiết bị di động → Dữ liệu ứng dụng hệ thống khác → chọn mỗi Chủ đề (Themes) → Sao lưu trước."
                )

            val stockBundle = StockVietsubThemeBuilder.buildDataBundle(
                modules = modules,
                profile = profile,
                includeDarkMode = includeDarkMode
            )

            val stamp = System.currentTimeMillis()
            val workDir = File(context.getExternalFilesDir(null) ?: context.cacheDir, "bak_build_$stamp").apply {
                mkdirs()
            }
            val localOrig = File(workDir, "orig.bak")
            val localOutBak = File(workDir, "new.bak")
            val localOutDescript = File(workDir, "descript.xml")

            try {
                if (!bridge.pullFileToLocal(origBakPath, localOrig) || !localOrig.isFile || localOrig.length() == 0L) {
                    throw IllegalStateException("Không đọc được tệp $origBakPath. Hãy kiểm tra kết nối ADB tích hợp hoặc Shizuku.")
                }

                val origBakFile = File(origBakPath)
                val origBakFileName = origBakFile.name
                val origParentDir = origBakFile.parent ?: "/storage/emulated/0/MIUI/backup/AllBackup/orig"
                val origDescriptText = bridge.readTextFile("$origParentDir/descript.xml")
                    ?.takeIf { it.isNotEmpty() && it.length <= 256 * 1024 }

                val buildRes = BakArchivePatcher.addStandaloneThemeToBakFile(
                    sourceBak = localOrig,
                    destBak = localOutBak,
                    stockBundle = stockBundle,
                    workDir = workDir
                )

                var deviceCode = android.os.Build.DEVICE.orEmpty().ifBlank { "xiaomi" }
                var miuiVersion = android.os.Build.VERSION.INCREMENTAL.orEmpty().ifBlank { "OS2.0.0.0" }
                if (bridge.hasPrivilegedShell()) {
                    val (_, propsOut) = bridge.execShell(
                        "echo __DEV__=\$(getprop ro.product.device); " +
                            "echo __OS__=\$(getprop ro.mi.os.version.name); " +
                            "echo __INC__=\$(getprop ro.build.version.incremental)"
                    )
                    propsOut.lineSequence().forEach { line ->
                        val t = line.trim()
                        when {
                            t.startsWith("__DEV__=") -> t.removePrefix("__DEV__=").trim().takeIf { it.isNotEmpty() }?.let { deviceCode = it }
                            t.startsWith("__OS__=") -> t.removePrefix("__OS__=").trim().takeIf { it.isNotEmpty() }?.let { miuiVersion = it }
                            t.startsWith("__INC__=") && miuiVersion == "OS2.0.0.0" -> {
                                t.removePrefix("__INC__=").trim().takeIf { it.isNotEmpty() }?.let { miuiVersion = it }
                            }
                        }
                    }
                }

                val fmt = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                val origFolderName = File(origParentDir).name
                var newMillis = stamp
                var newFolderName = fmt.format(java.util.Date(newMillis))
                if (newFolderName == origFolderName) {
                    newMillis += 1_000L
                    newFolderName = fmt.format(java.util.Date(newMillis))
                }

                val newBackupDir = "/storage/emulated/0/MIUI/backup/AllBackup/$newFolderName"
                val newBakRemotePath = "$newBackupDir/$origBakFileName"
                val newDescriptRemotePath = "$newBackupDir/descript.xml"

                val newDescriptXml = MiuiBackupDescriptBuilder.buildThemesOnlyDescriptXml(
                    origDescriptXml = origDescriptText,
                    bakFileName = origBakFileName,
                    newBakSizeBytes = localOutBak.length(),
                    newDateMillis = newMillis,
                    deviceCode = deviceCode,
                    miuiVersion = miuiVersion
                )
                localOutDescript.writeText(newDescriptXml, StandardCharsets.UTF_8)

                if (!bridge.pushLocalFileAtomic(localOutBak, newBakRemotePath)) {
                    throw IllegalStateException("Không ghi được bản sao lưu mới vào $newBakRemotePath. Hãy kiểm tra kết nối ADB tích hợp hoặc Shizuku.")
                }
                if (!bridge.pushLocalFileAtomic(localOutDescript, newDescriptRemotePath)) {
                    throw IllegalStateException("Không ghi được descript.xml vào $newDescriptRemotePath.")
                }

                val mtzOutcome = exportStockVietsubMtz(
                    modules = modules,
                    profile = profile,
                    includeDarkMode = includeDarkMode
                ).getOrThrow()

                GlobalBackupBuildReport(
                    newBackupDirPath = newBackupDir,
                    newBackupFolderName = newFolderName,
                    bakPath = newBakRemotePath,
                    mtzFile = mtzOutcome.outputFile,
                    moduleCount = buildRes.modulesAdded,
                    totalStrings = buildRes.totalStrings,
                    dbTablesUpdated = buildRes.dbTablesUpdated,
                    dbRowsInserted = buildRes.dbRowsInserted,
                    wasZlibCompressed = buildRes.wasZlibCompressed
                )
            } finally {
                runCatching { workDir.deleteRecursively() }
            }
        }
    }

    /**
     * Translates ANY theme (active or selected) into a brand-new standalone Global-safe package
     * without modifying the original Store theme or its DRM signature:
     * 1) Exports `<SafeTitle>_Vietsub.mtz` straight to `/storage/emulated/0/Download/`.
     * 2) If a base Themes `.bak` backup exists, clones it into a NEW timestamped backup folder
     *    containing the translated theme + SQLite `db/` registration + updated `descript.xml`.
     */
    suspend fun translateThemeToBackupAndMtz(
        sourceTheme: ThemeRecord,
        selectedModules: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        createMissingModules: Boolean = true,
        translateMamlAndMetadata: Boolean = true,
        useOnlineTranslate: Boolean = false
    ): Result<DeliveredThemeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val stamp = System.currentTimeMillis()
            val workDir = File(context.getExternalFilesDir(null) ?: context.cacheDir, "theme_deliver_$stamp").apply {
                mkdirs()
            }
            val stageDir = File(workDir, "staged").apply { mkdirs() }
            try {
                val newLocalId = "hypervn_vi_${sha256Hex(sourceTheme.localId.toByteArray(StandardCharsets.UTF_8)).take(10)}"
                val origObj = readThemeMrmJson(sourceTheme)

                val rawTitle = sourceTheme.title.replace(Regex("\\s*\\(Việt hóa\\)$"), "").trim().ifBlank { "HyperVN Theme" }
                val translatedBaseTitle = if (translateMamlAndMetadata && MamlThemeTranslator.containsChinese(rawTitle)) {
                    val extra = if (useOnlineTranslate) OnlineZhViTranslator.translateBatch(listOf(rawTitle)) else emptyMap()
                    val (tr, hits) = mamlTranslator.translateLiteral(rawTitle, extra)
                    if (hits > 0 && tr.isNotBlank()) tr else rawTitle
                } else {
                    rawTitle
                }
                val finalTitle = "$translatedBaseTitle (Việt hóa)"
                val uiVersion = origObj.optInt("uiVersion", origObj.optInt("platform", sourceTheme.uiVersion))
                val adapterVersion = origObj.optString("miuiAdapterVersion", "3.2").trim().ifEmpty { "3.2" }

                val packByPkg = selectedModules.associateBy { it.packageName }
                val packByCode = selectedModules.associateBy { it.resourceCode }
                val coveredPackages = HashSet<String>()
                val stagedSubs = mutableListOf<StockVietsubThemeBuilder.StagedSubModule>()
                var totalStrings = 0
                var mamlStringsTranslated = 0

                // 1. Pull & translate existing modules from the source theme into stageDir (never touching originals!)
                for (mod in sourceTheme.modules) {
                    if (mod.resourceCode == "theme") continue
                    val subLocalId = StockVietsubThemeBuilder.deterministicSubLocalId(newLocalId, mod.resourceCode)
                    val modDir = File(stageDir, mod.resourceCode).apply { mkdirs() }
                    val rawMrcFile = File(modDir, "raw_$subLocalId.mrc")
                    val finalMrcFile = File(modDir, "$subLocalId.mrc")
                    val subMrmFile = File(modDir, "$subLocalId.mrm")

                    if (!bridge.pullFileToLocal(mod.mrcPath, rawMrcFile) || !rawMrcFile.isFile || rawMrcFile.length() == 0L) {
                        continue
                    }

                    var patched = false
                    if (translateMamlAndMetadata && mod.resourceCode in MamlThemeTranslator.MAML_MODULE_CODES && rawMrcFile.length() <= 32L * 1024L * 1024L) {
                        val origBytes = rawMrcFile.readBytes()
                        if (MamlThemeTranslator.looksLikeZip(origBytes)) {
                            val extraOnline = if (useOnlineTranslate) {
                                val missing = mamlTranslator.collectUnmatchedChineseFromMrc(origBytes)
                                if (missing.isNotEmpty()) OnlineZhViTranslator.translateBatch(missing) else emptyMap()
                            } else emptyMap()
                            val mamlRes = mamlTranslator.patchMamlMrcBytes(origBytes, extraOnline)
                            if (mamlRes.stringsTranslated > 0) {
                                finalMrcFile.writeBytes(mamlRes.patchedZipBytes)
                                mamlStringsTranslated += mamlRes.stringsTranslated
                                patched = true
                            }
                        }
                    } else {
                        val matchedPack = packByPkg[mod.packageName]
                            ?: packByCode[mod.resourceCode]
                            ?: packByPkg[MrmFileParser.RESOURCE_CODE_TO_PACKAGE[mod.resourceCode]]
                        if (matchedPack != null && matchedPack.entries.isNotEmpty() && rawMrcFile.length() <= 32L * 1024L * 1024L) {
                            val origBytes = rawMrcFile.readBytes()
                            if (MamlThemeTranslator.looksLikeZip(origBytes)) {
                                val patchRes = MrcArchivePatcher.patchMrcBytes(
                                    originalMrcBytes = origBytes,
                                    entries = matchedPack.entries,
                                    includeDarkMode = includeDarkMode
                                )
                                finalMrcFile.writeBytes(patchRes.patchedZipBytes)
                                totalStrings += patchRes.addedStrings + patchRes.updatedStrings
                                coveredPackages.add(matchedPack.packageName)
                                patched = true
                            }
                        }
                    }

                    if (!patched) {
                        if (!rawMrcFile.renameTo(finalMrcFile)) {
                            rawMrcFile.copyTo(finalMrcFile, overwrite = true)
                        }
                    }
                    runCatching { if (rawMrcFile.exists()) rawMrcFile.delete() }

                    val mrcSize = finalMrcFile.length()
                    val mrcSha1 = sha1FileHex(finalMrcFile)
                    val subMrmBytes = StockVietsubThemeBuilder.buildSubResourceMrmBytes(
                        parentLocalId = newLocalId,
                        subLocalId = subLocalId,
                        resourceCode = mod.resourceCode,
                        mrcSize = mrcSize,
                        mrcSha1 = mrcSha1,
                        title = finalTitle,
                        author = sourceTheme.author,
                        version = sourceTheme.version,
                        uiVersion = uiVersion,
                        adapterVersion = adapterVersion,
                        updatedTime = stamp
                    )
                    subMrmFile.writeBytes(subMrmBytes)
                    stagedSubs.add(
                        StockVietsubThemeBuilder.StagedSubModule(
                            resourceCode = mod.resourceCode,
                            subLocalId = subLocalId,
                            mrcFile = finalMrcFile,
                            mrmFile = subMrmFile,
                            mrcSize = mrcSize,
                            mrcSha1 = mrcSha1
                        )
                    )
                }

                // 2. Also add missing Vietnamese system modules (Settings, SystemUI, Launcher, Framework, etc.)
                if (createMissingModules) {
                    val existingCodes = stagedSubs.map { it.resourceCode }.toHashSet()
                    val emptyZip = createEmptyZipBytes()
                    for (pack in selectedModules) {
                        if (pack.entries.isEmpty() || pack.resourceCode == "theme") continue
                        if (pack.packageName in coveredPackages || pack.resourceCode in existingCodes) continue
                        val subLocalId = StockVietsubThemeBuilder.deterministicSubLocalId(newLocalId, pack.resourceCode)
                        val modDir = File(stageDir, pack.resourceCode).apply { mkdirs() }
                        val finalMrcFile = File(modDir, "$subLocalId.mrc")
                        val subMrmFile = File(modDir, "$subLocalId.mrm")

                        val patchRes = MrcArchivePatcher.patchMrcBytes(
                            originalMrcBytes = emptyZip,
                            entries = pack.entries,
                            includeDarkMode = includeDarkMode
                        )
                        finalMrcFile.writeBytes(patchRes.patchedZipBytes)
                        val mrcSize = patchRes.patchedZipBytes.size.toLong()
                        val mrcSha1 = StockVietsubThemeBuilder.sha1Hex(patchRes.patchedZipBytes)
                        val subMrmBytes = StockVietsubThemeBuilder.buildSubResourceMrmBytes(
                            parentLocalId = newLocalId,
                            subLocalId = subLocalId,
                            resourceCode = pack.resourceCode,
                            mrcSize = mrcSize,
                            mrcSha1 = mrcSha1,
                            title = finalTitle,
                            author = sourceTheme.author,
                            version = sourceTheme.version,
                            uiVersion = uiVersion,
                            adapterVersion = adapterVersion,
                            updatedTime = stamp
                        )
                        subMrmFile.writeBytes(subMrmBytes)
                        totalStrings += patchRes.addedStrings + patchRes.updatedStrings
                        coveredPackages.add(pack.packageName)
                        existingCodes.add(pack.resourceCode)
                        stagedSubs.add(
                            StockVietsubThemeBuilder.StagedSubModule(
                                resourceCode = pack.resourceCode,
                                subLocalId = subLocalId,
                                mrcFile = finalMrcFile,
                                mrmFile = subMrmFile,
                                mrcSize = mrcSize,
                                mrcSha1 = mrcSha1
                            )
                        )
                    }
                }

                if (stagedSubs.isEmpty()) {
                    throw IllegalStateException("Không tạo được module nào từ chủ đề ${sourceTheme.title}.")
                }

                // 3. Build Global-safe parent .mrm preserving thumbnails/previews from original theme
                val totalMrcSize = stagedSubs.sumOf { it.mrcSize }
                val subResources = JSONArray().apply {
                    for (sub in stagedSubs) {
                        put(JSONObject().apply {
                            put("localId", sub.subLocalId)
                            put("resourceCode", sub.resourceCode)
                            put("extraMeta", JSONObject())
                            put("metaPath", JSONObject.NULL)
                            put("contentPath", JSONObject.NULL)
                        })
                    }
                }
                origObj.put("localId", newLocalId)
                origObj.put("onlineId", JSONObject.NULL)
                origObj.put("assemblyId", newLocalId)
                origObj.put("productId", JSONObject.NULL)
                origObj.put("rightsPath", JSONObject.NULL)
                origObj.put("metaPath", JSONObject.NULL)
                origObj.put("contentPath", JSONObject.NULL)
                origObj.put("parentResources", JSONArray())
                origObj.put("isBackUpVersion", false)
                origObj.put("themeType", 0)
                origObj.remove("modulePath")
                origObj.put("price", 0)
                origObj.put("bought", true)
                origObj.put("check_bought", true)
                origObj.put("hash", StockVietsubThemeBuilder.sha1Hex("$newLocalId|$totalMrcSize|$totalStrings|$stamp".toByteArray(StandardCharsets.UTF_8)))
                origObj.put("size", totalMrcSize)
                origObj.put("updatedTime", stamp)
                origObj.put("subResources", subResources)
                origObj.put("titles", JSONObject().apply {
                    put("vi_VN", finalTitle)
                    put("en_US", finalTitle)
                    put("zh_CN", finalTitle)
                    put("fallback", finalTitle)
                })
                val parentMrmBytes = origObj.toString(2).toByteArray(StandardCharsets.UTF_8)
                val parentMrmFile = File(stageDir, "$newLocalId.mrm").apply { writeBytes(parentMrmBytes) }
                val parentMrmSha1 = StockVietsubThemeBuilder.sha1Hex(parentMrmBytes)

                val stagedBundle = StockVietsubThemeBuilder.StagedThemeBundle(
                    localId = newLocalId,
                    title = finalTitle,
                    author = sourceTheme.author,
                    version = sourceTheme.version,
                    uiVersion = uiVersion,
                    adapterVersion = adapterVersion,
                    mrmFile = parentMrmFile,
                    mrmSha1 = parentMrmSha1,
                    totalMrcSize = totalMrcSize,
                    totalStrings = totalStrings,
                    mamlStringsTranslated = mamlStringsTranslated,
                    subModules = stagedSubs
                )

                // 4. Stream .mtz directly to /storage/emulated/0/Download/<SafeTitle>_Vietsub.mtz
                val safeBase = translatedBaseTitle
                    .replace(Regex("[^\\p{L}\\p{N}._-]+"), "_")
                    .trim('_')
                    .take(40)
                    .ifBlank { "HyperVN_Theme" }
                val mtzFileName = "${safeBase}_Vietsub.mtz"
                val tmpMtz = File(workDir, mtzFileName)
                StockVietsubThemeBuilder.buildMtzFileFromStagedBundle(stagedBundle, tmpMtz)
                val savedMtz = writeMtzFileToDownloads(mtzFileName, tmpMtz)

                // 5. If a base Themes .bak exists on the phone, clone it with THIS translated theme + SQLite DB row!
                var backupFolderName: String? = null
                var backupDirPath: String? = null
                var dbRowsInserted = 0
                val origBakPath = findLatestThemeBackupBak()
                if (origBakPath != null) {
                    val localOrigBak = File(workDir, "orig.bak")
                    val localNewBak = File(workDir, "new.bak")
                    val localNewDescript = File(workDir, "descript.xml")
                    if (bridge.pullFileToLocal(origBakPath, localOrigBak) && localOrigBak.isFile && localOrigBak.length() > 0L) {
                        val origBakFile = File(origBakPath)
                        val origBakFileName = origBakFile.name
                        val origParentDir = origBakFile.parent ?: "/storage/emulated/0/MIUI/backup/AllBackup/orig"
                        val origDescriptText = bridge.readTextFile("$origParentDir/descript.xml")
                            ?.takeIf { it.isNotEmpty() && it.length <= 256 * 1024 }

                        val bakBuild = BakArchivePatcher.addStagedThemeToBakFile(
                            sourceBak = localOrigBak,
                            destBak = localNewBak,
                            stagedBundle = stagedBundle,
                            workDir = workDir
                        )
                        dbRowsInserted = bakBuild.dbRowsInserted

                        val (deviceCode, miuiVersion) = queryDeviceBackupProps()
                        val fmt = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                        val origFolderName = File(origParentDir).name
                        var newMillis = System.currentTimeMillis()
                        var candidateFolder = fmt.format(java.util.Date(newMillis))
                        if (candidateFolder == origFolderName) {
                            newMillis += 1_000L
                            candidateFolder = fmt.format(java.util.Date(newMillis))
                        }
                        val targetDir = "/storage/emulated/0/MIUI/backup/AllBackup/$candidateFolder"
                        val newDescriptXml = MiuiBackupDescriptBuilder.buildThemesOnlyDescriptXml(
                            origDescriptXml = origDescriptText,
                            bakFileName = origBakFileName,
                            newBakSizeBytes = localNewBak.length(),
                            newDateMillis = newMillis,
                            deviceCode = deviceCode,
                            miuiVersion = miuiVersion
                        )
                        localNewDescript.writeText(newDescriptXml, StandardCharsets.UTF_8)
                        val pushedBak = bridge.pushLocalFileAtomic(localNewBak, "$targetDir/$origBakFileName")
                        val pushedXml = bridge.pushLocalFileAtomic(localNewDescript, "$targetDir/descript.xml")
                        if (pushedBak && pushedXml) {
                            backupFolderName = candidateFolder
                            backupDirPath = targetDir
                        }
                    }
                }

                DeliveredThemeResult(
                    themeTitle = finalTitle,
                    localId = newLocalId,
                    sourceThemeId = sourceTheme.localId,
                    mtzFileName = mtzFileName,
                    mtzPath = savedMtz.absolutePath,
                    backupFolderName = backupFolderName,
                    backupDirPath = backupDirPath,
                    moduleCount = stagedSubs.size,
                    totalStrings = totalStrings,
                    mamlStringsTranslated = mamlStringsTranslated,
                    dbRowsInserted = dbRowsInserted
                )
            } finally {
                runCatching { workDir.deleteRecursively() }
            }
        }
    }

    private suspend fun queryDeviceBackupProps(): Pair<String, String> {
        var deviceCode = android.os.Build.DEVICE.orEmpty().ifBlank { "xiaomi" }
        var miuiVersion = android.os.Build.VERSION.INCREMENTAL.orEmpty().ifBlank { "OS2.0.0.0" }
        if (bridge.hasPrivilegedShell()) {
            val (_, propsOut) = bridge.execShell(
                "echo __DEV__=\$(getprop ro.product.device); " +
                    "echo __OS__=\$(getprop ro.mi.os.version.name); " +
                    "echo __INC__=\$(getprop ro.build.version.incremental)"
            )
            propsOut.lineSequence().forEach { line ->
                val t = line.trim()
                when {
                    t.startsWith("__DEV__=") -> t.removePrefix("__DEV__=").trim().takeIf { it.isNotEmpty() }?.let { deviceCode = it }
                    t.startsWith("__OS__=") -> t.removePrefix("__OS__=").trim().takeIf { it.isNotEmpty() }?.let { miuiVersion = it }
                    t.startsWith("__INC__=") && miuiVersion == "OS2.0.0.0" -> {
                        t.removePrefix("__INC__=").trim().takeIf { it.isNotEmpty() }?.let { miuiVersion = it }
                    }
                }
            }
        }
        return deviceCode to miuiVersion
    }

    private suspend fun writeMtzToDownloads(fileName: String, bytes: ByteArray): File {
        val staged = File(context.getExternalFilesDir(null) ?: context.filesDir, fileName)
        staged.writeBytes(bytes)
        return writeMtzFileToDownloads(fileName, staged)
    }

    private suspend fun writeMtzFileToDownloads(fileName: String, sourceFile: File): File {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val directTarget = File(downloadsDir, fileName)
        var savedFile: File? = null

        val wroteDirect = runCatching {
            if (downloadsDir.mkdirs() || downloadsDir.isDirectory) {
                sourceFile.inputStream().use { input ->
                    directTarget.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                true
            } else false
        }.getOrDefault(false)

        if (wroteDirect) {
            savedFile = directTarget
        } else if (bridge.hasPrivilegedShell()) {
            val remotePath = "/storage/emulated/0/Download/$fileName"
            if (bridge.pushLocalFileAtomic(sourceFile, remotePath)) {
                savedFile = File(remotePath)
            }
        }

        if (savedFile == null) {
            val fallbackDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "Download").apply { mkdirs() }
            val fallbackFile = File(fallbackDir, fileName)
            sourceFile.inputStream().use { input ->
                fallbackFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            savedFile = fallbackFile
        }
        notifyMediaScanner(savedFile)
        return savedFile
    }

    private fun sha1FileHex(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun deleteGeneratedBackupFolder(backupDirPath: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val norm = backupDirPath.replace('\\', '/').trimEnd('/')
            val rootPrefix = "/storage/emulated/0/MIUI/backup/AllBackup/"
            if (norm.contains("..") || !norm.startsWith(rootPrefix) || norm.removePrefix(rootPrefix).isBlank()) {
                throw IllegalArgumentException("Đường dẫn sao lưu tạm không hợp lệ: $backupDirPath")
            }
            val deleted = bridge.deleteDirectoryRecursive(norm)
            runCatching {
                val origBackupDir = File(backupsRootDir, "bak_orig")
                if (origBackupDir.isDirectory) origBackupDir.deleteRecursively()
            }
            deleted
        }
    }

    private fun notifyMediaScanner(file: File) {
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
        }
    }

    suspend fun getSystemLocales(): String? = withContext(Dispatchers.IO) {
        val (code, out) = bridge.execShell("settings get system system_locales 2>&1")
        if (code == 0 && out.isNotBlank() && !out.equals("null", ignoreCase = true)) out.trim() else null
    }

    fun getSavedPreviousLocale(): String? {
        return localePrefs.getString(KEY_PREVIOUS_LOCALE, null)?.takeIf { it.isNotBlank() }
    }

    suspend fun installStockVietsubTheme(
        modules: List<LocalizationModulePack>,
        profile: LocalizationProfile?,
        includeDarkMode: Boolean = true
    ): Result<StockInstallOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val dataRoot = resolveDataRoot()
                ?: if (bridge.hasPrivilegedShell()) {
                    XIAOMI_DATA_ROOT_CANDIDATES.first()
                } else {
                    bridge.getAppMockDataRoot().absolutePath
                }

            val bundle = StockVietsubThemeBuilder.buildDataBundle(
                modules = modules,
                profile = profile,
                includeDarkMode = includeDarkMode
            )
            val createdPaths = mutableListOf<String>()
            var totalBytes = 0L

            // Clean up legacy self-referencing content/theme/<localId>.mrc from pre-v2.8.2 installs
            bridge.deleteFile("$dataRoot/content/theme/${bundle.localId}.mrc")

            for (sub in bundle.subModules) {
                val mrcPath = "$dataRoot/content/${sub.resourceCode}/${sub.subLocalId}.mrc"
                val subMrmPath = "$dataRoot/meta/${sub.resourceCode}/${sub.subLocalId}.mrm"
                val mrcOk = bridge.writeFileAtomic(mrcPath, sub.mrcBytes)
                if (!mrcOk) {
                    throw IllegalStateException("Không thể ghi module ${sub.resourceCode} vào $mrcPath. Hãy kiểm tra kết nối ADB tích hợp hoặc Shizuku.")
                }
                createdPaths.add(mrcPath)
                totalBytes += sub.mrcBytes.size.toLong()

                val subMrmOk = bridge.writeFileAtomic(subMrmPath, sub.mrmJsonBytes)
                if (!subMrmOk) {
                    throw IllegalStateException("Không thể ghi metadata module ${sub.resourceCode} vào $subMrmPath.")
                }
                createdPaths.add(subMrmPath)
                totalBytes += sub.mrmJsonBytes.size.toLong()
            }

            val mrmPath = "$dataRoot/meta/theme/${bundle.localId}.mrm"
            val mrmOk = bridge.writeFileAtomic(mrmPath, bundle.mrmJsonBytes)
            if (!mrmOk) {
                throw IllegalStateException("Không thể ghi tệp metadata $mrmPath")
            }
            createdPaths.add(mrmPath)
            totalBytes += bundle.mrmJsonBytes.size.toLong()

            val backupDir = File(backupsRootDir, sanitizeId(bundle.localId)).apply { mkdirs() }
            saveBackupManifest(
                backupDir = backupDir,
                record = BackupRecord(
                    themeId = bundle.localId,
                    themeTitle = bundle.title,
                    backupDirPath = backupDir.absolutePath,
                    createdAtMillis = System.currentTimeMillis(),
                    fileCount = 0,
                    totalBytes = totalBytes,
                    fileEntries = emptyList(),
                    createdPaths = createdPaths
                )
            )

            syncThemeManagerPermissionsAndStop(dataRoot)

            // Always persist a standalone .mtz backup copy so the Vietnamese theme survives app close/uninstall
            val backupMtzFile = exportStockVietsubMtz(
                modules = modules,
                profile = profile,
                includeDarkMode = includeDarkMode
            ).getOrNull()?.outputFile

            StockInstallOutcome(
                localId = bundle.localId,
                title = bundle.title,
                moduleCount = bundle.moduleCount,
                totalStrings = bundle.totalStrings,
                mrmPath = mrmPath,
                darkModeIncluded = bundle.darkModeIncluded,
                backupMtzFile = backupMtzFile
            )
        }
    }

    /**
     * Clones an existing theme into a brand-new standalone theme entry inside MIUI/theme/.data
     * without touching or overwriting the original theme, then injects all 20 Vietnamese system
     * modules + Dark Mode + MAML translations.
     */
    suspend fun cloneThemeAsNewVietsub(
        sourceTheme: ThemeRecord,
        selectedModules: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        createMissingModules: Boolean = true,
        translateMamlAndMetadata: Boolean = true,
        useOnlineTranslate: Boolean = false
    ): Result<PatchReport> = withContext(Dispatchers.IO) {
        runCatching {
            val dataRoot = sourceTheme.dataRoot.takeIf { it.isNotBlank() }
                ?: resolveDataRoot()
                ?: throw IllegalStateException("Không xác định được thư mục MIUI/theme/.data")

            val newLocalId = "hypervn_copy_${sha256Hex(sourceTheme.localId.toByteArray(StandardCharsets.UTF_8)).take(10)}"
            val createdPaths = LinkedHashSet<String>()
            val copiedModules = mutableListOf<com.hypervi.app.model.ThemeModuleTarget>()
            val subIdByCode = LinkedHashMap<String, String>()

            // 1. Copy every existing .mrc module + write matching meta/<code>/<subId>.mrm
            for (mod in sourceTheme.modules) {
                val subLocalId = StockVietsubThemeBuilder.deterministicSubLocalId(newLocalId, mod.resourceCode)
                val newMrcPath = "$dataRoot/content/${mod.resourceCode}/$subLocalId.mrc"
                if (bridge.copyFile(mod.mrcPath, newMrcPath)) {
                    createdPaths.add(newMrcPath)
                    subIdByCode[mod.resourceCode] = subLocalId
                    if (mod.resourceCode != "theme") {
                        val subMrmPath = "$dataRoot/meta/${mod.resourceCode}/$subLocalId.mrm"
                        val sizeAndHash = bridge.fileSizeAndSha1(newMrcPath)
                        val mrcSize = sizeAndHash?.first ?: bridge.fileSize(newMrcPath).takeIf { it > 0L } ?: mod.sizeBytes
                        val mrcSha1 = sizeAndHash?.second ?: ""
                        val subMrmBytes = StockVietsubThemeBuilder.buildSubResourceMrmBytes(
                            parentLocalId = newLocalId,
                            subLocalId = subLocalId,
                            resourceCode = mod.resourceCode,
                            mrcSize = mrcSize,
                            mrcSha1 = mrcSha1,
                            title = sourceTheme.title,
                            author = sourceTheme.author,
                            version = sourceTheme.version,
                            uiVersion = sourceTheme.uiVersion
                        )
                        if (bridge.writeFileAtomic(subMrmPath, subMrmBytes)) {
                            createdPaths.add(subMrmPath)
                        }
                    }
                    copiedModules.add(
                        mod.copy(
                            mrcPath = newMrcPath,
                            hasBackup = false
                        )
                    )
                }
            }

            // 2. Clone & rebrand .mrm metadata so Theme Manager treats it as a new standalone local theme
            val mrmObj = readThemeMrmJson(sourceTheme)
            val cleanBaseTitle = sourceTheme.title
                .replace(Regex("\\s*\\(Việt hóa\\)$"), "")
                .trim()
                .ifBlank { "HyperVN Theme" }
            val newTitle = "$cleanBaseTitle (Việt hóa)"

            mrmObj.put("localId", newLocalId)
            mrmObj.put("onlineId", JSONObject.NULL)
            mrmObj.put("assemblyId", newLocalId)
            mrmObj.put("productId", JSONObject.NULL)
            mrmObj.put("price", 0)
            mrmObj.put("bought", true)
            mrmObj.put("check_bought", true)
            mrmObj.put("updatedTime", System.currentTimeMillis())
            mrmObj.put(
                "titles",
                JSONObject().apply {
                    put("vi_VN", newTitle)
                    put("en_US", newTitle)
                    put("zh_CN", newTitle)
                    put("fallback", newTitle)
                }
            )
            val subs = mrmObj.optJSONArray("subResources")
            if (subs != null) {
                for (i in 0 until subs.length()) {
                    val subObj = subs.optJSONObject(i) ?: continue
                    val code = subObj.optString("resourceCode", "").trim()
                    val mappedId = subIdByCode[code]
                        ?: StockVietsubThemeBuilder.deterministicSubLocalId(newLocalId, code.ifEmpty { "sub_$i" })
                    subObj.put("localId", mappedId)
                }
            }

            val newMrmPath = "$dataRoot/meta/theme/$newLocalId.mrm"
            val newMrmBytes = mrmObj.toString(2).toByteArray(StandardCharsets.UTF_8)
            if (!bridge.writeFileAtomic(newMrmPath, newMrmBytes)) {
                throw IllegalStateException("Không thể tạo tệp chủ đề mới $newMrmPath")
            }
            createdPaths.add(newMrmPath)

            val clonedRecord = sourceTheme.copy(
                localId = newLocalId,
                title = newTitle,
                mrmPath = newMrmPath,
                dataRoot = dataRoot,
                modules = copiedModules,
                hasBackup = false,
                isActiveTheme = false
            )

            // 3. Inject all Vietnamese system packs + MAML translation into the new clone
            val report = injectLocalization(
                theme = clonedRecord,
                selectedModules = selectedModules,
                includeDarkMode = includeDarkMode,
                createMissingModules = createMissingModules,
                translateMamlAndMetadata = translateMamlAndMetadata,
                useOnlineTranslate = useOnlineTranslate
            ).getOrThrow()

            // 4. Record every cloned file in backup createdPaths so removing the clone never touches original
            val backupDir = File(backupsRootDir, sanitizeId(newLocalId)).apply { mkdirs() }
            val existingManifest = loadBackupManifest(backupDir)
            val allCreated = LinkedHashSet<String>().apply {
                existingManifest?.createdPaths?.let { addAll(it) }
                addAll(createdPaths)
            }
            saveBackupManifest(
                backupDir = backupDir,
                record = BackupRecord(
                    themeId = newLocalId,
                    themeTitle = newTitle,
                    backupDirPath = backupDir.absolutePath,
                    createdAtMillis = System.currentTimeMillis(),
                    fileCount = 0,
                    totalBytes = copiedModules.sumOf { it.sizeBytes } + newMrmBytes.size.toLong(),
                    fileEntries = emptyList(),
                    createdPaths = allCreated.toList()
                )
            )

            syncThemeManagerPermissionsAndStop(dataRoot)

            report.copy(themeId = newLocalId, themeTitle = newTitle)
        }
    }

    suspend fun exportStockVietsubMtz(
        modules: List<LocalizationModulePack>,
        profile: LocalizationProfile?,
        includeDarkMode: Boolean = true
    ): Result<StockMtzExportOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val mtz = StockVietsubThemeBuilder.buildMtzBytes(
                modules = modules,
                profile = profile,
                includeDarkMode = includeDarkMode
            )
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val directTarget = File(downloadsDir, StockVietsubThemeBuilder.STOCK_MTZ_FILENAME)
            var savedFile: File? = null

            // Primary target: /storage/emulated/0/Download/HyperVN_Stock_Vietsub.mtz directly
            val wroteDirect = runCatching {
                if (downloadsDir.mkdirs() || downloadsDir.isDirectory) {
                    directTarget.writeBytes(mtz.mtzBytes)
                    true
                } else false
            }.getOrDefault(false)

            if (wroteDirect) {
                savedFile = directTarget
            } else if (bridge.hasPrivilegedShell()) {
                val staged = File(context.getExternalFilesDir(null) ?: context.filesDir, StockVietsubThemeBuilder.STOCK_MTZ_FILENAME)
                staged.writeBytes(mtz.mtzBytes)
                val remotePath = "/storage/emulated/0/Download/${StockVietsubThemeBuilder.STOCK_MTZ_FILENAME}"
                if (bridge.pushLocalFileAtomic(staged, remotePath)) {
                    savedFile = File(remotePath)
                }
            }

            if (savedFile == null) {
                val fallbackDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "Download").apply { mkdirs() }
                val fallbackFile = File(fallbackDir, StockVietsubThemeBuilder.STOCK_MTZ_FILENAME)
                fallbackFile.writeBytes(mtz.mtzBytes)
                savedFile = fallbackFile
            }
            notifyMediaScanner(savedFile)

            StockMtzExportOutcome(
                outputFile = savedFile,
                moduleCount = mtz.moduleCount,
                totalStrings = mtz.totalStrings
            )
        }
    }

    private suspend fun syncThemeManagerPermissionsAndStop(dataRoot: String) {
        if (!bridge.hasPrivilegedShell() || dataRoot.isBlank()) return
        val qMeta = EmbeddedAdbManager.shellQuote("$dataRoot/meta")
        val qContent = EmbeddedAdbManager.shellQuote("$dataRoot/content")
        val cmd = "chmod -R a+rX $qMeta $qContent 2>/dev/null || true; " +
            "rm -rf /storage/emulated/0/Android/data/com.android.thememanager/cache/* 2>/dev/null || true; " +
            "am force-stop com.android.thememanager"
        bridge.execShell(cmd)
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) {
                "Tệp đã chọn vượt quá giới hạn an toàn (${maxBytes / (1024 * 1024)} MB)"
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    suspend fun setSystemLocale(localeTag: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val current = getSystemLocales()
        if (current != null && !current.equals(localeTag, ignoreCase = true) && getSavedPreviousLocale() == null) {
            localePrefs.edit().putString(KEY_PREVIOUS_LOCALE, current).apply()
        }
        val (code, out) = bridge.execShell("settings put system system_locales $localeTag 2>&1")
        if (ShellOutputGuard.isCommandSucceeded(code, out)) {
            Pair(true, "Đã chuyển ngôn ngữ hệ thống sang $localeTag")
        } else {
            val fallback = out.ifBlank { "Không thể thay đổi system_locales (cần ADB tích hợp / Shizuku)" }
            Pair(false, ShellOutputGuard.explainFailureOrFallback(out, fallback))
        }
    }

    suspend fun setSystemLocaleVi(): Pair<Boolean, String> = setSystemLocale("vi-VN,en-US")

    suspend fun restorePreviousSystemLocale(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val target = getSavedPreviousLocale() ?: "en-US,zh-CN"
        val (code, out) = bridge.execShell("settings put system system_locales $target 2>&1")
        if (ShellOutputGuard.isCommandSucceeded(code, out)) {
            localePrefs.edit().remove(KEY_PREVIOUS_LOCALE).apply()
            Pair(true, "Đã khôi phục ngôn ngữ gốc ($target)")
        } else {
            val fallback = out.ifBlank { "Không thể khôi phục system_locales" }
            Pair(false, ShellOutputGuard.explainFailureOrFallback(out, fallback))
        }
    }

    private suspend fun updateSubResourceMrmMetadata(
        dataRoot: String,
        resourceCode: String,
        mrcPath: String,
        patchedBytes: ByteArray,
        backupDir: File,
        existingBackupManifest: BackupRecord?,
        collector: MutableList<BackupFileEntry>
    ) {
        if (dataRoot.isBlank() || resourceCode == "theme") return
        val fileName = mrcPath.replace('\\', '/').substringAfterLast('/')
        val subLocalId = fileName.removeSuffix(".mrc").removeSuffix(".MRC").trim()
        if (subLocalId.isEmpty() || subLocalId.contains('/')) return
        val subMrmPath = "$dataRoot/meta/$resourceCode/$subLocalId.mrm"
        val origSubMrmText = bridge.readTextFile(subMrmPath) ?: return
        val origSubMrm = origSubMrmText.toByteArray(StandardCharsets.UTF_8)
        val updated = runCatching {
            val root = JSONObject(origSubMrmText.trimStart('\uFEFF'))
            root.put("size", patchedBytes.size.toLong())
            root.put("hash", StockVietsubThemeBuilder.sha1Hex(patchedBytes))
            root.put("updatedTime", System.currentTimeMillis())
            root.toString(2).toByteArray(StandardCharsets.UTF_8)
        }.getOrNull() ?: return
        backupOriginalFileIfNeeded(
            backupDir = backupDir,
            existingManifest = existingBackupManifest,
            resourceCode = "_submrm_${resourceCode}_$subLocalId",
            originalPath = subMrmPath,
            originalBytes = origSubMrm,
            collector = collector
        )
        bridge.writeFileAtomic(subMrmPath, updated)
    }

    private fun backupOriginalFileIfNeeded(
        backupDir: File,
        existingManifest: BackupRecord?,
        resourceCode: String,
        originalPath: String,
        originalBytes: ByteArray,
        collector: MutableList<BackupFileEntry>
    ) {
        val existing = existingManifest?.fileEntries?.firstOrNull { it.originalPath == originalPath }
        if (existing != null && File(existing.backupFilePath).isFile) {
            collector.add(existing)
        } else {
            val backupFile = File(backupDir, "${sanitizeId(resourceCode)}.orig")
            backupFile.writeBytes(originalBytes)
            collector.add(
                BackupFileEntry(
                    resourceCode = resourceCode,
                    originalPath = originalPath,
                    backupFilePath = backupFile.absolutePath,
                    sizeBytes = originalBytes.size.toLong(),
                    sha256 = sha256Hex(originalBytes)
                )
            )
        }
    }

    private fun appendSubResourcesToMrm(
        mrmJsonBytes: ByteArray,
        newSubResources: List<Pair<String, String>>
    ): ByteArray? {
        return runCatching {
            val root = JSONObject(mrmJsonBytes.toString(StandardCharsets.UTF_8).trimStart('\uFEFF'))
            val subs = root.optJSONArray("subResources") ?: JSONArray().also { root.put("subResources", it) }
            val existingCodes = HashSet<String>()
            for (i in 0 until subs.length()) {
                subs.optJSONObject(i)?.optString("resourceCode")?.let { existingCodes.add(it) }
            }
            for ((code, subLocalId) in newSubResources) {
                if (code !in existingCodes && code != "theme") {
                    subs.put(JSONObject().apply {
                        put("localId", subLocalId)
                        put("resourceCode", code)
                        put("extraMeta", JSONObject())
                        put("metaPath", JSONObject.NULL)
                        put("contentPath", JSONObject.NULL)
                    })
                    existingCodes.add(code)
                }
            }
            root.toString(2).toByteArray(StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun createEmptyZipBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { /* empty valid zip */ }
        return out.toByteArray()
    }

    private fun tryStartActivity(intent: Intent): Boolean {
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun saveBackupManifest(backupDir: File, record: BackupRecord) {
        val json = JSONObject().apply {
            put("themeId", record.themeId)
            put("themeTitle", record.themeTitle)
            put("backupDirPath", record.backupDirPath)
            put("createdAtMillis", record.createdAtMillis)
            put("files", JSONArray().apply {
                for (entry in record.fileEntries) {
                    put(JSONObject().apply {
                        put("resourceCode", entry.resourceCode)
                        put("originalPath", entry.originalPath)
                        put("backupFilePath", entry.backupFilePath)
                        put("sizeBytes", entry.sizeBytes)
                        put("sha256", entry.sha256)
                    })
                }
            })
            put("createdPaths", JSONArray().apply {
                record.createdPaths.forEach { put(it) }
            })
        }
        File(backupDir, "manifest.json").writeText(json.toString(2), StandardCharsets.UTF_8)
    }

    private fun loadBackupManifest(backupDir: File): BackupRecord? {
        val manifestFile = File(backupDir, "manifest.json")
        if (!manifestFile.isFile) return null
        return runCatching {
            val json = JSONObject(manifestFile.readText(StandardCharsets.UTF_8))
            val filesArr = json.optJSONArray("files") ?: JSONArray()
            val entries = mutableListOf<BackupFileEntry>()
            for (i in 0 until filesArr.length()) {
                val obj = filesArr.getJSONObject(i)
                entries.add(
                    BackupFileEntry(
                        resourceCode = obj.getString("resourceCode"),
                        originalPath = obj.getString("originalPath"),
                        backupFilePath = obj.getString("backupFilePath"),
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        sha256 = obj.optString("sha256", "")
                    )
                )
            }
            val createdArr = json.optJSONArray("createdPaths")
            val createdPaths = mutableListOf<String>()
            if (createdArr != null) {
                for (i in 0 until createdArr.length()) {
                    createdArr.optString(i)?.takeIf { it.isNotBlank() }?.let { createdPaths.add(it) }
                }
            }
            BackupRecord(
                themeId = json.getString("themeId"),
                themeTitle = json.getString("themeTitle"),
                backupDirPath = json.optString("backupDirPath", backupDir.absolutePath),
                createdAtMillis = json.optLong("createdAtMillis", manifestFile.lastModified()),
                fileCount = entries.size,
                totalBytes = entries.sumOf { it.sizeBytes },
                fileEntries = entries,
                createdPaths = createdPaths
            )
        }.getOrNull()
    }

    private suspend fun readThemeMrmJson(theme: ThemeRecord): JSONObject {
        val liveText = bridge.readTextFile(theme.mrmPath)?.trimStart('\uFEFF')
        if (!liveText.isNullOrBlank()) {
            val parsed = runCatching { JSONObject(liveText) }.getOrNull()
            if (parsed != null) return parsed
        }
        val cachedText = theme.rawMrmJson?.trimStart('\uFEFF')
        if (!cachedText.isNullOrBlank()) {
            val parsed = runCatching { JSONObject(cachedText) }.getOrNull()
            if (parsed != null) return parsed
        }
        throw IllegalStateException(
            "Không đọc được tệp .mrm gốc của chủ đề ${theme.title} (${theme.mrmPath}). Hãy kiểm tra kết nối ADB không dây rồi bấm Quét lại."
        )
    }

    private fun sanitizeId(raw: String): String {
        return raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
