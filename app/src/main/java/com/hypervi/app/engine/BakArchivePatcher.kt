package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationModulePack
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import java.util.zip.ZipOutputStream

/**
 * Streaming patcher for Xiaomi MIUI/HyperOS Local Backup files
 * (`MIUI/backup/AllBackup/<ts>/Themes(com.android.thememanager).bak`):
 * - Streams disk-to-disk so large 100-250 MB backups never cause OutOfMemoryError.
 * - Preserves the exact "MIUI BACKUP" binary header and all internal Theme Manager
 *   databases, SharedPreferences, and DRM rights entries byte-for-byte.
 * - Supports POSIX USTAR `prefix`, GNU `@LongLink` (`'L'`), and PAX extended headers (`'x'`)
 *   so long `.data/content/<pkg>/<uuid>.mrc` paths (>100 bytes) are never skipped.
 * - Patches existing `.mrc` files (system `theme_values.xml` Light+Dark or MAML XMLs),
 *   synchronizes matching sub-resource `.mrm` `size`/`hash` fields, and injects missing
 *   system module `.mrc` + `.mrm` entries into discovered themes inside the archive.
 */
object BakArchivePatcher {

    private val USTAR_MAGIC = "ustar".toByteArray(StandardCharsets.US_ASCII)
    internal const val TAR_BLOCK = 512
    private const val MAX_BAK_BYTES = 250L * 1024L * 1024L
    private const val MAX_HEADER_SCAN_BYTES = 65_536
    private const val MAX_PATCHABLE_MRC_BYTES = 32L * 1024L * 1024L
    private const val MAX_DB_EXTRACT_BYTES = 32L * 1024L * 1024L
    private const val MAX_MRM_BYTES = 512L * 1024L
    private const val MAX_SUB_MRM_BUFFER_BYTES = 256L * 1024L
    private const val IO_BUF_SIZE = 64 * 1024
    private const val DEFAULT_TAR_DATA_PREFIX = "apps/com.android.thememanager/ef/MIUI/theme/.data"

    internal data class BakContainerInfo(
        val prefixBytes: ByteArray,
        val tarOffset: Int,
        val isZlibCompressed: Boolean
    )

    data class StandaloneBakBuildOutcome(
        val modulesAdded: Int,
        val totalStrings: Int,
        val dbTablesUpdated: Int,
        val dbRowsInserted: Int,
        val wasZlibCompressed: Boolean,
        val totalTarEntriesPreserved: Int,
        val dataPrefixUsed: String
    )

    data class BakPatchOutcome(
        val patchedBytes: ByteArray = ByteArray(0),
        val patchedMrcEntries: Int,
        val injectedMrcEntries: Int = 0,
        val updatedSubMrmEntries: Int = 0,
        val systemStringsInjected: Int,
        val mamlStringsTranslated: Int,
        val totalTarEntriesPreserved: Int,
        val themesDiscovered: Int = 0
    )

    internal data class TarMeta(
        val fullName: String,
        val typeFlag: Byte,
        val size: Long,
        val origHeader: ByteArray,
        val paxPayload: ByteArray? = null,
        val paxHeader: ByteArray? = null,
        val longLinkPayload: ByteArray? = null,
        val longLinkHeader: ByteArray? = null
    )

    private data class PlannedInjection(
        val themeMrmPath: String,
        val themeLocalId: String,
        val title: String,
        val author: String,
        val version: String,
        val uiVersion: Int,
        val adapterVersion: String,
        val pack: LocalizationModulePack,
        val subLocalId: String,
        val mrcPath: String,
        val subMrmPath: String
    )

    private data class DeferredSubMrm(
        val path: String,
        val meta: TarMeta,
        val bytes: ByteArray
    )

    fun patchBakFile(
        sourceBak: File,
        destBak: File,
        systemPacks: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        mamlTranslator: MamlThemeTranslator? = null,
        injectMissingModules: Boolean = true
    ): BakPatchOutcome {
        require(sourceBak.isFile) { "Không tìm thấy tệp sao lưu .bak nguồn" }
        require(sourceBak.length() <= MAX_BAK_BYTES) { "Tệp .bak vượt quá giới hạn an toàn 250 MB" }

        val container = detectBakContainer(sourceBak)
        destBak.parentFile?.mkdirs()

        if (!container.isZlibCompressed) {
            return BufferedOutputStream(destBak.outputStream(), IO_BUF_SIZE).use { out ->
                patchStreaming(
                    openInput = { BufferedInputStream(sourceBak.inputStream(), IO_BUF_SIZE) },
                    tarStart = container.tarOffset,
                    out = out,
                    systemPacks = systemPacks,
                    includeDarkMode = includeDarkMode,
                    mamlTranslator = mamlTranslator,
                    injectMissingModules = injectMissingModules,
                    returnBytes = false
                )
            }
        }

        val tmpRawTar = File.createTempFile("hypervn_inflated_", ".tar", destBak.parentFile)
        val tmpPatchedTar = File.createTempFile("hypervn_patched_", ".tar", destBak.parentFile)
        try {
            inflateContainerToTar(sourceBak, container, tmpRawTar)
            val outcome = BufferedOutputStream(tmpPatchedTar.outputStream(), IO_BUF_SIZE).use { out ->
                patchStreaming(
                    openInput = { BufferedInputStream(tmpRawTar.inputStream(), IO_BUF_SIZE) },
                    tarStart = 0,
                    out = out,
                    systemPacks = systemPacks,
                    includeDarkMode = includeDarkMode,
                    mamlTranslator = mamlTranslator,
                    injectMissingModules = injectMissingModules,
                    returnBytes = false
                )
            }
            deflateTarToContainer(tmpPatchedTar, container.prefixBytes, destBak)
            return outcome
        } finally {
            runCatching { tmpRawTar.delete() }
            runCatching { tmpPatchedTar.delete() }
        }
    }

    fun patchBakBytes(
        bakBytes: ByteArray,
        systemPacks: List<LocalizationModulePack>,
        includeDarkMode: Boolean = true,
        mamlTranslator: MamlThemeTranslator? = null,
        injectMissingModules: Boolean = true
    ): BakPatchOutcome {
        val probeLen = bakBytes.size.coerceAtMost(MAX_HEADER_SCAN_BYTES)
        val container = detectBakContainer(bakBytes.copyOfRange(0, probeLen))

        if (!container.isZlibCompressed) {
            val out = ByteArrayOutputStream(bakBytes.size + 65536)
            return patchStreaming(
                openInput = { ByteArrayInputStream(bakBytes) },
                tarStart = container.tarOffset,
                out = out,
                systemPacks = systemPacks,
                includeDarkMode = includeDarkMode,
                mamlTranslator = mamlTranslator,
                injectMissingModules = injectMissingModules,
                returnBytes = true
            ).copy(patchedBytes = out.toByteArray())
        }

        val rawTarBytes = InflaterInputStream(
            ByteArrayInputStream(bakBytes, container.tarOffset, bakBytes.size - container.tarOffset)
        ).use { it.readBytes() }
        val patchedTarOut = ByteArrayOutputStream(rawTarBytes.size + 65536)
        val outcome = patchStreaming(
            openInput = { ByteArrayInputStream(rawTarBytes) },
            tarStart = 0,
            out = patchedTarOut,
            systemPacks = systemPacks,
            includeDarkMode = includeDarkMode,
            mamlTranslator = mamlTranslator,
            injectMissingModules = injectMissingModules,
            returnBytes = true
        )
        val finalOut = ByteArrayOutputStream(container.prefixBytes.size + patchedTarOut.size())
        finalOut.write(container.prefixBytes)
        DeflaterOutputStream(finalOut).use { deflater ->
            deflater.write(patchedTarOut.toByteArray())
        }
        return outcome.copy(patchedBytes = finalOut.toByteArray())
    }

    /**
     * Clones a real Theme Manager `.bak` archive into a brand-new `.bak` containing all original
     * entries untouched PLUS a standalone Global-safe Vietnamese theme under `.data/` and
     * registered in `apps/com.android.thememanager/db/<name>.db` SQLite databases.
     */
    fun addStandaloneThemeToBakFile(
        sourceBak: File,
        destBak: File,
        stockBundle: StockVietsubThemeBuilder.StockThemeBuildResult,
        workDir: File,
        dbPatcher: ((File, StockVietsubThemeBuilder.StockThemeBuildResult) -> ThemeBackupDbPatcher.DbPatchResult)? =
            ThemeBackupDbPatcher::patchDatabaseFile
    ): StandaloneBakBuildOutcome {
        val stageDir = File(workDir, "stock_stage_${System.nanoTime()}").apply { mkdirs() }
        return try {
            val staged = StockVietsubThemeBuilder.writeStockBundleToStageDir(stockBundle, stageDir)
            addStagedThemeToBakFile(
                sourceBak = sourceBak,
                destBak = destBak,
                stagedBundle = staged,
                workDir = workDir,
                dbPatcher = if (dbPatcher != null) {
                    { dbFile, _ -> dbPatcher(dbFile, stockBundle) }
                } else null
            )
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    /**
     * Streams a disk-staged translated theme (any Store/local theme or the built-in Stock theme)
     * into a cloned `.bak` archive while keeping all original Store themes and `rights/` untouched
     * and registering the new theme in `apps/com.android.thememanager/db/<name>.db`.
     */
    fun addStagedThemeToBakFile(
        sourceBak: File,
        destBak: File,
        stagedBundle: StockVietsubThemeBuilder.StagedThemeBundle,
        workDir: File,
        dbPatcher: ((File, StockVietsubThemeBuilder.StagedThemeBundle) -> ThemeBackupDbPatcher.DbPatchResult)? =
            ThemeBackupDbPatcher::patchDatabaseFile
    ): StandaloneBakBuildOutcome {
        require(sourceBak.isFile) { "Không tìm thấy tệp sao lưu .bak nguồn" }
        require(sourceBak.length() <= MAX_BAK_BYTES) { "Tệp .bak vượt quá giới hạn an toàn 250 MB" }
        workDir.mkdirs()

        val container = detectBakContainer(sourceBak)
        val tmpRawTar = if (container.isZlibCompressed) File(workDir, "raw_${System.nanoTime()}.tar") else null
        val tmpOutTar = if (container.isZlibCompressed) File(workDir, "out_${System.nanoTime()}.tar") else null
        val dbStageDir = File(workDir, "db_stage_${System.nanoTime()}").apply { mkdirs() }

        try {
            val tarSourceFile = if (container.isZlibCompressed) {
                inflateContainerToTar(sourceBak, container, tmpRawTar!!)
                tmpRawTar
            } else {
                sourceBak
            }
            val tarSourceStart = if (container.isZlibCompressed) 0 else container.tarOffset

            // Pass 1: detect .data prefix and extract apps/com.android.thememanager/db/<name>.db (+ -wal/-shm)
            var dataPrefix: String? = null
            val extractedDbEntries = LinkedHashMap<String, File>()
            val companionPathsByDbPath = HashMap<String, MutableList<String>>()
            val ioBuf = ByteArray(IO_BUF_SIZE)

            BufferedInputStream(tarSourceFile.inputStream(), IO_BUF_SIZE).use { input ->
                skipFully(input, tarSourceStart.toLong())
                while (true) {
                    val meta = readNextTarEntryMeta(input) ?: break
                    val norm = normalizeTarPath(meta.fullName)
                    if (dataPrefix == null) {
                        val idx = norm.indexOf("/.data/")
                        if (idx >= 0) dataPrefix = norm.substring(0, idx + "/.data".length)
                        else if (norm.startsWith(".data/")) dataPrefix = ".data"
                    }

                    val isDbOrWal = isRegularFile(meta.typeFlag) &&
                        !norm.contains("..") &&
                        norm.contains("com.android.thememanager/db/") &&
                        meta.size in 1L..MAX_DB_EXTRACT_BYTES &&
                        (norm.endsWith(".db", ignoreCase = true) ||
                            norm.endsWith(".db-wal", ignoreCase = true) ||
                            norm.endsWith(".db-shm", ignoreCase = true))

                    if (isDbOrWal) {
                        val fileName = norm.substringAfterLast('/')
                        val staged = File(dbStageDir, fileName)
                        staged.outputStream().use { fos ->
                            copyExact(input, fos, meta.size, ioBuf)
                        }
                        if (!skipPadding(input, meta.size)) break
                        if (norm.endsWith(".db", ignoreCase = true)) {
                            extractedDbEntries[norm] = staged
                        } else {
                            val baseDbPath = norm.removeSuffix("-wal").removeSuffix("-shm")
                            companionPathsByDbPath.getOrPut(baseDbPath) { mutableListOf() }.add(norm)
                        }
                    } else {
                        if (!skipEntryDataAndPadding(input, meta.size)) break
                    }
                }
            }

            // Patch extracted SQLite DBs in-place (with companion -wal folded via wal_checkpoint)
            var dbTablesUpdated = 0
            var dbRowsInserted = 0
            val modifiedDbMap = HashMap<String, File>()
            val skipStaleWalPaths = HashSet<String>()
            if (dbPatcher != null) {
                for ((normDbPath, stagedDb) in extractedDbEntries) {
                    val res = runCatching { dbPatcher(stagedDb, stagedBundle) }.getOrNull()
                    if (res != null && res.modified && stagedDb.isFile) {
                        modifiedDbMap[normDbPath] = stagedDb
                        dbTablesUpdated += res.tablesUpdated
                        dbRowsInserted += res.rowsInserted
                        companionPathsByDbPath[normDbPath]?.let { skipStaleWalPaths.addAll(it) }
                    }
                }
            }

            val resolvedPrefix = dataPrefix ?: DEFAULT_TAR_DATA_PREFIX
            val ownedIds = HashSet<String>().apply {
                add(stagedBundle.localId)
                stagedBundle.subModules.forEach { add(it.subLocalId) }
            }

            // Pass 2: stream original entries + replace patched DBs + stream new translated theme from disk
            var preservedCount = 0
            val targetOutFile = tmpOutTar ?: destBak
            targetOutFile.parentFile?.mkdirs()

            BufferedOutputStream(targetOutFile.outputStream(), IO_BUF_SIZE).use { out ->
                BufferedInputStream(tarSourceFile.inputStream(), IO_BUF_SIZE).use { input ->
                    if (!container.isZlibCompressed) {
                        copyExact(input, out, tarSourceStart.toLong(), ioBuf)
                    } else {
                        skipFully(input, tarSourceStart.toLong())
                    }

                    while (true) {
                        val meta = readNextTarEntryMeta(input) ?: break
                        val norm = normalizeTarPath(meta.fullName)

                        val isOwnedOldEntry = isRegularFile(meta.typeFlag) &&
                            norm.contains(".data/") &&
                            ownedIds.any { id -> norm.endsWith("/$id.mrm") || norm.endsWith("/$id.mrc") }

                        if (isOwnedOldEntry || norm in skipStaleWalPaths) {
                            if (!skipEntryDataAndPadding(input, meta.size)) break
                            continue
                        }

                        val patchedDb = modifiedDbMap[norm]
                        if (patchedDb != null) {
                            if (!skipEntryDataAndPadding(input, meta.size)) break
                            val dbBytes = patchedDb.readBytes()
                            writePreservedEntry(out, meta, dbBytes, meta.size)
                            preservedCount++
                            continue
                        }

                        writeEntryPrefixHeaders(out, meta, meta.size)
                        if (!copyExact(input, out, meta.size, ioBuf)) break
                        writePadding(out, meta.size)
                        if (!skipPadding(input, meta.size)) break
                        preservedCount++
                    }
                }

                // Append standalone Global-safe translated theme (.mrm + all .mrc + all sub-.mrm)
                writeNewTarEntryFromFile(out, "$resolvedPrefix/meta/theme/${stagedBundle.localId}.mrm", stagedBundle.mrmFile, ioBuf)
                preservedCount++
                for (sub in stagedBundle.subModules) {
                    if (sub.mrcFile.isFile) {
                        writeNewTarEntryFromFile(out, "$resolvedPrefix/content/${sub.resourceCode}/${sub.subLocalId}.mrc", sub.mrcFile, ioBuf)
                        preservedCount++
                    }
                    if (sub.mrmFile.isFile) {
                        writeNewTarEntryFromFile(out, "$resolvedPrefix/meta/${sub.resourceCode}/${sub.subLocalId}.mrm", sub.mrmFile, ioBuf)
                        preservedCount++
                    }
                }

                out.write(ByteArray(TAR_BLOCK * 2))
                out.flush()
            }

            if (container.isZlibCompressed) {
                deflateTarToContainer(tmpOutTar!!, container.prefixBytes, destBak)
            }

            return StandaloneBakBuildOutcome(
                modulesAdded = stagedBundle.subModules.size,
                totalStrings = stagedBundle.totalStrings,
                dbTablesUpdated = dbTablesUpdated,
                dbRowsInserted = dbRowsInserted,
                wasZlibCompressed = container.isZlibCompressed,
                totalTarEntriesPreserved = preservedCount,
                dataPrefixUsed = resolvedPrefix
            )
        } finally {
            runCatching { tmpRawTar?.delete() }
            runCatching { tmpOutTar?.delete() }
            runCatching { dbStageDir.deleteRecursively() }
        }
    }

    private fun patchStreaming(
        openInput: () -> InputStream,
        tarStart: Int,
        out: OutputStream,
        systemPacks: List<LocalizationModulePack>,
        includeDarkMode: Boolean,
        mamlTranslator: MamlThemeTranslator?,
        injectMissingModules: Boolean,
        @Suppress("UNUSED_PARAMETER") returnBytes: Boolean
    ): BakPatchOutcome {
        val packByCode = systemPacks.associateBy { it.resourceCode }
        val packByPkg = systemPacks.associateBy { it.packageName }

        // Pass 1: discover .data prefix, existing files, and parent theme .mrm metadata
        var dataPrefix: String? = null
        val existingPaths = HashSet<String>()
        val themeMrms = LinkedHashMap<String, ByteArray>()

        openInput().use { input ->
            skipFully(input, tarStart.toLong())
            while (true) {
                val meta = readNextTarEntryMeta(input) ?: break
                val norm = normalizeTarPath(meta.fullName)
                if (dataPrefix == null) {
                    val dataIdx = norm.indexOf("/.data/")
                    if (dataIdx >= 0) {
                        dataPrefix = norm.substring(0, dataIdx + "/.data".length)
                    } else if (norm.startsWith(".data/")) {
                        dataPrefix = ".data"
                    }
                }
                if (isRegularFile(meta.typeFlag) && !norm.contains("..")) {
                    existingPaths.add(norm)
                }

                val isThemeMrm = isRegularFile(meta.typeFlag) &&
                    !norm.contains("..") &&
                    norm.contains(".data/meta/theme/") &&
                    norm.endsWith(".mrm", ignoreCase = true) &&
                    meta.size in 1L..MAX_MRM_BYTES

                if (isThemeMrm) {
                    val payload = readExactBytes(input, meta.size.toInt()) ?: break
                    skipPadding(input, meta.size)
                    themeMrms[norm] = payload
                } else {
                    if (!skipEntryDataAndPadding(input, meta.size)) break
                }
            }
        }

        // Plan missing system module injections per discovered theme
        val plannedInjections = mutableListOf<PlannedInjection>()
        val injectionsByThemePath = LinkedHashMap<String, MutableList<PlannedInjection>>()
        val scheduledMrcPaths = HashSet<String>()

        if (injectMissingModules && dataPrefix != null && themeMrms.isNotEmpty()) {
            val activePacks = systemPacks.filter { it.entries.isNotEmpty() && it.resourceCode != "theme" }
            for ((themePath, mrmBytes) in themeMrms) {
                val json = runCatching {
                    JSONObject(mrmBytes.toString(StandardCharsets.UTF_8).trimStart('\uFEFF'))
                }.getOrNull() ?: continue

                val stem = themePath.substringAfterLast('/').removeSuffix(".mrm").trim()
                val localId = json.optString("localId", "").trim().ifEmpty { stem }
                if (localId.isEmpty() || localId.contains('/') || localId.contains("..")) continue

                val title = readLocalizedField(json, "titles", "title") ?: localId
                val author = readLocalizedField(json, "authors", "author")
                    ?: readLocalizedField(json, "designers", "designer")
                    ?: StockVietsubThemeBuilder.STOCK_AUTHOR
                val version = json.optString("version", "1.0").trim().ifEmpty { "1.0" }
                val uiVersion = json.optInt("uiVersion", json.optInt("platform", 16))
                val adapterVersion = json.optString("miuiAdapterVersion", "3.2").trim().ifEmpty { "3.2" }

                val existingCodes = HashSet<String>()
                val subs = json.optJSONArray("subResources")
                if (subs != null) {
                    for (i in 0 until subs.length()) {
                        subs.optJSONObject(i)?.optString("resourceCode")?.trim()?.let { code ->
                            if (code.isNotEmpty()) existingCodes.add(code)
                        }
                    }
                }

                for (pack in activePacks) {
                    if (pack.resourceCode in existingCodes) continue
                    val subLocalId = StockVietsubThemeBuilder.deterministicSubLocalId(localId, pack.resourceCode)
                    val mrcPath = "$dataPrefix/content/${pack.resourceCode}/$subLocalId.mrc"
                    val subMrmPath = "$dataPrefix/meta/${pack.resourceCode}/$subLocalId.mrm"
                    if (mrcPath in existingPaths || !scheduledMrcPaths.add(mrcPath)) continue

                    val plan = PlannedInjection(
                        themeMrmPath = themePath,
                        themeLocalId = localId,
                        title = title,
                        author = author,
                        version = version,
                        uiVersion = uiVersion,
                        adapterVersion = adapterVersion,
                        pack = pack,
                        subLocalId = subLocalId,
                        mrcPath = mrcPath,
                        subMrmPath = subMrmPath
                    )
                    plannedInjections.add(plan)
                    injectionsByThemePath.getOrPut(themePath) { mutableListOf() }.add(plan)
                }
            }
        }

        // Pre-build injected module payloads so we can update parent .mrm sizes accurately during Pass 2
        val builtInjections = LinkedHashMap<String, Pair<ByteArray, ByteArray>>() // mrcPath -> (mrcBytes, subMrmBytes)
        val injectionStringsByPath = HashMap<String, Int>()
        val injectedAddedSizeByTheme = HashMap<String, Long>()

        if (plannedInjections.isNotEmpty()) {
            val emptyZip = createEmptyZipBytes()
            for (plan in plannedInjections) {
                val outcome = MrcArchivePatcher.patchMrcBytes(
                    originalMrcBytes = emptyZip,
                    entries = plan.pack.entries,
                    includeDarkMode = includeDarkMode
                )
                val subMrmBytes = StockVietsubThemeBuilder.buildSubResourceMrmBytes(
                    parentLocalId = plan.themeLocalId,
                    subLocalId = plan.subLocalId,
                    resourceCode = plan.pack.resourceCode,
                    mrcBytes = outcome.patchedZipBytes,
                    title = plan.title,
                    author = plan.author,
                    version = plan.version,
                    uiVersion = plan.uiVersion,
                    adapterVersion = plan.adapterVersion
                )
                builtInjections[plan.mrcPath] = outcome.patchedZipBytes to subMrmBytes
                injectionStringsByPath[plan.mrcPath] = outcome.addedStrings + outcome.updatedStrings
                injectedAddedSizeByTheme[plan.themeMrmPath] =
                    (injectedAddedSizeByTheme[plan.themeMrmPath] ?: 0L) + outcome.patchedZipBytes.size.toLong()
            }
        }

        // Pass 2: stream output .bak
        var patchedMrcCount = 0
        var injectedMrcCount = 0
        var updatedSubMrmCount = 0
        var totalSystemStrings = 0
        var totalMamlStrings = 0
        var totalEntries = 0

        val updatedSubMeta = HashMap<String, Pair<Long, String>>() // subMrmPath -> (size, sha1)
        val processedMrcKeys = HashSet<String>() // "<slot>/<subId>"
        val deferredSubMrms = mutableListOf<DeferredSubMrm>()
        val ioBuf = ByteArray(IO_BUF_SIZE)

        openInput().use { input ->
            // 1. Copy MIUI BACKUP binary header verbatim
            copyExact(input, out, tarStart.toLong(), ioBuf)

            while (true) {
                val meta = readNextTarEntryMeta(input) ?: break
                val norm = normalizeTarPath(meta.fullName)
                val isRegular = isRegularFile(meta.typeFlag) && !norm.contains("..")

                val contentIdx = if (isRegular) norm.indexOf(".data/content/") else -1
                if (contentIdx >= 0 && meta.size in 1L..MAX_PATCHABLE_MRC_BYTES && norm.endsWith(".mrc", ignoreCase = true)) {
                    val rest = norm.substring(contentIdx + ".data/content/".length)
                    val slot = rest.substringBefore('/')
                    val subFile = rest.substringAfter('/', "")
                    val subId = subFile.removeSuffix(".mrc").removeSuffix(".MRC")
                    val canPatchMaml = mamlTranslator != null && slot in MamlThemeTranslator.MAML_MODULE_CODES
                    val matchedPack = packByCode[slot]
                        ?: packByPkg[slot]
                        ?: packByPkg[MrmFileParser.RESOURCE_CODE_TO_PACKAGE[slot]]
                    val canPatchSystem = matchedPack != null && matchedPack.entries.isNotEmpty()

                    if (canPatchMaml || canPatchSystem) {
                        val origPayload = readExactBytes(input, meta.size.toInt()) ?: break
                        skipPadding(input, meta.size)

                        var finalPayload = origPayload
                        if (canPatchMaml && MamlThemeTranslator.looksLikeZip(origPayload)) {
                            val mamlRes = mamlTranslator!!.patchMamlMrcBytes(origPayload)
                            if (mamlRes.stringsTranslated > 0) {
                                finalPayload = mamlRes.patchedZipBytes
                                patchedMrcCount++
                                totalMamlStrings += mamlRes.stringsTranslated
                            }
                        } else if (canPatchSystem && MamlThemeTranslator.looksLikeZip(origPayload)) {
                            val patchRes = MrcArchivePatcher.patchMrcBytes(
                                originalMrcBytes = origPayload,
                                entries = matchedPack!!.entries,
                                includeDarkMode = includeDarkMode
                            )
                            finalPayload = patchRes.patchedZipBytes
                            patchedMrcCount++
                            totalSystemStrings += patchRes.addedStrings + patchRes.updatedStrings
                        }

                        if (finalPayload !== origPayload && slot.isNotEmpty() && subId.isNotEmpty()) {
                            processedMrcKeys.add("$slot/$subId")
                            val entryPrefix = norm.substring(0, contentIdx + ".data".length)
                            val subMrmPath = "$entryPrefix/meta/$slot/$subId.mrm"
                            updatedSubMeta[subMrmPath] = finalPayload.size.toLong() to StockVietsubThemeBuilder.sha1Hex(finalPayload)
                        } else if (slot.isNotEmpty() && subId.isNotEmpty()) {
                            processedMrcKeys.add("$slot/$subId")
                        }

                        writePreservedEntry(out, meta, finalPayload, meta.size)
                        totalEntries++
                        continue
                    }
                }

                // Check parent theme .mrm
                if (isRegular && norm.contains(".data/meta/theme/") && norm.endsWith(".mrm", ignoreCase = true) && meta.size in 1L..MAX_MRM_BYTES) {
                    val themePlans = injectionsByThemePath[norm].orEmpty()
                    val shouldCheckMeta = themePlans.isNotEmpty() || mamlTranslator != null
                    if (shouldCheckMeta) {
                        val origPayload = readExactBytes(input, meta.size.toInt()) ?: break
                        skipPadding(input, meta.size)

                        var working = origPayload
                        if (themePlans.isNotEmpty()) {
                            val addedSize = injectedAddedSizeByTheme[norm] ?: 0L
                            appendSubResourcesAndSize(working, themePlans, addedSize)?.let {
                                working = it
                            }
                        }
                        if (mamlTranslator != null) {
                            val (translated, changed) = mamlTranslator.translateMrmMetadata(working)
                            if (changed) working = translated
                        }
                        writePreservedEntry(out, meta, working, meta.size)
                        totalEntries++
                        continue
                    }
                }

                // Check sub-resource .mrm (meta/<slot>/<subId>.mrm)
                val metaIdx = if (isRegular) norm.indexOf(".data/meta/") else -1
                if (metaIdx >= 0 && norm.endsWith(".mrm", ignoreCase = true) && meta.size in 1L..MAX_SUB_MRM_BUFFER_BYTES) {
                    val rest = norm.substring(metaIdx + ".data/meta/".length)
                    val slot = rest.substringBefore('/')
                    val subFile = rest.substringAfter('/', "")
                    val subId = subFile.removeSuffix(".mrm").removeSuffix(".MRM")
                    if (slot.isNotEmpty() && slot != "theme" && subId.isNotEmpty() && !subId.contains('/')) {
                        val subKey = "$slot/$subId"
                        val syncInfo = updatedSubMeta[norm]
                        val isPatchableSlot = (mamlTranslator != null && slot in MamlThemeTranslator.MAML_MODULE_CODES) ||
                            packByCode.containsKey(slot) ||
                            packByPkg.containsKey(slot) ||
                            packByPkg.containsKey(MrmFileParser.RESOURCE_CODE_TO_PACKAGE[slot])

                        if (syncInfo != null) {
                            val origPayload = readExactBytes(input, meta.size.toInt()) ?: break
                            skipPadding(input, meta.size)
                            val updated = updateSubMrmJson(origPayload, syncInfo.first, syncInfo.second) ?: origPayload
                            if (updated !== origPayload) updatedSubMrmCount++
                            writePreservedEntry(out, meta, updated, meta.size)
                            totalEntries++
                            continue
                        } else if (isPatchableSlot && subKey !in processedMrcKeys) {
                            val origPayload = readExactBytes(input, meta.size.toInt()) ?: break
                            skipPadding(input, meta.size)
                            deferredSubMrms.add(DeferredSubMrm(norm, meta, origPayload))
                            continue
                        }
                    }
                }

                // Default: stream entry verbatim without buffering in RAM
                writeEntryPrefixHeaders(out, meta, meta.size)
                if (!copyExact(input, out, meta.size, ioBuf)) break
                writePadding(out, meta.size)
                if (!skipPadding(input, meta.size)) break
                totalEntries++
            }
        }

        // Flush deferred sub-resource .mrm entries (updating any whose .mrc was patched later in the archive)
        for (deferred in deferredSubMrms) {
            val syncInfo = updatedSubMeta[deferred.path]
            val finalPayload = if (syncInfo != null) {
                val updated = updateSubMrmJson(deferred.bytes, syncInfo.first, syncInfo.second)
                if (updated != null) {
                    updatedSubMrmCount++
                    updated
                } else {
                    deferred.bytes
                }
            } else {
                deferred.bytes
            }
            writePreservedEntry(out, deferred.meta, finalPayload, deferred.bytes.size.toLong())
            totalEntries++
        }

        // Append newly injected system module .mrc + meta/<code>/<subId>.mrm entries
        for (plan in plannedInjections) {
            val pair = builtInjections[plan.mrcPath] ?: continue
            val (mrcBytes, subMrmBytes) = pair
            writeNewTarEntry(out, plan.mrcPath, mrcBytes)
            totalEntries++
            patchedMrcCount++
            injectedMrcCount++
            totalSystemStrings += injectionStringsByPath[plan.mrcPath] ?: 0

            if (plan.subMrmPath !in existingPaths) {
                writeNewTarEntry(out, plan.subMrmPath, subMrmBytes)
                totalEntries++
            }
        }

        // Standard POSIX TAR end-of-archive marker (two 512-byte zero blocks)
        out.write(ByteArray(TAR_BLOCK * 2))
        out.flush()

        return BakPatchOutcome(
            patchedMrcEntries = patchedMrcCount,
            injectedMrcEntries = injectedMrcCount,
            updatedSubMrmEntries = updatedSubMrmCount,
            systemStringsInjected = totalSystemStrings,
            mamlStringsTranslated = totalMamlStrings,
            totalTarEntriesPreserved = totalEntries,
            themesDiscovered = themeMrms.size
        )
    }

    internal fun detectBakContainer(file: File): BakContainerInfo {
        return detectBakContainer(readHeadBytes(file, MAX_HEADER_SCAN_BYTES))
    }

    internal fun detectBakContainer(headBytes: ByteArray): BakContainerInfo {
        // 1. Try uncompressed TAR (checksum-verified ustar header)
        var searchFrom = 0
        while (searchFrom <= headBytes.size - USTAR_MAGIC.size) {
            val magicIdx = indexOf(headBytes, USTAR_MAGIC, searchFrom)
            if (magicIdx < 0) break
            if (magicIdx >= 257) {
                val candidateStart = magicIdx - 257
                if (candidateStart + TAR_BLOCK <= headBytes.size && isValidTarHeaderChecksum(headBytes, candidateStart)) {
                    return BakContainerInfo(
                        prefixBytes = headBytes.copyOfRange(0, candidateStart),
                        tarOffset = candidateStart,
                        isZlibCompressed = false
                    )
                }
            }
            searchFrom = magicIdx + 1
        }

        // 2. Try ANDROID BACKUP header (version / compression / encryption)
        val androidBackupMagic = "ANDROID BACKUP".toByteArray(StandardCharsets.US_ASCII)
        val abIdx = indexOf(headBytes, androidBackupMagic, 0)
        if (abIdx in 0..4096) {
            val line0End = indexOfNewline(headBytes, abIdx)
            val verLine = if (line0End >= 0) readHeaderLine(headBytes, line0End + 1) else null
            val compLine = verLine?.let { readHeaderLine(headBytes, it.second) }
            val encLine = compLine?.let { readHeaderLine(headBytes, it.second) }
            if (compLine != null && encLine != null) {
                val compression = compLine.first.trim()
                val encryption = encLine.first.trim()
                if (!encryption.equals("none", ignoreCase = true)) {
                    throw IllegalArgumentException(
                        "Tệp .bak đang bật mật khẩu mã hóa ($encryption). " +
                            "Hãy tắt mật khẩu sao lưu cục bộ trong Cài đặt → Sao lưu & khôi phục rồi sao lưu lại ứng dụng Chủ đề."
                    )
                }
                val payloadOffset = encLine.second
                if (compression == "1") {
                    return BakContainerInfo(
                        prefixBytes = headBytes.copyOfRange(0, payloadOffset),
                        tarOffset = payloadOffset,
                        isZlibCompressed = true
                    )
                }
                if (compression == "0" && payloadOffset + TAR_BLOCK <= headBytes.size && isValidTarHeaderChecksum(headBytes, payloadOffset)) {
                    return BakContainerInfo(
                        prefixBytes = headBytes.copyOfRange(0, payloadOffset),
                        tarOffset = payloadOffset,
                        isZlibCompressed = false
                    )
                }
            }
        }

        if (headBytes.size >= 2) {
            val b0 = headBytes[0].toInt() and 0xFF
            val b1 = headBytes[1].toInt() and 0xFF
            val isGzip = b0 == 0x1F && b1 == 0x8B
            val isZlib = b0 == 0x78 && (b1 == 0x9C || b1 == 0xDA || b1 == 0x01)
            val ascii = String(headBytes, 0, headBytes.size.coerceAtMost(512), StandardCharsets.ISO_8859_1)
                .lowercase()
            if (isGzip || isZlib || ascii.contains("encrypt")) {
                throw IllegalArgumentException(
                    "Tệp .bak đang được mã hóa hoặc nén nên không thể vá trực tiếp. " +
                        "Hãy tắt mật khẩu sao lưu cục bộ trong Cài đặt → Sao lưu & khôi phục rồi sao lưu lại ứng dụng Chủ đề."
                )
            }
        }
        throw IllegalArgumentException("Tệp không đúng định dạng MIUI Backup (.bak) dạng TAR chuẩn.")
    }

    internal fun locateTarStart(headBytes: ByteArray): Int {
        val info = detectBakContainer(headBytes)
        return info.tarOffset
    }

    private fun inflateContainerToTar(sourceBak: File, container: BakContainerInfo, outTar: File) {
        val buf = ByteArray(IO_BUF_SIZE)
        BufferedInputStream(sourceBak.inputStream(), IO_BUF_SIZE).use { rawIn ->
            skipFully(rawIn, container.tarOffset.toLong())
            InflaterInputStream(rawIn, java.util.zip.Inflater(), IO_BUF_SIZE).use { inflater ->
                BufferedOutputStream(outTar.outputStream(), IO_BUF_SIZE).use { out ->
                    while (true) {
                        val r = inflater.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                    }
                }
            }
        }
    }

    private fun deflateTarToContainer(rawTar: File, prefixBytes: ByteArray, destBak: File) {
        val buf = ByteArray(IO_BUF_SIZE)
        destBak.parentFile?.mkdirs()
        BufferedOutputStream(destBak.outputStream(), IO_BUF_SIZE).use { rawOut ->
            rawOut.write(prefixBytes)
            DeflaterOutputStream(rawOut, java.util.zip.Deflater(), IO_BUF_SIZE).use { deflater ->
                BufferedInputStream(rawTar.inputStream(), IO_BUF_SIZE).use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        deflater.write(buf, 0, r)
                    }
                }
                deflater.finish()
            }
            rawOut.flush()
        }
    }

    private fun indexOfNewline(bytes: ByteArray, from: Int): Int {
        for (i in from until bytes.size) {
            if (bytes[i] == '\n'.code.toByte()) return i
        }
        return -1
    }

    private fun readHeaderLine(bytes: ByteArray, start: Int): Pair<String, Int>? {
        if (start >= bytes.size) return null
        val nl = indexOfNewline(bytes, start)
        if (nl < 0) return null
        val line = String(bytes, start, nl - start, StandardCharsets.US_ASCII).trimEnd('\r')
        return line to (nl + 1)
    }

    internal fun readNextTarEntryMeta(input: InputStream): TarMeta? {
        var pendingPaxPayload: ByteArray? = null
        var pendingPaxHeader: ByteArray? = null
        var pendingLongLinkPayload: ByteArray? = null
        var pendingLongLinkHeader: ByteArray? = null

        while (true) {
            val header = readExactBytes(input, TAR_BLOCK) ?: return null
            if (header.all { it == 0.toByte() }) return null

            val typeFlag = header[156]
            val size = parseTarSize(header)
            if (size < 0L) return null

            when (typeFlag) {
                'L'.code.toByte() -> {
                    val data = if (size in 1L..MAX_MRM_BYTES) readExactBytes(input, size.toInt()) ?: return null else return null
                    if (!skipPadding(input, size)) return null
                    pendingLongLinkHeader = header
                    pendingLongLinkPayload = data
                }
                'x'.code.toByte() -> {
                    val data = if (size in 1L..MAX_MRM_BYTES) readExactBytes(input, size.toInt()) ?: return null else return null
                    if (!skipPadding(input, size)) return null
                    pendingPaxHeader = header
                    pendingPaxPayload = data
                }
                else -> {
                    val rawName = readCString(header, 0, 100)
                    val prefix = readCString(header, 345, 155)
                    val ustarName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                    val paxAttrs = pendingPaxPayload?.let(::parsePaxAttributes).orEmpty()
                    val longLinkName = pendingLongLinkPayload?.let { String(it, StandardCharsets.UTF_8).trimEnd('\u0000', '\n', '\r') }
                    val effectiveName = paxAttrs["path"]?.takeIf { it.isNotEmpty() }
                        ?: longLinkName?.takeIf { it.isNotEmpty() }
                        ?: ustarName
                    val effectiveSize = paxAttrs["size"]?.toLongOrNull()?.takeIf { it >= 0L } ?: size
                    return TarMeta(
                        fullName = effectiveName,
                        typeFlag = typeFlag,
                        size = effectiveSize,
                        origHeader = header,
                        paxPayload = pendingPaxPayload,
                        paxHeader = pendingPaxHeader,
                        longLinkPayload = pendingLongLinkPayload,
                        longLinkHeader = pendingLongLinkHeader
                    )
                }
            }
        }
    }

    internal fun isRegularFile(typeFlag: Byte): Boolean {
        return typeFlag == 0.toByte() || typeFlag == '0'.code.toByte()
    }

    internal fun normalizeTarPath(path: String): String {
        return path.replace('\\', '/').trimStart('/').trim()
    }

    internal fun skipEntryDataAndPadding(input: InputStream, size: Long): Boolean {
        if (!skipFully(input, size)) return false
        return skipPadding(input, size)
    }

    internal fun skipPadding(input: InputStream, size: Long): Boolean {
        val rem = (size % TAR_BLOCK.toLong()).toInt()
        if (rem == 0) return true
        return skipFully(input, (TAR_BLOCK - rem).toLong())
    }

    private fun writePadding(out: OutputStream, size: Long) {
        val rem = (size % TAR_BLOCK.toLong()).toInt()
        if (rem != 0) {
            out.write(ByteArray(TAR_BLOCK - rem))
        }
    }

    private fun writeEntryPrefixHeaders(out: OutputStream, meta: TarMeta, finalSize: Long) {
        if (meta.paxHeader != null && meta.paxPayload != null) {
            val updatedPax = if (finalSize != meta.size) {
                rewritePaxSizeRecord(meta.paxPayload, finalSize)
            } else {
                meta.paxPayload
            }
            val paxHdr = if (updatedPax !== meta.paxPayload) {
                rewriteHeaderSizeAndChecksum(meta.paxHeader, updatedPax.size.toLong())
            } else {
                meta.paxHeader
            }
            out.write(paxHdr)
            out.write(updatedPax)
            writePadding(out, updatedPax.size.toLong())
        }
        if (meta.longLinkHeader != null && meta.longLinkPayload != null) {
            out.write(meta.longLinkHeader)
            out.write(meta.longLinkPayload)
            writePadding(out, meta.longLinkPayload.size.toLong())
        }
        val mainHdr = if (finalSize != meta.size) {
            rewriteHeaderSizeAndChecksum(meta.origHeader, finalSize)
        } else {
            meta.origHeader
        }
        out.write(mainHdr)
    }

    private fun writePreservedEntry(out: OutputStream, meta: TarMeta, finalPayload: ByteArray, @Suppress("UNUSED_PARAMETER") origSize: Long) {
        writeEntryPrefixHeaders(out, meta, finalPayload.size.toLong())
        if (finalPayload.isNotEmpty()) {
            out.write(finalPayload)
            writePadding(out, finalPayload.size.toLong())
        }
    }

    private fun writeNewTarEntry(out: OutputStream, path: String, payload: ByteArray) {
        writeNewTarEntryHeader(out, path, payload.size.toLong())
        if (payload.isNotEmpty()) {
            out.write(payload)
            writePadding(out, payload.size.toLong())
        }
    }

    private fun writeNewTarEntryFromFile(out: OutputStream, path: String, file: File, ioBuf: ByteArray) {
        val fileSize = file.length()
        writeNewTarEntryHeader(out, path, fileSize)
        if (fileSize > 0L) {
            BufferedInputStream(file.inputStream(), IO_BUF_SIZE).use { input ->
                var remaining = fileSize
                while (remaining > 0L) {
                    val toRead = remaining.coerceAtMost(ioBuf.size.toLong()).toInt()
                    val r = input.read(ioBuf, 0, toRead)
                    if (r <= 0) break
                    out.write(ioBuf, 0, r)
                    remaining -= r
                }
            }
            writePadding(out, fileSize)
        }
    }

    private fun writeNewTarEntryHeader(out: OutputStream, path: String, size: Long) {
        val norm = normalizeTarPath(path)
        val pathBytes = norm.toByteArray(StandardCharsets.UTF_8)

        var nameField = norm
        var prefixField = ""
        if (pathBytes.size > 100) {
            val split = splitUstarPath(norm)
            if (split != null) {
                prefixField = split.first
                nameField = split.second
            } else {
                // Emit GNU LongLink ('L') header for paths exceeding 255 bytes or unsplittable
                val longBytes = pathBytes + byteArrayOf(0)
                val longHdr = buildBaseTarHeader("././@LongLink", "", longBytes.size.toLong(), 'L'.code.toByte())
                out.write(longHdr)
                out.write(longBytes)
                writePadding(out, longBytes.size.toLong())
                nameField = norm.take(100)
                prefixField = ""
            }
        }

        val header = buildBaseTarHeader(nameField, prefixField, size, '0'.code.toByte())
        out.write(header)
    }

    private fun splitUstarPath(norm: String): Pair<String, String>? {
        var idx = norm.lastIndexOf('/')
        while (idx > 0) {
            val prefix = norm.substring(0, idx)
            val name = norm.substring(idx + 1)
            if (prefix.toByteArray(StandardCharsets.UTF_8).size <= 155 &&
                name.toByteArray(StandardCharsets.UTF_8).size <= 100
            ) {
                return prefix to name
            }
            idx = norm.lastIndexOf('/', idx - 1)
        }
        return null
    }

    private fun buildBaseTarHeader(name: String, prefix: String, size: Long, typeFlag: Byte): ByteArray {
        val header = ByteArray(TAR_BLOCK)
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, nameBytes.size.coerceAtMost(100))
        "0000644\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 100)
        "0000000\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 108)
        "0000000\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 116)
        val sizeStr = size.toString(8).padStart(11, '0').takeLast(11) + "\u0000"
        sizeStr.toByteArray(StandardCharsets.US_ASCII).copyInto(header, 124)
        "00000000000\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 136)
        header[156] = typeFlag
        "ustar\u000000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
        if (prefix.isNotEmpty()) {
            val prefixBytes = prefix.toByteArray(StandardCharsets.UTF_8)
            System.arraycopy(prefixBytes, 0, header, 345, prefixBytes.size.coerceAtMost(155))
        }
        return computeAndStampChecksum(header)
    }

    private fun rewriteHeaderSizeAndChecksum(origHeader: ByteArray, newSize: Long): ByteArray {
        val header = origHeader.copyOf()
        val sizeOctal = newSize.toString(8).padStart(11, '0').takeLast(11)
        val sizeBytes = sizeOctal.toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(sizeBytes, 0, header, 124, 11)
        header[135] = 0
        return computeAndStampChecksum(header)
    }

    private fun computeAndStampChecksum(header: ByteArray): ByteArray {
        for (i in 148 until 156) {
            header[i] = 0x20
        }
        var sum = 0L
        for (b in header) {
            sum += (b.toInt() and 0xFF)
        }
        val chkOctal = sum.toString(8).padStart(6, '0').takeLast(6)
        val chkBytes = chkOctal.toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(chkBytes, 0, header, 148, 6)
        header[154] = 0
        header[155] = 0x20
        return header
    }

    private fun isValidTarHeaderChecksum(buf: ByteArray, start: Int): Boolean {
        if (start < 0 || start + TAR_BLOCK > buf.size) return false
        val stored = parseOctal(buf, start + 148, 8)
        var unsignedSum = 0L
        for (i in 0 until TAR_BLOCK) {
            unsignedSum += if (i in 148 until 156) 0x20L else (buf[start + i].toInt() and 0xFF).toLong()
        }
        return stored > 0L && stored == unsignedSum
    }

    private fun parseTarSize(header: ByteArray): Long {
        val first = header[124].toInt() and 0xFF
        if ((first and 0x80) != 0) {
            // GNU base-256 big-endian binary size
            var value = (first and 0x7F).toLong()
            for (i in 125 until 136) {
                value = (value shl 8) or (header[i].toInt() and 0xFF).toLong()
            }
            return value
        }
        return parseOctal(header, 124, 12)
    }

    private fun parsePaxAttributes(paxBytes: ByteArray): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val text = String(paxBytes, StandardCharsets.UTF_8)
        var pos = 0
        while (pos < text.length) {
            val spaceIdx = text.indexOf(' ', pos)
            if (spaceIdx < 0) break
            val recLen = text.substring(pos, spaceIdx).trim().toIntOrNull() ?: break
            if (recLen <= 0) break
            val end = (pos + recLen).coerceAtMost(text.length)
            val kv = text.substring(spaceIdx + 1, end).trimEnd('\n')
            val eqIdx = kv.indexOf('=')
            if (eqIdx > 0) {
                result[kv.substring(0, eqIdx)] = kv.substring(eqIdx + 1)
            }
            pos = end
        }
        return result
    }

    private fun rewritePaxSizeRecord(paxBytes: ByteArray, newSize: Long): ByteArray {
        val text = String(paxBytes, StandardCharsets.UTF_8)
        val out = ByteArrayOutputStream(paxBytes.size + 16)
        var changed = false
        var pos = 0
        while (pos < text.length) {
            val spaceIdx = text.indexOf(' ', pos)
            if (spaceIdx < 0) break
            val recLen = text.substring(pos, spaceIdx).trim().toIntOrNull() ?: break
            if (recLen <= 0) break
            val end = (pos + recLen).coerceAtMost(text.length)
            val kv = text.substring(spaceIdx + 1, end).trimEnd('\n')
            if (kv.startsWith("size=")) {
                out.write(formatPaxRecord("size", newSize.toString()))
                changed = true
            } else {
                out.write(text.substring(pos, end).toByteArray(StandardCharsets.UTF_8))
            }
            pos = end
        }
        return if (changed) out.toByteArray() else paxBytes
    }

    private fun formatPaxRecord(key: String, value: String): ByteArray {
        val body = " $key=$value\n"
        var len = body.toByteArray(StandardCharsets.UTF_8).size + 1
        while (true) {
            val candidate = "$len$body".toByteArray(StandardCharsets.UTF_8)
            if (candidate.size == len) return candidate
            len = candidate.size
        }
    }

    private fun appendSubResourcesAndSize(
        mrmBytes: ByteArray,
        plans: List<PlannedInjection>,
        addedSizeBytes: Long
    ): ByteArray? {
        return runCatching {
            val root = JSONObject(mrmBytes.toString(StandardCharsets.UTF_8).trimStart('\uFEFF'))
            val subs = root.optJSONArray("subResources") ?: JSONArray().also { root.put("subResources", it) }
            val existingCodes = HashSet<String>()
            for (i in 0 until subs.length()) {
                subs.optJSONObject(i)?.optString("resourceCode")?.trim()?.let { existingCodes.add(it) }
            }
            var changed = false
            for (plan in plans) {
                if (plan.pack.resourceCode !in existingCodes) {
                    subs.put(
                        JSONObject().apply {
                            put("localId", plan.subLocalId)
                            put("resourceCode", plan.pack.resourceCode)
                            put("extraMeta", JSONObject())
                            put("metaPath", JSONObject.NULL)
                            put("contentPath", JSONObject.NULL)
                        }
                    )
                    existingCodes.add(plan.pack.resourceCode)
                    changed = true
                }
            }
            if (addedSizeBytes > 0L && root.has("size") && !root.isNull("size")) {
                root.put("size", root.optLong("size", 0L) + addedSizeBytes)
                changed = true
            }
            if (changed) root.toString(2).toByteArray(StandardCharsets.UTF_8) else null
        }.getOrNull()
    }

    private fun updateSubMrmJson(origBytes: ByteArray, newSize: Long, newSha1: String): ByteArray? {
        return runCatching {
            val root = JSONObject(origBytes.toString(StandardCharsets.UTF_8).trimStart('\uFEFF'))
            root.put("size", newSize)
            root.put("hash", newSha1)
            root.put("updatedTime", System.currentTimeMillis())
            root.toString(2).toByteArray(StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun readLocalizedField(json: JSONObject, mapKey: String, flatKey: String): String? {
        val mapObj = json.optJSONObject(mapKey)
        if (mapObj != null) {
            for (k in listOf("vi_VN", "en_US", "zh_CN", "fallback")) {
                val v = mapObj.optString(k, "").trim()
                if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
            }
        }
        val flat = json.optString(flatKey, "").trim()
        return flat.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    private fun createEmptyZipBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { /* empty valid zip */ }
        return out.toByteArray()
    }

    private fun readHeadBytes(file: File, maxBytes: Int): ByteArray {
        val len = file.length().coerceAtMost(maxBytes.toLong()).toInt()
        val buf = ByteArray(len)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < len) {
                val r = input.read(buf, offset, len - offset)
                if (r <= 0) break
                offset += r
            }
            return if (offset == len) buf else buf.copyOfRange(0, offset)
        }
    }

    internal fun readExactBytes(input: InputStream, count: Int): ByteArray? {
        if (count == 0) return ByteArray(0)
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val r = input.read(buf, offset, count - offset)
            if (r <= 0) return null
            offset += r
        }
        return buf
    }

    private fun skipFully(input: InputStream, count: Long): Boolean {
        var remaining = count
        val discard = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val toRead = remaining.coerceAtMost(discard.size.toLong()).toInt()
                val r = input.read(discard, 0, toRead)
                if (r <= 0) return false
                remaining -= r
            }
        }
        return true
    }

    private fun copyExact(input: InputStream, out: OutputStream, count: Long, buf: ByteArray): Boolean {
        var remaining = count
        while (remaining > 0L) {
            val toRead = remaining.coerceAtMost(buf.size.toLong()).toInt()
            val r = input.read(buf, 0, toRead)
            if (r <= 0) return false
            out.write(buf, 0, r)
            remaining -= r
        }
        return true
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, startIndex: Int = 0): Int {
        outer@ for (i in startIndex..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun readCString(buf: ByteArray, start: Int, len: Int): String {
        var end = start
        val limit = (start + len).coerceAtMost(buf.size)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, start, end - start, StandardCharsets.UTF_8).trim()
    }

    private fun parseOctal(buf: ByteArray, start: Int, len: Int): Long {
        val str = readCString(buf, start, len).trim()
        if (str.isEmpty()) return 0L
        return str.toLongOrNull(8) ?: 0L
    }
}
