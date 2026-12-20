package com.hypervi.app.engine

import androidx.test.core.app.ApplicationProvider
import com.hypervi.app.data.LocalizationPackRepository
import com.hypervi.app.data.XiaomiThemeRepository
import com.hypervi.app.shizuku.FileAccessBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StockVietsubThemeBuilderTest {

    @Test
    fun buildsCleanStockDataBundleWith20ModulesAndZeroSkinOverrides() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val profile = catalog.profiles.first { it.id == "hyperos_2" }
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        val bundle = StockVietsubThemeBuilder.buildDataBundle(
            modules = modules,
            profile = profile,
            includeDarkMode = true
        )

        assertEquals(20, bundle.moduleCount)
        assertEquals(20, bundle.subModules.size)
        assertTrue("Expected >= 1000 strings, got ${bundle.totalStrings}", bundle.totalStrings >= 1000)
        assertTrue(bundle.mrcModulesByCode.containsKey("com.android.settings"))
        assertFalse("Parent theme must not self-reference resourceCode=theme", bundle.mrcModulesByCode.containsKey("theme"))
        assertTrue(bundle.mrcModulesByCode.containsKey("miui.systemui.plugin"))
        assertTrue(bundle.mrcModulesByCode.containsKey("statusbar"))
        assertFalse(bundle.mrcModulesByCode.containsKey("icons"))
        assertFalse(bundle.mrcModulesByCode.containsKey("wallpaper"))
        assertFalse(bundle.mrcModulesByCode.containsKey("lockstyle"))

        val rawMrmJson = org.json.JSONObject(bundle.mrmJsonBytes.toString(StandardCharsets.UTF_8))
        assertTrue("Local theme must have onlineId=null to prevent online lookup can't load rsc", rawMrmJson.isNull("onlineId"))

        val parsed = MrmFileParser.parse(
            jsonText = bundle.mrmJsonBytes.toString(StandardCharsets.UTF_8),
            mrmPath = "/mock/.data/meta/theme/${bundle.localId}.mrm",
            dataRoot = "/mock/.data",
            fileSizeResolver = { 1024L }
        )
        assertNotNull(parsed)
        assertEquals(StockVietsubThemeBuilder.STOCK_TITLE_VI, parsed!!.title)
        assertEquals("Parsed subResources should match the 20 system modules", 20, parsed.modules.size)

        val settingsMrc = bundle.mrcModulesByCode["com.android.settings"]!!
        val lightXml = MrcArchivePatcher.readEntryText(settingsMrc, "theme_values.xml")!!
        val darkXml = MrcArchivePatcher.readEntryText(settingsMrc, "nightmode/theme_values.xml")!!
        assertTrue(lightXml.contains("LightTemplate"))
        assertTrue(lightXml.contains("other_advanced_settings"))
        assertTrue(darkXml.contains("DarkTemplate"))
    }

    @Test
    fun buildsValidStandaloneMtzWithDescriptionAndAll20Modules() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val profile = catalog.profiles.first { it.id == "hyperos_2" }
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        val mtz = StockVietsubThemeBuilder.buildMtzBytes(
            modules = modules,
            profile = profile,
            includeDarkMode = true
        )

        assertEquals(20, mtz.moduleCount)
        assertTrue(mtz.mtzBytes.size > 10_000)

        val entryNames = mutableSetOf<String>()
        var settingsEntryBytes: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(mtz.mtzBytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                entryNames.add(e.name)
                if (e.name == "com.android.settings") {
                    settingsEntryBytes = zis.readBytes()
                }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
        assertTrue(entryNames.contains("description.xml"))
        assertTrue(entryNames.contains("com.android.settings"))
        assertTrue(entryNames.contains("com.android.systemui"))
        assertTrue(entryNames.contains("miui.systemui.plugin"))
        assertTrue(entryNames.contains("com.miui.home"))
        assertTrue(entryNames.contains("com.miui.securitycenter"))
        assertTrue(entryNames.contains("framework-res"))
        assertTrue(entryNames.contains("com.android.deskclock"))
        assertTrue(entryNames.contains("com.miui.gallery"))
        assertNotNull(settingsEntryBytes)
        val settingsLight = MrcArchivePatcher.readEntryText(settingsEntryBytes!!, "theme_values.xml")!!
        assertTrue(settingsLight.contains("Hiển thị &amp; độ sáng"))
    }

    @Test
    fun installsStockThemeIntoMockDataRescansAndRollsBackCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val repo = XiaomiThemeRepository(context, bridge)
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val profile = catalog.profiles.first { it.id == "hyperos_2" }
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        val install = repo.installStockVietsubTheme(
            modules = modules,
            profile = profile,
            includeDarkMode = true
        ).getOrThrow()

        assertEquals(20, install.moduleCount)
        assertTrue(File(install.mrmPath).isFile)
        assertNotNull("Persistent .mtz backup should be exported automatically", install.backupMtzFile)
        assertTrue(install.backupMtzFile!!.isFile)

        val settingsSubId = StockVietsubThemeBuilder.deterministicSubLocalId(
            StockVietsubThemeBuilder.STOCK_LOCAL_ID,
            "com.android.settings"
        )
        val dataRoot = File(install.mrmPath).parentFile!!.parentFile!!.parentFile!!
        val settingsSubMrm = File(dataRoot, "meta/com.android.settings/$settingsSubId.mrm")
        val settingsSubMrc = File(dataRoot, "content/com.android.settings/$settingsSubId.mrc")
        assertTrue("Sub-resource meta .mrm must exist for HyperOS Theme Manager", settingsSubMrm.isFile)
        assertTrue("Sub-resource content .mrc must exist", settingsSubMrc.isFile)

        val (_, scanned) = repo.scanThemes()
        val found = scanned.firstOrNull { it.localId == StockVietsubThemeBuilder.STOCK_LOCAL_ID }
        assertNotNull("Stock Vietsub theme should appear after scanThemes()", found)
        assertEquals(20, found!!.modules.size)

        val backup = repo.listBackups().first { it.themeId == StockVietsubThemeBuilder.STOCK_LOCAL_ID }
        repo.restoreBackup(backup).getOrThrow()
        assertFalse("Stock .mrm should be removed cleanly on rollback", File(install.mrmPath).isFile)
        assertFalse("Sub-resource meta .mrm should be removed cleanly on rollback", settingsSubMrm.isFile)
        assertFalse("Sub-resource content .mrc should be removed cleanly on rollback", settingsSubMrc.isFile)
        assertTrue(
            "Stale backup manifest dir for created-only Stock theme should be deleted",
            repo.listBackups().none { it.themeId == StockVietsubThemeBuilder.STOCK_LOCAL_ID }
        )
    }

    @Test
    fun clonesExistingThemeAsNewStandaloneVietnameseThemeWithoutTouchingOriginal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val repo = XiaomiThemeRepository(context, bridge)
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        val rootPath = repo.createEmulatorSampleTheme().getOrThrow()
        val origMrm = File(rootPath, "meta/theme/mock_default.mrm")
        val origMrc = File(rootPath, "content/theme/mock_default.mrc")
        val origMrmBytes = origMrm.readBytes()
        val origMrcBytes = origMrc.readBytes()

        val (_, initialThemes) = repo.scanThemes()
        val source = initialThemes.first { it.localId == "mock_default" }

        val cloneReport = repo.cloneThemeAsNewVietsub(
            sourceTheme = source,
            selectedModules = modules,
            includeDarkMode = true,
            createMissingModules = true
        ).getOrThrow()

        assertTrue(cloneReport.themeId.startsWith("hypervn_copy_"))
        assertTrue(cloneReport.themeTitle.endsWith("(Việt hóa)"))
        assertTrue(cloneReport.totalStringsInjected >= 1000)

        // Original theme files MUST remain byte-for-byte untouched
        assertTrue(origMrmBytes.contentEquals(origMrm.readBytes()))
        assertTrue(origMrcBytes.contentEquals(origMrc.readBytes()))

        val (_, afterThemes) = repo.scanThemes()
        assertTrue(afterThemes.any { it.localId == "mock_default" })
        val clonedTheme = afterThemes.firstOrNull { it.localId == cloneReport.themeId }
        assertNotNull(clonedTheme)

        // Verify cloned sub-resource .mrm files have non-zero size & valid SHA-1 matching their .mrc
        val statusbarSubId = StockVietsubThemeBuilder.deterministicSubLocalId(cloneReport.themeId, "statusbar")
        val clonedStatusbarMrc = File(rootPath, "content/statusbar/$statusbarSubId.mrc")
        val clonedStatusbarMrm = File(rootPath, "meta/statusbar/$statusbarSubId.mrm")
        assertTrue(clonedStatusbarMrc.isFile && clonedStatusbarMrm.isFile)
        val subMrmObj = org.json.JSONObject(clonedStatusbarMrm.readText(StandardCharsets.UTF_8))
        assertEquals(clonedStatusbarMrc.length(), subMrmObj.getLong("size"))
        assertEquals(StockVietsubThemeBuilder.sha1Hex(clonedStatusbarMrc.readBytes()), subMrmObj.getString("hash"))

        val cloneBackup = repo.listBackups().first { it.themeId == cloneReport.themeId }
        repo.restoreBackup(cloneBackup).getOrThrow()
        val (_, cleanedThemes) = repo.scanThemes()
        assertFalse(cleanedThemes.any { it.localId == cloneReport.themeId })
        assertTrue(origMrcBytes.contentEquals(origMrc.readBytes()))
        assertTrue(
            "Stale backup manifest dir for created-only clone should be deleted",
            repo.listBackups().none { it.themeId == cloneReport.themeId }
        )
    }

    @Test
    fun injectLocalizationUpdatesExistingSubResourceMrmHashAndRollsBackCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val repo = XiaomiThemeRepository(context, bridge)
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        val install = repo.installStockVietsubTheme(
            modules = modules,
            profile = catalog.profiles.first { it.id == "hyperos_2" },
            includeDarkMode = false
        ).getOrThrow()
        val dataRoot = File(install.mrmPath).parentFile!!.parentFile!!.parentFile!!
        val settingsSubId = StockVietsubThemeBuilder.deterministicSubLocalId(install.localId, "com.android.settings")
        val subMrc = File(dataRoot, "content/com.android.settings/$settingsSubId.mrc")
        val subMrm = File(dataRoot, "meta/com.android.settings/$settingsSubId.mrm")
        val origMrmText = subMrm.readText(StandardCharsets.UTF_8)
        val origHash = org.json.JSONObject(origMrmText).getString("hash")

        val (_, scanned) = repo.scanThemes()
        val stockTheme = scanned.first { it.localId == install.localId }
        repo.injectLocalization(
            theme = stockTheme,
            selectedModules = modules.filter { it.packageName == "com.android.settings" },
            includeDarkMode = true,
            createMissingModules = false,
            translateMamlAndMetadata = false
        ).getOrThrow()

        val updatedMrcBytes = subMrc.readBytes()
        val updatedMrmObj = org.json.JSONObject(subMrm.readText(StandardCharsets.UTF_8))
        assertEquals(updatedMrcBytes.size.toLong(), updatedMrmObj.getLong("size"))
        assertEquals(StockVietsubThemeBuilder.sha1Hex(updatedMrcBytes), updatedMrmObj.getString("hash"))
        assertFalse("Enabling Dark Mode should update sub-resource SHA-1 hash", origHash == updatedMrmObj.getString("hash"))

        val backup = repo.listBackups().first { it.themeId == install.localId }
        repo.restoreBackup(backup).getOrThrow()
        assertEquals(origHash, org.json.JSONObject(subMrm.readText(StandardCharsets.UTF_8)).getString("hash"))
    }

    @Test
    fun translatesExistingThemeToStandaloneMtzWithoutModifyingOriginal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val repo = XiaomiThemeRepository(context, bridge)
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        val rootPath = repo.createEmulatorSampleTheme().getOrThrow()
        val origMrm = File(rootPath, "meta/theme/mock_default.mrm")
        val origMrc = File(rootPath, "content/theme/mock_default.mrc")
        val origMrmBytes = origMrm.readBytes()
        val origMrcBytes = origMrc.readBytes()

        val (_, scanned) = repo.scanThemes()
        val source = scanned.first { it.localId == "mock_default" }

        val delivered = repo.translateThemeToBackupAndMtz(
            sourceTheme = source,
            selectedModules = modules,
            includeDarkMode = true,
            createMissingModules = true
        ).getOrThrow()

        // Original theme files MUST remain byte-for-byte untouched
        assertTrue(origMrmBytes.contentEquals(origMrm.readBytes()))
        assertTrue(origMrcBytes.contentEquals(origMrc.readBytes()))

        assertTrue(delivered.mtzFileName.endsWith("_Vietsub.mtz"))
        assertTrue(delivered.moduleCount >= 20)
        assertTrue(delivered.totalStrings >= 1000)

        val mtzFile = File(delivered.mtzPath)
        assertTrue("Exported .mtz should exist at ${mtzFile.absolutePath}", mtzFile.isFile)
        val entryNames = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(mtzFile.readBytes())).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                entryNames.add(e.name)
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
        assertTrue(entryNames.contains("description.xml"))
        assertTrue(entryNames.contains("com.android.settings"))
        assertTrue(entryNames.contains("com.android.systemui"))
        assertTrue(entryNames.contains("framework-res"))
        assertTrue(mtzFile.delete())
    }

    @Test
    fun findActiveThemeSelectsOnlyActiveRecord() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val repo = XiaomiThemeRepository(context, bridge)
        repo.createEmulatorSampleTheme().getOrThrow()
        val (_, scanned) = repo.scanThemes()
        assertTrue(scanned.isNotEmpty())
        org.junit.Assert.assertNull(XiaomiThemeRepository.findActiveTheme(scanned))
        val marked = scanned.mapIndexed { idx, t -> if (idx == 0) t.copy(isActiveTheme = true) else t }
        assertEquals(marked.first().localId, XiaomiThemeRepository.findActiveTheme(marked)?.localId)
    }

    @Test
    fun translateThemeToBackupAndMtzSucceedsUsingCachedRawMrmJsonWhenLivePathMissing() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val repo = XiaomiThemeRepository(context, bridge)
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val modules = catalog.modulesByProfile["hyperos_2"]!!

        repo.createEmulatorSampleTheme().getOrThrow()
        val (_, scanned) = repo.scanThemes()
        val original = scanned.first { it.localId == "mock_default" }
        assertNotNull("scanThemes should cache rawMrmJson", original.rawMrmJson)

        val brokenLivePath = original.copy(
            mrmPath = "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/meta/theme/missing.mrm"
        )
        val delivered = repo.translateThemeToBackupAndMtz(
            sourceTheme = brokenLivePath,
            selectedModules = modules,
            includeDarkMode = true,
            createMissingModules = true
        ).getOrThrow()

        val mtzFile = File(delivered.mtzPath)
        assertTrue(mtzFile.isFile)
        var descriptionXml: String? = null
        val entryNames = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(mtzFile.readBytes())).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                entryNames.add(e.name)
                if (e.name == "description.xml") {
                    descriptionXml = zis.readBytes().toString(StandardCharsets.UTF_8)
                }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
        assertTrue(entryNames.contains("com.android.settings"))
        assertNotNull(descriptionXml)
        assertTrue(descriptionXml!!.contains("<platform>"))
        assertTrue(mtzFile.delete())
    }

    @Test
    fun resolveMtzEntryNameMapsWallpapersGadgetsAndSkipsInvalidBlobs() {
        val zipHdr = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        val pngHdr = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val jpgHdr = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        assertEquals("wallpaper/default_wallpaper.jpg", StockVietsubThemeBuilder.resolveMtzEntryName("wallpaper", false, jpgHdr))
        assertEquals("wallpaper/default_wallpaper.png", StockVietsubThemeBuilder.resolveMtzEntryName("wallpaper", false, pngHdr))
        assertEquals("wallpaper/default_lock_wallpaper.png", StockVietsubThemeBuilder.resolveMtzEntryName("lockwallpaper", false, pngHdr))
        assertEquals("gadgets/clock_2x4.mtz", StockVietsubThemeBuilder.resolveMtzEntryName("clock_2x4", true, zipHdr))
        assertEquals("boots/bootanimation.zip", StockVietsubThemeBuilder.resolveMtzEntryName("boots", true, zipHdr))
        assertEquals("com.android.settings", StockVietsubThemeBuilder.resolveMtzEntryName("com.android.settings", true, zipHdr))
        org.junit.Assert.assertNull(StockVietsubThemeBuilder.resolveMtzEntryName("fonts", false, jpgHdr))
        org.junit.Assert.assertNull(StockVietsubThemeBuilder.resolveMtzEntryName("preview", false, pngHdr))
        org.junit.Assert.assertNull(StockVietsubThemeBuilder.resolveMtzEntryName("theme", true, zipHdr))
    }
}
