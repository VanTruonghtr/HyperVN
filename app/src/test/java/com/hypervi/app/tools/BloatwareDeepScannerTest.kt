package com.hypervi.app.tools

import com.hypervi.app.data.XiaomiThemeRepository
import com.hypervi.app.engine.MrmFileParser
import com.hypervi.app.model.BloatAction
import com.hypervi.app.model.BloatCategory
import com.hypervi.app.model.BloatwareItem
import com.hypervi.app.shizuku.FileAccessBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class BloatwareDeepScannerTest {

    @Test
    fun bloatwareCatalogHas145PlusItemsAcross4CategoriesAndNeverTouchesCorePackages() {
        val candidates = listOf(
            File("src/main/assets/tools/xiaomi_bloatware.json"),
            File("app/src/main/assets/tools/xiaomi_bloatware.json")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate xiaomi_bloatware.json from ${File(".").absolutePath}")

        val root = JSONObject(file.readText(StandardCharsets.UTF_8))
        val items = root.getJSONArray("items")
        assertTrue("Expected >= 145 items, got ${items.length()}", items.length() >= 145)

        val seen = HashSet<String>()
        val categories = HashSet<String>()
        for (i in 0 until items.length()) {
            val obj = items.getJSONObject(i)
            val pkg = obj.getString("pkg")
            val cat = obj.getString("category")
            val reason = obj.optString("reason", "")
            assertTrue("Duplicate package $pkg", seen.add(pkg))
            assertFalse(
                "Protected core package must NOT appear in bloat catalog: $pkg",
                pkg in BloatwareCleanerEngine.PROTECTED_CORE_PACKAGES
            )
            assertTrue("Missing reason for $pkg", reason.isNotBlank())
            categories.add(cat)
        }
        assertTrue(categories.contains("china_apps"))
        assertTrue(categories.contains("xiaomi_bloat"))
        assertTrue(categories.contains("junk_services"))
        assertTrue(categories.contains("installer_services"))
    }

    @Test
    fun parsesRunningServicePackagesFromDumpsysOutput() {
        val sample = """
            ServiceRecord{12ab34c u0 com.miui.systemAdSolution/.service.AdService}
            ServiceRecord{56de78f u0 com.miui.daemon/.DaemonService}
            ServiceRecord{90aa11b u0 com.zing.zalo/com.zing.zalo.service.KeepAlive}
        """.trimIndent()

        val pkgs = BloatwareCleanerEngine.parseRunningServicePackages(sample)
        assertTrue(pkgs.contains("com.miui.systemAdSolution"))
        assertTrue(pkgs.contains("com.miui.daemon"))
        assertTrue(pkgs.contains("com.zing.zalo"))
        assertEquals(3, pkgs.size)
    }

    @Test
    fun heuristicDeepScannerFlagsUnknownJunkWhileProtectingCoreAndNormalApps() {
        val installed = setOf(
            "com.miui.newadsolution",
            "com.aura.oobe.custom",
            "com.baidu.helper.service",
            "com.debug.customlogger",
            "com.android.settings",
            "com.xiaomi.joyose",
            "com.miui.powerkeeper",
            "com.google.android.gms",
            "com.zing.zalo",
            "com.htr.hypervn",
            "com.xiaomi.subscreencenter",
            "com.miui.subscreen",
            "com.lbe.security.miui",
            "com.miui.aicr",
            "com.xiaomi.hyperai",
            "com.google.android.webview",
            "com.android.appmanager"
        )
        val running = setOf("com.miui.newadsolution", "com.android.settings")

        val hits = BloatwareCleanerEngine.detectHeuristicBloatPackages(
            installedPackages = installed,
            knownCatalogPackages = emptySet(),
            runningServices = running
        )
        val hitPkgs = hits.map { it.packageName }.toSet()

        assertTrue(hitPkgs.contains("com.miui.newadsolution"))
        assertTrue(hitPkgs.contains("com.aura.oobe.custom"))
        assertTrue(hitPkgs.contains("com.baidu.helper.service"))
        assertTrue(hitPkgs.contains("com.debug.customlogger"))

        assertFalse(hitPkgs.contains("com.android.settings"))
        assertFalse(hitPkgs.contains("com.xiaomi.joyose"))
        assertFalse(hitPkgs.contains("com.miui.powerkeeper"))
        assertFalse(hitPkgs.contains("com.google.android.gms"))
        assertFalse(hitPkgs.contains("com.zing.zalo"))
        assertFalse(hitPkgs.contains("com.htr.hypervn"))
        assertFalse(hitPkgs.contains("com.xiaomi.subscreencenter"))
        assertFalse(hitPkgs.contains("com.miui.subscreen"))
        assertFalse(hitPkgs.contains("com.lbe.security.miui"))
        assertFalse(hitPkgs.contains("com.miui.aicr"))
        assertFalse(hitPkgs.contains("com.xiaomi.hyperai"))
        assertFalse(hitPkgs.contains("com.google.android.webview"))
        assertFalse(hitPkgs.contains("com.android.appmanager"))

        val adHit = hits.first { it.packageName == "com.miui.newadsolution" }
        assertTrue(adHit.detectedByDeepScan)
        assertTrue(adHit.runningInBackground)
        assertEquals(BloatAction.DISABLE, adHit.action)
        assertEquals(BloatCategory.JUNK_SERVICES, adHit.category)
    }

    @Test
    fun batchRemoveScriptSkipsCorePackagesAndParsesOkFailOutput() {
        val items = listOf(
            BloatwareItem("com.miui.analytics", "Analytics", BloatCategory.JUNK_SERVICES, BloatAction.DISABLE, installed = true),
            BloatwareItem("com.ss.android.ugc.aweme", "Douyin", BloatCategory.CHINA_APPS, BloatAction.UNINSTALL, installed = true),
            BloatwareItem("com.xiaomi.joyose", "Joyose", BloatCategory.JUNK_SERVICES, BloatAction.DISABLE, installed = true)
        )
        val script = BloatwareCleanerEngine.buildBatchRemoveScript(items)
        assertTrue(script.contains("pm disable-user --user 0 com.miui.analytics"))
        assertTrue(script.contains("pm uninstall -k --user 0 com.ss.android.ugc.aweme"))
        assertFalse("Protected core package must never appear in batch script", script.contains("com.xiaomi.joyose"))

        val fakeOut = """
            __OK__|com.miui.analytics
            __FAIL__|com.ss.android.ugc.aweme|Failure [DELETE_FAILED_INTERNAL_ERROR]
        """.trimIndent()
        val (ok, fail) = BloatwareCleanerEngine.parseBatchRemoveOutput(fakeOut, items.take(2), exitCode = 0)
        assertEquals(listOf("com.miui.analytics"), ok)
        assertEquals(1, fail.size)
        assertEquals("com.ss.android.ugc.aweme", fail.first().first)
        assertTrue(fail.first().second.contains("DELETE_FAILED_INTERNAL_ERROR"))
    }

    @Test
    fun parseDevicePackageSnapshotOutput_handlesCrLfAndToyboxServiceRecords() {
        val raw = "__ALL__\r\n" +
            "package:com.miui.analytics\r\n" +
            "package:com.ss.android.ugc.aweme\r\n" +
            "package:com.android.settings\r\n" +
            "__DISABLED__\r\n" +
            "package:com.miui.analytics\r\n" +
            "__RUNNING__\r\n" +
            "ServiceRecord{ab12cd u0 com.ss.android.ugc.aweme/.push.PushSvc\r\n" +
            "ServiceRecord{ef34ab u0 com.android.settings/.MainService\r\n"
        val (all, disabled, running) = BloatwareCleanerEngine.parseDevicePackageSnapshotOutput(raw)
        assertEquals(setOf("com.miui.analytics", "com.ss.android.ugc.aweme", "com.android.settings"), all)
        assertEquals(setOf("com.miui.analytics"), disabled)
        assertEquals(setOf("com.ss.android.ugc.aweme", "com.android.settings"), running)
    }

    @Test
    fun batchedMrmAndSizeParsers_handleCrLfAndThemeRootSelection() {
        val mrmRaw = "\r\n${FileAccessBridge.MRM_BATCH_MARKER}/data/meta/theme/a.mrm|1700000001\r\n" +
            "{\"localId\":\"a\",\"titles\":{\"zh_CN\":\"测试\"}}\r\n"
        val mrms = FileAccessBridge.parseBatchedMrmOutput(mrmRaw)
        assertEquals(1, mrms.size)
        assertEquals("/data/meta/theme/a.mrm", mrms[0].path)
        assertEquals(1700000001L, mrms[0].mtimeSec)
        assertTrue(mrms[0].content.contains("测试"))

        val sizesRaw = "/data/content/theme/a.mrc|12345\r\n/data/content/statusbar/a.mrc|6789\r\n"
        val sizes = FileAccessBridge.parseBatchedSizeOutput(sizesRaw)
        assertEquals(12345L, sizes["/data/content/theme/a.mrc"])
        assertEquals(6789L, sizes["/data/content/statusbar/a.mrc"])

        val probes = listOf(
            FileAccessBridge.ThemeRootProbe("/empty/meta", metaExists = true, mrmCount = 0, parentExists = true),
            FileAccessBridge.ThemeRootProbe("/real/data", metaExists = true, mrmCount = 5, parentExists = true)
        )
        assertEquals("/real/data", XiaomiThemeRepository.selectBestThemeDataRoot(probes))
    }

    @Test
    fun mrmFileParser_fallsBackToFilenameStemAndAnyTitleLocale() {
        val parsed = MrmFileParser.parse(
            jsonText = """{"titles":{"ja_JP":"カスタム"},"subResources":[{"resourceCode":"theme"}]}""",
            mrmPath = "/storage/emulated/0/MIUI/theme/.data/meta/theme/my_theme_01.mrm",
            dataRoot = "/storage/emulated/0/MIUI/theme/.data",
            fileSizeResolver = { 1024L }
        )
        assertTrue(parsed != null)
        assertEquals("my_theme_01", parsed!!.localId)
        assertEquals("カスタム", parsed.title)
    }
}
