package com.hypervi.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.hypervi.app.data.LocalizationPackRepository
import com.hypervi.app.data.XiaomiThemeRepository
import com.hypervi.app.engine.MrcArchivePatcher
import com.hypervi.app.engine.StockVietsubThemeBuilder
import com.hypervi.app.model.ActionLogEntry
import com.hypervi.app.model.AntiResetState
import com.hypervi.app.model.BloatAction
import com.hypervi.app.model.BloatCategory
import com.hypervi.app.model.BloatRiskLevel
import com.hypervi.app.model.BloatwareItem
import com.hypervi.app.model.DeviceDiagnosticSnapshot
import com.hypervi.app.model.GoogleComponentStatus
import com.hypervi.app.model.LogSeverity
import com.hypervi.app.model.NotifFixAppItem
import com.hypervi.app.model.RomTweakState
import com.hypervi.app.model.ShizukuStatus
import com.hypervi.app.shizuku.FileAccessBridge
import com.hypervi.app.tools.BloatwareCleanerEngine
import com.hypervi.app.ui.components.PillToastData
import com.hypervi.app.ui.components.ToastSeverity
import com.hypervi.app.ui.theme.HyperViTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class HyperViEndToEndAndScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val screenshotDir = File("build/test-screenshots").apply { mkdirs() }

    @Test
    fun endToEndFullModuleInjectionRollbackAndRenderLiquidGlassScreens() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val bridge = FileAccessBridge(context)
        val packRepo = LocalizationPackRepository(context)
        val themeRepo = XiaomiThemeRepository(context, bridge)
        val bloatEngine = BloatwareCleanerEngine(context, bridge)

        val populatedState = runBlocking {
            val catalog = packRepo.loadCatalog()
            assertEquals(3, catalog.profiles.size)
            val hyperOs2Modules = catalog.modulesByProfile["hyperos_2"]!!
            assertEquals(20, hyperOs2Modules.size)

            val bloatCatalog = bloatEngine.loadCatalogAndScan()
            assertTrue("Should load expanded Xiaomi bloatware & services catalog", bloatCatalog.size >= 145)

            val rootPath = themeRepo.createEmulatorSampleTheme().getOrThrow()
            val mrmFile = File(rootPath, "meta/theme/mock_default.mrm")
            val mrcFile = File(rootPath, "content/theme/mock_default.mrc")
            val originalMrmBytes = mrmFile.readBytes()
            val originalMrcBytes = mrcFile.readBytes()

            val (resolvedRoot, themes) = themeRepo.scanThemes()
            assertNotNull(resolvedRoot)
            assertEquals(1, themes.size)
            val mockTheme = themes.first()

            val patchReport = themeRepo.injectLocalization(
                theme = mockTheme,
                selectedModules = hyperOs2Modules,
                includeDarkMode = true,
                createMissingModules = true
            ).getOrThrow()

            assertEquals(20, patchReport.patchedModules)
            assertEquals(19, patchReport.createdModules)
            assertTrue("Expected >= 1000 injected Vietnamese strings, got ${patchReport.totalStringsInjected}", patchReport.totalStringsInjected >= 1000)
            assertEquals(2, patchReport.preservedElements)

            val patchedBytes = mrcFile.readBytes()
            assertFalse(originalMrcBytes.contentEquals(patchedBytes))
            val lightXml = MrcArchivePatcher.readEntryText(patchedBytes, "theme_values.xml")!!
            val darkXml = MrcArchivePatcher.readEntryText(patchedBytes, "nightmode/theme_values.xml")!!
            assertTrue(lightXml.contains("#FF0D84FF"))
            assertTrue(lightXml.contains("Hiển thị &amp; độ sáng"))
            assertTrue(darkXml.contains("DarkTemplate"))

            val statusbarSubId = StockVietsubThemeBuilder.deterministicSubLocalId("mock_default", "statusbar")
            val statusbarMrc = File(rootPath, "content/statusbar/$statusbarSubId.mrc")
            val statusbarSubMrm = File(rootPath, "meta/statusbar/$statusbarSubId.mrm")
            assertTrue("Missing statusbar.mrc should be auto-created", statusbarMrc.isFile)
            assertTrue("Missing statusbar.mrm should be auto-created", statusbarSubMrm.isFile)

            val backups = themeRepo.listBackups()
            assertEquals(1, backups.size)
            assertEquals(38, backups.first().createdPaths.size)
            val restoredCount = themeRepo.restoreBackup(backups.first()).getOrThrow()
            assertEquals(2, restoredCount)
            assertTrue(originalMrcBytes.contentEquals(mrcFile.readBytes()))
            assertTrue(originalMrmBytes.contentEquals(mrmFile.readBytes()))
            assertFalse("Synthetic created statusbar.mrc should be deleted on clean rollback", statusbarMrc.isFile)
            assertFalse("Synthetic created statusbar.mrm should be deleted on clean rollback", statusbarSubMrm.isFile)

            val (_, scannedAfter) = themeRepo.scanThemes()
            val sampleInstalledBloat = listOf(
                BloatwareItem("com.miui.systemAdSolution", "MSA (Quảng cáo hệ thống)", BloatCategory.JUNK_SERVICES, BloatAction.DISABLE, BloatRiskLevel.SAFE, "Nguồn chính phát quảng cáo hệ thống", installed = true, runningInBackground = true),
                BloatwareItem("com.miui.daemon", "MIUI Daemon (Ghi log nền)", BloatCategory.JUNK_SERVICES, BloatAction.DISABLE, BloatRiskLevel.SAFE, "Ghi nhật ký ngầm tốn RAM & pin", installed = true, runningInBackground = true),
                BloatwareItem("com.ss.android.ugc.aweme", "Douyin (TikTok nội địa)", BloatCategory.CHINA_APPS, BloatAction.UNINSTALL, BloatRiskLevel.SAFE, "Ứng dụng nội địa Trung Quốc", installed = true),
                BloatwareItem("com.miui.video", "Mi Video nội địa", BloatCategory.XIAOMI_BLOAT, BloatAction.UNINSTALL, BloatRiskLevel.SAFE, "Hay đẩy thông báo quảng cáo tiếng Trung", installed = true),
                BloatwareItem("com.xiaomi.market", "GetApps (Kho ứng dụng nội địa)", BloatCategory.INSTALLER_SERVICES, BloatAction.DISABLE, BloatRiskLevel.MODERATE, "Ẩn an toàn để tránh tự đẩy app rác", installed = true)
            )
            val sampleGoogle = listOf(
                GoogleComponentStatus("com.google.android.gms", "Google Play Services (GMS)", "Nền tảng đăng nhập Google và thông báo đẩy FCM", installed = true, enabled = true, officialDownloadUrl = ""),
                GoogleComponentStatus("com.android.vending", "Google Play Store (CH Play)", "Kho ứng dụng chính thức của Google", installed = false, enabled = false, officialDownloadUrl = ""),
                GoogleComponentStatus("com.google.android.inputmethod.latin", "Bàn phím Gboard", "Gõ tiếng Việt Telex/VNI thay bàn phím Trung Quốc", installed = false, enabled = false, officialDownloadUrl = "")
            )
            val sampleNotif = listOf(
                NotifFixAppItem("com.google.android.gms", "Google Play Services (FCM)", isPriorityMessaging = true, isFixedInSession = true),
                NotifFixAppItem("com.zing.zalo", "Zalo", isPriorityMessaging = true, isFixedInSession = false),
                NotifFixAppItem("com.facebook.orca", "Messenger", isPriorityMessaging = true, isFixedInSession = false)
            )

            HyperViUiState(
                shizukuStatus = ShizukuStatus.EMBEDDED_ADB_READY,
                resolvedDataRoot = "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data",
                deviceDiagnostic = DeviceDiagnosticSnapshot(
                    modelName = "Xiaomi 17 Pro Max",
                    hyperOsVersion = "OS4.0.3.0.WOACNXM",
                    androidRelease = "17",
                    sdkInt = 37,
                    batteryLevel = 92,
                    batteryTempC = 31.4f,
                    batteryHealth = "Tốt",
                    ramUsedMb = 6400L,
                    ramTotalMb = 16384L,
                    storageFreeGb = 412.5f,
                    storageTotalGb = 512.0f,
                    fcmDozeWhitelisted = true,
                    fcmMilletWhitelisted = true,
                    nightSleepDisabled = true,
                    themeDataWritable = true,
                    usbSecuritySettingsEnabled = true
                ),
                romTweaks = RomTweakState(
                    adsDisabled = true,
                    fastAnimationsEnabled = true,
                    privateDnsAdGuardEnabled = true,
                    telemetryDisabled = true,
                    vietnamTimeApplied = true,
                    statusBarNotifIconsEnabled = true,
                    statusBarNetworkSpeedEnabled = true,
                    perAppLocaleCount = 18
                ),
                themes = scannedAfter.mapIndexed { idx, t -> if (idx == 0) t.copy(isActiveTheme = true) else t },
                packVersion = catalog.packVersion,
                profiles = catalog.profiles,
                selectedProfileId = "hyperos_2",
                modulesByProfile = catalog.modulesByProfile,
                includeDarkModeXml = true,
                autoApplyVietnameseLocale = true,
                createMissingModuleMrcs = true,
                lastGeneratedBackupDir = "/storage/emulated/0/MIUI/backup/AllBackup/20261220_215500",
                lastDeliveredTheme = com.hypervi.app.model.DeliveredThemeResult(
                    themeTitle = "HyperOS Default (Việt hóa)",
                    localId = "hypervn_vi_mock001",
                    sourceThemeId = "mock_default",
                    mtzFileName = "HyperOS_Default_Vietsub.mtz",
                    mtzPath = "/storage/emulated/0/Download/HyperOS_Default_Vietsub.mtz",
                    backupFolderName = "20261220_215500",
                    backupDirPath = "/storage/emulated/0/MIUI/backup/AllBackup/20261220_215500",
                    moduleCount = 20,
                    totalStrings = 1372,
                    mamlStringsTranslated = 12,
                    dbRowsInserted = 21
                ),
                currentSystemLocale = "vi-VN,en-US",
                savedPreviousLocale = "zh-CN",
                lastPatchReport = patchReport.copy(localeApplied = true),
                backups = backups,
                bloatwareItems = sampleInstalledBloat,
                selectedBloatPackages = sampleInstalledBloat.map { it.packageName }.toSet(),
                googleComponents = sampleGoogle,
                notifApps = sampleNotif,
                antiReset = AntiResetState(
                    themeStoreRestricted = true,
                    guardServiceRunning = false,
                    blockedChecksCount = 0
                ),
                logs = listOf(
                    ActionLogEntry(
                        id = 2L,
                        timestampMillis = System.currentTimeMillis(),
                        category = "Tiêm Việt hóa",
                        message = "${patchReport.themeTitle}: +${patchReport.totalStringsInjected} chuỗi, tạo mới ${patchReport.createdModules} module, đã chuyển vi-VN",
                        command = "patch mock_default (9 module, dark=true)",
                        severity = LogSeverity.SUCCESS
                    ),
                    ActionLogEntry(
                        id = 1L,
                        timestampMillis = System.currentTimeMillis() - 8_000,
                        category = "ADB tích hợp",
                        message = "Đã kết nối shell nội bộ UID 2000 không cần Shizuku ngoài",
                        command = "adb connect 127.0.0.1:41283",
                        severity = LogSeverity.SUCCESS
                    )
                )
            )
        }

        var screenIdx by mutableIntStateOf(0)
        var isDark by mutableStateOf(true)
        var scale by mutableStateOf(1.0f)

        var activeToast by mutableStateOf<PillToastData?>(null)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val snackbar = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = scale)
            ) {
                HyperViTheme(darkTheme = isDark) {
                    HyperVnShell(
                        state = populatedState,
                        activeTabIndex = screenIdx,
                        onSelectTab = { screenIdx = it },
                        snackbarHostState = snackbar,
                        activeToast = activeToast,
                        onDismissToast = { activeToast = null },
                        onRefresh = {},
                        onOpenAdbPairing = {},
                        onRequestShizuku = {},
                        onInjectTheme = {},
                        onOpenThemeStore = {},
                        onToggleDarkModeXml = {},
                        onToggleAutoLocale = {},
                        onToggleCreateMissingModules = {},
                        onCreateEmulatorSample = {},
                        onToggleBloatSelection = {},
                        onCleanSelectedBloat = {},
                        onRestoreBloatItem = {},
                        onEnableGoogleServices = {},
                        onPickApkToInstall = {},
                        onOpenDownloadUrl = {},
                        onOpenGoogleAccounts = {},
                        onFixAllPriorityNotifications = {},
                        onFixSingleAppNotification = {},
                        onOpenXiaomiBatteryPage = {},
                        onSelectProfile = {},
                        onToggleModule = {},
                        onRestoreBackup = {},
                        onApplyLocaleVi = {},
                        onRestorePreviousLocale = {},
                        onToggleAntiResetLock = {},
                        onToggleGuardService = {}
                    )
                }
            }
        }

        fun snap(fileName: String, idx: Int, dark: Boolean, fontScale: Float = 1.0f) {
            composeRule.runOnIdle {
                screenIdx = idx
                isDark = dark
                scale = fontScale
            }
            composeRule.waitForIdle()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            composeRule.activityRule.scenario.onActivity { activity ->
                val decor = activity.window.decorView
                val w = decor.width.coerceAtLeast(1080)
                val h = decor.height.coerceAtLeast(2400)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                decor.draw(canvas)
                val outFile = File(screenshotDir, fileName)
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
                bitmap.recycle()
                assertTrue("Screenshot written: ${outFile.absolutePath}", outFile.length() > 1000L)
            }
        }

        snap("lg_01_themes_dark.png", idx = 0, dark = true)
        snap("lg_02_themes_light.png", idx = 0, dark = false)
        snap("lg_03_tools_dark.png", idx = 1, dark = true)
        snap("lg_04_packs_dark.png", idx = 2, dark = true)
        snap("lg_05_safety_dark.png", idx = 3, dark = true)
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle {
            activeToast = PillToastData(
                id = 1L,
                message = "Đã cài & lưu Chủ đề Việt hóa Gốc (1.372 chuỗi)",
                severity = ToastSeverity.SUCCESS
            )
        }
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        snap("lg_06_toast_dark.png", idx = 0, dark = true)
    }
}
