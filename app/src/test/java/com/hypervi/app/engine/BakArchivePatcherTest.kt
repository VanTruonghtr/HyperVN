package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationEntry
import com.hypervi.app.model.LocalizationModulePack
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BakArchivePatcherTest {

    private val settingsPack = LocalizationModulePack(
        packageName = "com.android.settings",
        resourceCode = "com.android.settings",
        fallbackSlot = "com.android.settings",
        displayName = "Cài đặt",
        entries = listOf(
            LocalizationEntry("wifi_settings_title", "Wi-Fi"),
            LocalizationEntry("display_settings", "Hiển thị & độ sáng")
        )
    )

    private val downloadsPack = LocalizationModulePack(
        packageName = "com.android.providers.downloads.ui",
        resourceCode = "com.android.providers.downloads.ui",
        fallbackSlot = "com.android.providers.downloads.ui",
        displayName = "Tải xuống",
        entries = listOf(
            LocalizationEntry("download_title", "Tải xuống")
        )
    )

    @Test
    fun patchesMrcInsideMiuiBakWhilePreservingHeaderAndDbEntries() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val fakeDbBytes = "SQLITE_THEME_DB_CONTENT_12345".toByteArray(StandardCharsets.UTF_8)
        val origSettingsMrc = buildSampleMrc(
            """
            <?xml version="1.0" encoding="utf-8"?>
            <MIUI_Theme_Values>
                <color name="accent">#FF00AAFF</color>
            </MIUI_Theme_Values>
            """.trimIndent()
        )

        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writeTarEntry(tarOut, "apps/com.android.thememanager/db/theme.db", fakeDbBytes)
        writeTarEntry(
            tarOut,
            "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/abc-123.mrc",
            origSettingsMrc
        )
        tarOut.write(ByteArray(1024))

        val res = BakArchivePatcher.patchBakBytes(
            bakBytes = tarOut.toByteArray(),
            systemPacks = listOf(settingsPack),
            includeDarkMode = true
        )

        assertEquals(1, res.patchedMrcEntries)
        assertEquals(2, res.systemStringsInjected)
        assertEquals(2, res.totalTarEntriesPreserved)

        val patchedText = res.patchedBytes.toString(StandardCharsets.ISO_8859_1)
        assertTrue(patchedText.startsWith("MIUI BACKUP"))
        assertTrue(patchedText.contains("SQLITE_THEME_DB_CONTENT_12345"))

        val tmpBak = File.createTempFile("hypervn_patched_", ".bak")
        val tmpMtz = File.createTempFile("hypervn_out_", ".mtz")
        try {
            tmpBak.writeBytes(res.patchedBytes)
            val conv = BakToMtzConverter.convert(tmpBak, tmpMtz)
            assertEquals(1, conv.extractedModules)
        } finally {
            tmpBak.delete()
            tmpMtz.delete()
        }
    }

    @Test
    fun patchesGnuLongLinkPathOver100Bytes() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val longPath = "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.providers.downloads.ui/cf8017c9-11e4-410d-8aef-68c687eb197c.mrc"
        assertTrue(longPath.length > 100)

        val origMrc = buildSampleMrc("<MIUI_Theme_Values><color name=\"c\">#FFFFFFFF</color></MIUI_Theme_Values>")
        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writeGnuLongLinkEntry(tarOut, longPath, origMrc)
        tarOut.write(ByteArray(1024))

        val res = BakArchivePatcher.patchBakBytes(
            bakBytes = tarOut.toByteArray(),
            systemPacks = listOf(downloadsPack),
            includeDarkMode = true
        )

        assertEquals(1, res.patchedMrcEntries)
        assertEquals(1, res.systemStringsInjected)

        val tmpBak = File.createTempFile("hypervn_longlink_", ".bak")
        val tmpMtz = File.createTempFile("hypervn_longlink_out_", ".mtz")
        try {
            tmpBak.writeBytes(res.patchedBytes)
            val conv = BakToMtzConverter.convert(tmpBak, tmpMtz)
            assertEquals(1, conv.extractedModules)
        } finally {
            tmpBak.delete()
            tmpMtz.delete()
        }
    }

    @Test
    fun patchesPaxExtendedHeaderAndUpdatesSizeRecord() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val longPath = "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.providers.downloads.ui/11223344-5566-7788-99aa-bbccddeeff00.mrc"
        val origMrc = buildSampleMrc("<MIUI_Theme_Values><color name=\"c\">#FF000000</color></MIUI_Theme_Values>")

        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writePaxEntry(tarOut, longPath, origMrc)
        tarOut.write(ByteArray(1024))

        val res = BakArchivePatcher.patchBakBytes(
            bakBytes = tarOut.toByteArray(),
            systemPacks = listOf(downloadsPack),
            includeDarkMode = true
        )
        assertEquals(1, res.patchedMrcEntries)
        assertEquals(1, res.systemStringsInjected)

        val entries = readAllTarEntries(res.patchedBytes, headerPrefix.size)
        assertEquals(1, entries.size)
        assertEquals(longPath, entries[0].first)
        val xml = MrcArchivePatcher.readEntryText(entries[0].second, "theme_values.xml")!!
        assertTrue(xml.contains("Tải xuống"))
    }

    @Test
    fun injectsMissingSystemModuleAndUpdatesParentMrmWhilePreservingOnlineId() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val themeId = "0403dbdd-b23f-4702-8fc5-c787a6eb30e5"
        val themeMrm = JSONObject().apply {
            put("localId", themeId)
            put("onlineId", "ff0b7d15-fe80-4a33-aff8-e3e21f1ac9ba")
            put("size", 1000L)
            put("titles", JSONObject().apply { put("zh_CN", "Test Theme") })
            put("subResources", JSONArray().apply {
                put(JSONObject().apply {
                    put("localId", "lock-001")
                    put("resourceCode", "lockstyle")
                })
            })
        }.toString(2).toByteArray(StandardCharsets.UTF_8)
        val lockMrc = buildSampleMrc("<Lockscreen></Lockscreen>")

        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writeGnuLongLinkEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/meta/theme/$themeId.mrm", themeMrm)
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/content/lockstyle/lock-001.mrc", lockMrc)
        tarOut.write(ByteArray(1024))

        val res = BakArchivePatcher.patchBakBytes(
            bakBytes = tarOut.toByteArray(),
            systemPacks = listOf(settingsPack),
            includeDarkMode = true,
            injectMissingModules = true
        )

        assertEquals(1, res.themesDiscovered)
        assertEquals(1, res.injectedMrcEntries)
        assertEquals(1, res.patchedMrcEntries)
        assertEquals(2, res.systemStringsInjected)

        val entries = readAllTarEntries(res.patchedBytes, headerPrefix.size).associate { it.first to it.second }
        val updatedParent = JSONObject(entries["apps/com.android.thememanager/ef/MIUI/theme/.data/meta/theme/$themeId.mrm"]!!.toString(StandardCharsets.UTF_8))
        assertEquals("ff0b7d15-fe80-4a33-aff8-e3e21f1ac9ba", updatedParent.getString("onlineId"))
        val subs = updatedParent.getJSONArray("subResources")
        assertEquals(2, subs.length())
        assertTrue(updatedParent.getLong("size") > 1000L)

        val settingsSubId = StockVietsubThemeBuilder.deterministicSubLocalId(themeId, "com.android.settings")
        val injectedMrcPath = "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/$settingsSubId.mrc"
        val injectedMrmPath = "apps/com.android.thememanager/ef/MIUI/theme/.data/meta/com.android.settings/$settingsSubId.mrm"
        assertTrue(entries.containsKey(injectedMrcPath))
        assertTrue(entries.containsKey(injectedMrmPath))

        val injectedMrc = entries[injectedMrcPath]!!
        val injectedMrm = JSONObject(entries[injectedMrmPath]!!.toString(StandardCharsets.UTF_8))
        assertEquals(injectedMrc.size.toLong(), injectedMrm.getLong("size"))
        assertEquals(StockVietsubThemeBuilder.sha1Hex(injectedMrc), injectedMrm.getString("hash"))
    }

    @Test
    fun synchronizesSubResourceMrmSizeAndHashWhenMrmAppearsBeforeMrc() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val subId = "sub-settings-1"
        val origMrc = buildSampleMrc("<MIUI_Theme_Values><color name=\"accent\">#FF00AAFF</color></MIUI_Theme_Values>")
        val origSubMrm = JSONObject().apply {
            put("localId", subId)
            put("size", origMrc.size.toLong())
            put("hash", "oldhash000000000000000000000000000000000")
        }.toString(2).toByteArray(StandardCharsets.UTF_8)

        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        // Put .mrm BEFORE .mrc intentionally
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/meta/com.android.settings/$subId.mrm", origSubMrm)
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/$subId.mrc", origMrc)
        tarOut.write(ByteArray(1024))

        val res = BakArchivePatcher.patchBakBytes(
            bakBytes = tarOut.toByteArray(),
            systemPacks = listOf(settingsPack),
            includeDarkMode = true,
            injectMissingModules = false
        )

        assertEquals(1, res.patchedMrcEntries)
        assertEquals(1, res.updatedSubMrmEntries)

        val entries = readAllTarEntries(res.patchedBytes, headerPrefix.size).associate { it.first to it.second }
        val newMrc = entries["apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/$subId.mrc"]!!
        val newMrm = JSONObject(entries["apps/com.android.thememanager/ef/MIUI/theme/.data/meta/com.android.settings/$subId.mrm"]!!.toString(StandardCharsets.UTF_8))
        assertEquals(newMrc.size.toLong(), newMrm.getLong("size"))
        assertEquals(StockVietsubThemeBuilder.sha1Hex(newMrc), newMrm.getString("hash"))
    }

    @Test
    fun rejectsEncryptedOrCompressedBakWithClearVietnameseMessage() {
        val gzipHeader = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00, 0x00, 0x00, 0x00, 0x00)
        try {
            BakArchivePatcher.patchBakBytes(gzipHeader, listOf(settingsPack))
            fail("Expected IllegalArgumentException for gzip/encrypted .bak")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("mật khẩu sao lưu"))
        }
    }

    @Test
    fun patchBakFileStreamsToDiskWithoutBufferingPatchedBytes() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val origSettingsMrc = buildSampleMrc("<MIUI_Theme_Values><color name=\"accent\">#FF00AAFF</color></MIUI_Theme_Values>")
        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/stream-1.mrc", origSettingsMrc)
        tarOut.write(ByteArray(1024))

        val src = File.createTempFile("hypervn_src_", ".bak")
        val dst = File.createTempFile("hypervn_dst_", ".bak")
        try {
            src.writeBytes(tarOut.toByteArray())
            val res = BakArchivePatcher.patchBakFile(src, dst, listOf(settingsPack))
            assertEquals(0, res.patchedBytes.size)
            assertEquals(1, res.patchedMrcEntries)
            assertTrue(dst.isFile && dst.length() > src.length())
            assertFalse(dst.readBytes().isEmpty())
        } finally {
            src.delete()
            dst.delete()
        }
    }

    @Test
    fun supportsZlibCompressedAndroidBackupRoundTrip() {
        val abHeader = "MIUI BACKUP\n2\ncom.android.thememanager\nANDROID BACKUP\n5\n1\nnone\n".toByteArray(StandardCharsets.US_ASCII)
        val origSettingsMrc = buildSampleMrc("<MIUI_Theme_Values><color name=\"accent\">#FF00AAFF</color></MIUI_Theme_Values>")
        val tarOut = ByteArrayOutputStream()
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/zlib-1.mrc", origSettingsMrc)
        tarOut.write(ByteArray(1024))

        val bakOut = ByteArrayOutputStream()
        bakOut.write(abHeader)
        java.util.zip.DeflaterOutputStream(bakOut).use { def ->
            def.write(tarOut.toByteArray())
        }

        val src = File.createTempFile("hypervn_zlib_src_", ".bak")
        val dst = File.createTempFile("hypervn_zlib_dst_", ".bak")
        val outMtz = File.createTempFile("hypervn_zlib_mtz_", ".mtz")
        try {
            src.writeBytes(bakOut.toByteArray())
            val res = BakArchivePatcher.patchBakFile(src, dst, listOf(settingsPack))
            assertEquals(1, res.patchedMrcEntries)
            assertEquals(2, res.systemStringsInjected)

            val conv = BakToMtzConverter.convert(dst, outMtz)
            assertEquals(1, conv.extractedModules)
        } finally {
            src.delete()
            dst.delete()
            outMtz.delete()
        }
    }

    @Test
    fun addStandaloneThemePreservesStoreEntriesAndIsIdempotent() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val storeRights = "STORE_DRM_RIGHTS_BYTE_EXACT_123".toByteArray(StandardCharsets.UTF_8)
        val storeMrc = buildSampleMrc("<Lockscreen></Lockscreen>")
        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/rights/theme/store-1.mra", storeRights)
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/content/lockstyle/store-lock.mrc", storeMrc)
        tarOut.write(ByteArray(1024))

        val bundle = StockVietsubThemeBuilder.buildDataBundle(
            modules = listOf(settingsPack),
            profile = null,
            includeDarkMode = true
        )

        val src = File.createTempFile("hypervn_standalone_src_", ".bak")
        val dst1 = File.createTempFile("hypervn_standalone_dst1_", ".bak")
        val dst2 = File.createTempFile("hypervn_standalone_dst2_", ".bak")
        val workDir = kotlin.io.path.createTempDirectory("hypervn_work_").toFile()
        try {
            src.writeBytes(tarOut.toByteArray())
            val out1 = BakArchivePatcher.addStandaloneThemeToBakFile(src, dst1, bundle, workDir, dbPatcher = null)
            assertEquals(1, out1.modulesAdded)
            assertFalse(out1.wasZlibCompressed)

            // Re-running on dst1 must remain idempotent (no duplicate theme entries)
            BakArchivePatcher.addStandaloneThemeToBakFile(dst1, dst2, bundle, workDir, dbPatcher = null)
            val entries = readAllTarEntries(dst2.readBytes(), headerPrefix.size)
            val paths = entries.map { it.first }
            assertEquals(paths.size, paths.toSet().size)

            val map = entries.associate { it.first to it.second }
            assertEquals("STORE_DRM_RIGHTS_BYTE_EXACT_123", map["apps/com.android.thememanager/ef/MIUI/theme/.data/rights/theme/store-1.mra"]!!.toString(StandardCharsets.UTF_8))
            assertTrue(map.containsKey("apps/com.android.thememanager/ef/MIUI/theme/.data/meta/theme/${bundle.localId}.mrm"))
            val settingsSub = bundle.subModules.first()
            assertTrue(map.containsKey("apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/${settingsSub.subLocalId}.mrc"))
            assertTrue(map.containsKey("apps/com.android.thememanager/ef/MIUI/theme/.data/meta/com.android.settings/${settingsSub.subLocalId}.mrm"))
        } finally {
            src.delete()
            dst1.delete()
            dst2.delete()
            workDir.deleteRecursively()
        }
    }

    @Test
    fun addStagedThemeToBakFileStreamsFilesCleanly() {
        val headerPrefix = "MIUI BACKUP\nversion=3\n\u0000\u0000".toByteArray(StandardCharsets.US_ASCII)
        val tarOut = ByteArrayOutputStream()
        tarOut.write(headerPrefix)
        writeTarEntry(tarOut, "apps/com.android.thememanager/ef/MIUI/theme/.data/rights/theme/orig.mra", "ORIG_RIGHTS".toByteArray(StandardCharsets.UTF_8))
        tarOut.write(ByteArray(1024))

        val workDir = kotlin.io.path.createTempDirectory("hypervn_staged_").toFile()
        val src = File(workDir, "src.bak")
        val dst = File(workDir, "dst.bak")
        try {
            src.writeBytes(tarOut.toByteArray())
            val rawBundle = StockVietsubThemeBuilder.buildDataBundle(
                modules = listOf(settingsPack),
                profile = null,
                includeDarkMode = true
            )
            val staged = StockVietsubThemeBuilder.writeStockBundleToStageDir(rawBundle, File(workDir, "stage"))
            val res = BakArchivePatcher.addStagedThemeToBakFile(src, dst, staged, workDir, dbPatcher = null)
            assertEquals(1, res.modulesAdded)
            val entries = readAllTarEntries(dst.readBytes(), headerPrefix.size).associate { it.first to it.second }
            assertEquals("ORIG_RIGHTS", entries["apps/com.android.thememanager/ef/MIUI/theme/.data/rights/theme/orig.mra"]!!.toString(StandardCharsets.UTF_8))
            val sub = staged.subModules.first()
            assertTrue(entries["apps/com.android.thememanager/ef/MIUI/theme/.data/content/com.android.settings/${sub.subLocalId}.mrc"]!!.contentEquals(sub.mrcFile.readBytes()))
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun readAllTarEntries(bakBytes: ByteArray, tarStart: Int): List<Pair<String, ByteArray>> {
        val result = mutableListOf<Pair<String, ByteArray>>()
        val input = ByteArrayInputStream(bakBytes, tarStart, bakBytes.size - tarStart)
        while (true) {
            val meta = BakArchivePatcher.readNextTarEntryMeta(input) ?: break
            val data = BakArchivePatcher.readExactBytes(input, meta.size.toInt()) ?: break
            BakArchivePatcher.skipPadding(input, meta.size)
            result.add(BakArchivePatcher.normalizeTarPath(meta.fullName) to data)
        }
        return result
    }

    private fun buildSampleMrc(xml: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("theme_values.xml"))
            zos.write(xml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    private fun writeGnuLongLinkEntry(out: ByteArrayOutputStream, fullName: String, payload: ByteArray) {
        val longNameBytes = fullName.toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0)
        writeTarEntry(out, "././@LongLink", longNameBytes, typeFlag = 'L'.code.toByte())
        writeTarEntry(out, fullName.take(100), payload, typeFlag = '0'.code.toByte())
    }

    private fun writePaxEntry(out: ByteArrayOutputStream, fullName: String, payload: ByteArray) {
        val pathRec = makePaxRecord("path", fullName)
        val sizeRec = makePaxRecord("size", payload.size.toString())
        val paxPayload = pathRec + sizeRec
        writeTarEntry(out, "PaxHeader/item", paxPayload, typeFlag = 'x'.code.toByte())
        writeTarEntry(out, fullName.take(100), payload, typeFlag = '0'.code.toByte())
    }

    private fun makePaxRecord(key: String, value: String): ByteArray {
        val body = " $key=$value\n"
        var len = body.toByteArray(StandardCharsets.UTF_8).size + 1
        while (true) {
            val c = "$len$body".toByteArray(StandardCharsets.UTF_8)
            if (c.size == len) return c
            len = c.size
        }
    }

    private fun writeTarEntry(
        out: ByteArrayOutputStream,
        name: String,
        payload: ByteArray,
        typeFlag: Byte = '0'.code.toByte()
    ) {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, nameBytes.size.coerceAtMost(100))
        "0000644\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 100)
        "0000000\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 108)
        "0000000\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 116)
        val sizeStr = payload.size.toString(8).padStart(11, '0') + "\u0000"
        sizeStr.toByteArray(StandardCharsets.US_ASCII).copyInto(header, 124)
        "00000000000\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 136)
        for (i in 148 until 156) header[i] = 0x20
        header[156] = typeFlag
        "ustar\u000000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
        var sum = 0L
        for (b in header) sum += (b.toInt() and 0xFF)
        val chk = sum.toString(8).padStart(6, '0')
        chk.toByteArray(StandardCharsets.US_ASCII).copyInto(header, 148)
        header[154] = 0
        header[155] = 0x20

        out.write(header)
        out.write(payload)
        val rem = payload.size % 512
        if (rem != 0) out.write(ByteArray(512 - rem))
    }
}
