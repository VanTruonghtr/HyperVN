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
        assertTrue("Expected >= 1000 strings, got ${bundle.totalStrings}", bundle.totalStrings >= 1000)
        assertTrue(bundle.mrcModulesByCode.containsKey("com.android.settings"))
        assertTrue(bundle.mrcModulesByCode.containsKey("theme"))
        assertTrue(bundle.mrcModulesByCode.containsKey("miui.systemui.plugin"))
        assertTrue(bundle.mrcModulesByCode.containsKey("statusbar"))
        assertFalse(bundle.mrcModulesByCode.containsKey("icons"))
        assertFalse(bundle.mrcModulesByCode.containsKey("wallpaper"))
        assertFalse(bundle.mrcModulesByCode.containsKey("lockstyle"))

        val parsed = MrmFileParser.parse(
            jsonText = bundle.mrmJsonBytes.toString(StandardCharsets.UTF_8),
            mrmPath = "/mock/.data/meta/theme/${bundle.localId}.mrm",
            dataRoot = "/mock/.data",
            fileSizeResolver = { 1024L }
        )
        assertNotNull(parsed)
        assertEquals(StockVietsubThemeBuilder.STOCK_TITLE_VI, parsed!!.title)
        assertTrue("Parsed subResources should include 20 modules + theme slot", parsed.modules.size >= 21)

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

        val (_, scanned) = repo.scanThemes()
        val found = scanned.firstOrNull { it.localId == StockVietsubThemeBuilder.STOCK_LOCAL_ID }
        assertNotNull("Stock Vietsub theme should appear after scanThemes()", found)
        assertTrue(found!!.modules.size >= 21)

        val backup = repo.listBackups().first { it.themeId == StockVietsubThemeBuilder.STOCK_LOCAL_ID }
        repo.restoreBackup(backup).getOrThrow()
        assertFalse("Stock .mrm should be removed cleanly on rollback", File(install.mrmPath).isFile)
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
        assertTrue(afterThemes.any { it.localId == cloneReport.themeId })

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
}
