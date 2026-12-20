package com.hypervi.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hypervi.app.adb.AdbPairingNotificationHelper
import com.hypervi.app.adb.WirelessDebuggingLauncher
import com.hypervi.app.model.AppIconStyle
import com.hypervi.app.model.AppThemeMode
import com.hypervi.app.model.BloatQuickSelectMode
import com.hypervi.app.ui.components.AdbPairingSheet
import com.hypervi.app.ui.components.AppleMotion
import com.hypervi.app.ui.components.DockDestination
import com.hypervi.app.ui.components.DynamicPillToast
import com.hypervi.app.ui.components.LiquidBackdrop
import com.hypervi.app.ui.components.LiquidGlassDock
import com.hypervi.app.ui.components.PillToastData
import com.hypervi.app.ui.components.ToastSeverity
import com.hypervi.app.ui.components.rememberReducedMotion
import kotlinx.coroutines.delay
import com.hypervi.app.ui.screens.PacksScreen
import com.hypervi.app.ui.screens.SafetyScreen
import com.hypervi.app.ui.screens.ThemesScreen
import com.hypervi.app.ui.screens.ToolsScreen
import com.hypervi.app.ui.theme.HyperViTheme
import com.hypervi.app.ui.theme.HyperViTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            viewModel.refreshEnvironmentAndThemes()
            viewModel.refreshToolsData()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        viewModel.refreshEnvironmentAndThemes()
        viewModel.refreshToolsData()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        runCatching {
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = when (state.appThemeMode) {
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
            }
            HyperViTheme(darkTheme = darkTheme) {
                HyperViApp(viewModel = viewModel)
            }
        }
    }

    override fun onDestroy() {
        runCatching {
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
        }
        super.onDestroy()
    }
}

@Composable
fun HyperViApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var activeTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var showAdbSheet by rememberSaveable { mutableStateOf(false) }
    var activeToast by remember { mutableStateOf<PillToastData?>(null) }
    var toastSeq by remember { mutableLongStateOf(1L) }

    fun pushToast(message: String, severity: ToastSeverity) {
        val nextId = toastSeq++
        activeToast = PillToastData(id = nextId, message = message, severity = severity)
    }

    LaunchedEffect(activeToast?.id) {
        val current = activeToast ?: return@LaunchedEffect
        val durationMs = if (current.severity == ToastSeverity.ERROR) 4200L else 3000L
        delay(durationMs)
        if (activeToast?.id == current.id) {
            activeToast = null
        }
    }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.installPickedApk(uri)
    }

    val bakPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.convertBakToMtz(uri)
    }

    val mtzPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.translatePickedMtz(uri)
    }

    val packPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCustomLocalizationPack(uri)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.toggleProtectGuardService(true)
    }

    val adbNotifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            AdbPairingNotificationHelper.showPairingPrompt(context)
        }
        context.findActivity()?.let { WirelessDebuggingLauncher.openInSplitScreen(it) }
    }

    fun launchWirelessDebuggingSplitScreen() {
        val activity = context.findActivity()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            adbNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        AdbPairingNotificationHelper.showPairingPrompt(context)
        val outcome = if (activity != null) {
            WirelessDebuggingLauncher.openInSplitScreen(activity)
        } else {
            viewModel.openWirelessDebuggingSettings()
            WirelessDebuggingLauncher.LaunchOutcome.LAUNCHED_DIRECT
        }
        when (outcome) {
            WirelessDebuggingLauncher.LaunchOutcome.LAUNCHED_SPLIT -> {
                pushToast("Đã mở Gỡ lỗi không dây ở màn hình bên cạnh · Nhập mã 6 số", ToastSeverity.INFO)
            }
            WirelessDebuggingLauncher.LaunchOutcome.LAUNCHED_DIRECT -> {
                pushToast("Đã mở Gỡ lỗi không dây · Kéo thanh thông báo để nhập mã 6 số hoặc chia đôi màn", ToastSeverity.INFO)
            }
            WirelessDebuggingLauncher.LaunchOutcome.FAILED -> {
                pushToast("Không mở được Cài đặt Gỡ lỗi không dây trên thiết bị này", ToastSeverity.ERROR)
            }
        }
    }

    LaunchedEffect(viewModel) {
        withContext(Dispatchers.Main.immediate) {
            viewModel.events.collect { event ->
                when (event) {
                    is UiEvent.ShowMessage -> {
                        pushToast(event.message, event.severity)
                    }
                    UiEvent.AdbConnected -> {
                        showAdbSheet = false
                    }
                    UiEvent.OpenAdbPairing -> {
                        showAdbSheet = true
                    }
                }
            }
        }
    }

    HyperVnShell(
        state = state,
        activeTabIndex = activeTabIndex,
        onSelectTab = { activeTabIndex = it },
        activeToast = activeToast,
        onDismissToast = { activeToast = null },
        onRefresh = viewModel::refreshEnvironmentAndThemes,
        onOpenAdbPairing = { showAdbSheet = true },
        onOpenDeveloperSettings = viewModel::openWirelessDebuggingSettings,
        onRequestShizuku = viewModel::requestShizukuPermission,
        onRunOneTapSetup = viewModel::runOneTapChinaRomSetup,
        onTranslateActiveTheme = viewModel::translateActiveTheme,
        onInjectTheme = viewModel::injectVietnameseIntoTheme,
        onCloneTheme = viewModel::cloneAndLocalizeTheme,
        onOpenThemeStore = viewModel::openThemeInXiaomiStore,
        onInstallStockTheme = viewModel::installStockVietsubTheme,
        onOpenStockThemeStore = viewModel::openStockThemeInStore,
        onExportStockMtz = viewModel::exportStockVietsubMtz,
        onPatchLatestBak = viewModel::patchLatestThemeBackupBak,
        onCreateVietsubBackupAndMtz = viewModel::createVietsubBackupAndExportMtz,
        onRepackLastThemeIntoBackup = viewModel::repackLastDeliveredThemeIntoBackup,
        onCleanupGeneratedBackup = viewModel::cleanupGeneratedBackupAndKeepTheme,
        onOpenMiuiBackup = viewModel::openMiuiBackupApp,
        onPickBakToConvert = { bakPicker.launch(arrayOf("*/*")) },
        onPickMtzToTranslate = { mtzPicker.launch(arrayOf("*/*")) },
        onTranslateAllChineseThemes = viewModel::translateAllChineseThemes,
        onToggleDarkModeXml = viewModel::setIncludeDarkModeXml,
        onToggleAutoLocale = viewModel::setAutoApplyVietnameseLocale,
        onToggleCreateMissingModules = viewModel::setCreateMissingModuleMrcs,
        onToggleTranslateMaml = viewModel::setTranslateMamlAndMetadata,
        onToggleOnlineTranslate = viewModel::setUseOnlineTranslate,
        onCreateEmulatorSample = viewModel::createSampleThemeForEmulator,
        onToggleBloatSelection = viewModel::toggleBloatSelection,
        onSelectBloatPreset = viewModel::selectBloatPreset,
        onRescanTools = { viewModel.refreshToolsData(userInitiated = true) },
        onCleanSelectedBloat = viewModel::cleanSelectedBloatware,
        onRestoreBloatItem = viewModel::restoreRemovedBloatware,
        onEnableGoogleServices = viewModel::enableGoogleServices,
        onPickApkToInstall = {
            apkPicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*"))
        },
        onOpenDownloadUrl = viewModel::openGoogleDownloadPage,
        onOpenGoogleAccounts = viewModel::openGoogleAccountsSettings,
        onFixAllPriorityNotifications = viewModel::fixAllPriorityMessagingApps,
        onFixSingleAppNotification = viewModel::fixNotificationsForApp,
        onOpenXiaomiBatteryPage = viewModel::openXiaomiBatteryDetail,
        onOpenFcmDiagnostics = viewModel::openFcmDiagnostics,
        onDisableSystemAds = viewModel::disableSystemAds,
        onToggleFastAnimations = viewModel::toggleFastAnimations,
        onUnlock120Hz = viewModel::unlockHighRefreshRate,
        onSetGboardDefault = viewModel::setGboardDefault,
        onTogglePrivateDnsAdGuard = viewModel::togglePrivateDnsAdGuard,
        onDisableTelemetry = viewModel::disableTelemetryAndLoggers,
        onApplyVietnamTime = viewModel::applyVietnamTimeAnd24h,
        onToggleStatusBarNotifIcons = viewModel::toggleStatusBarNotifIcons,
        onToggleStatusBarNetworkSpeed = viewModel::toggleStatusBarNetworkSpeed,
        onApplyRecommendedTweaks = viewModel::applyRecommendedChinaRomTweaks,
        onRestoreDefaultTweaks = viewModel::restoreDefaultRomTweaks,
        onSelectProfile = viewModel::selectProfile,
        onToggleModule = viewModel::toggleModuleEnabled,
        onSelectAllModules = viewModel::selectAllModules,
        onSelectCoreModules = viewModel::selectCoreModulesOnly,
        onImportCustomPack = {
            packPicker.launch(arrayOf("text/xml", "application/xml", "application/zip", "*/*"))
        },
        onDownloadOtaPack = viewModel::downloadOtaLocalizationPack,
        onClearCustomPacks = viewModel::clearCustomLocalizationPacks,
        onRestoreBackup = viewModel::restoreBackup,
        onApplyLocaleVi = viewModel::applySystemLocaleVietnamese,
        onApplyLocaleEn = viewModel::applySystemLocaleEnglish,
        onApplyPerAppLocaleVi = viewModel::applyPerAppVietnameseLocales,
        onRestorePreviousLocale = viewModel::restorePreviousSystemLocale,
        onToggleAntiResetLock = viewModel::toggleThemeStoreBackgroundLock,
        onToggleGuardService = { enable ->
            if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.toggleProtectGuardService(enable)
            }
        },
        onSelectThemeMode = viewModel::setAppThemeMode,
        onSelectIconStyle = viewModel::setAppIconStyle,
        onCopyDiagnosticReport = {
            val report = viewModel.buildDiagnosticReport()
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("HyperVN Diagnostic", report))
            pushToast("Đã sao chép báo cáo chẩn đoán vào bảng nhớ tạm", ToastSeverity.SUCCESS)
        },
        onShareDiagnosticReport = {
            val report = viewModel.buildDiagnosticReport()
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Báo cáo chẩn đoán HyperVN v${BuildConfig.VERSION_NAME}")
                putExtra(Intent.EXTRA_TEXT, report)
            }
            runCatching {
                context.startActivity(Intent.createChooser(shareIntent, "Chia sẻ báo cáo HyperVN"))
            }
        },
        onCheckAppUpdate = viewModel::checkForAppUpdate,
        onOpenUpdateUrl = viewModel::openExternalUrl,
        onRefreshDiagnostics = viewModel::refreshEnvironmentAndThemes,
        onOpenCitHardwareTest = viewModel::openXiaomiCitHardwareTest
    )

    if (showAdbSheet) {
        AdbPairingSheet(
            discoveryState = state.adbDiscovery,
            onStartDiscovery = viewModel::startAdbMdnsDiscovery,
            onStopDiscovery = viewModel::stopAdbMdnsDiscovery,
            onOpenDeveloperSettings = ::launchWirelessDebuggingSplitScreen,
            onOpenWifiSettings = viewModel::openWifiSettings,
            onOpenDeviceInfo = viewModel::openDeviceInfoSettings,
            onPairAndConnect = { code, manualPairPort, manualConnectPort ->
                viewModel.pairAndConnectEmbeddedAdb(code, manualPairPort, manualConnectPort)
            },
            onDismiss = { showAdbSheet = false }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

@Composable
fun HyperVnShell(
    state: HyperViUiState,
    activeTabIndex: Int,
    onSelectTab: (Int) -> Unit,
    @Suppress("UNUSED_PARAMETER") snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    activeToast: PillToastData? = null,
    onDismissToast: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onOpenAdbPairing: () -> Unit = {},
    onOpenDeveloperSettings: () -> Unit = {},
    onRequestShizuku: () -> Unit = {},
    onRunOneTapSetup: () -> Unit = {},
    onTranslateActiveTheme: () -> Unit = {},
    onInjectTheme: (com.hypervi.app.model.ThemeRecord) -> Unit = {},
    onCloneTheme: (com.hypervi.app.model.ThemeRecord) -> Unit = {},
    onOpenThemeStore: (com.hypervi.app.model.ThemeRecord) -> Unit = {},
    onInstallStockTheme: (Boolean) -> Unit = {},
    onOpenStockThemeStore: () -> Unit = {},
    onExportStockMtz: () -> Unit = {},
    onPatchLatestBak: () -> Unit = {},
    onCreateVietsubBackupAndMtz: () -> Unit = {},
    onRepackLastThemeIntoBackup: () -> Unit = {},
    onCleanupGeneratedBackup: () -> Unit = {},
    onOpenMiuiBackup: () -> Unit = {},
    onPickBakToConvert: () -> Unit = {},
    onPickMtzToTranslate: () -> Unit = {},
    onTranslateAllChineseThemes: () -> Unit = {},
    onToggleDarkModeXml: (Boolean) -> Unit = {},
    onToggleAutoLocale: (Boolean) -> Unit = {},
    onToggleCreateMissingModules: (Boolean) -> Unit = {},
    onToggleTranslateMaml: (Boolean) -> Unit = {},
    onToggleOnlineTranslate: (Boolean) -> Unit = {},
    onCreateEmulatorSample: () -> Unit = {},
    onToggleBloatSelection: (String) -> Unit = {},
    onSelectBloatPreset: (BloatQuickSelectMode) -> Unit = {},
    onRescanTools: () -> Unit = {},
    onCleanSelectedBloat: () -> Unit = {},
    onRestoreBloatItem: (com.hypervi.app.model.BloatwareItem) -> Unit = {},
    onEnableGoogleServices: () -> Unit = {},
    onPickApkToInstall: () -> Unit = {},
    onOpenDownloadUrl: (String) -> Unit = {},
    onOpenGoogleAccounts: () -> Unit = {},
    onFixAllPriorityNotifications: () -> Unit = {},
    onFixSingleAppNotification: (com.hypervi.app.model.NotifFixAppItem) -> Unit = {},
    onOpenXiaomiBatteryPage: (String) -> Unit = {},
    onOpenFcmDiagnostics: () -> Unit = {},
    onDisableSystemAds: () -> Unit = {},
    onToggleFastAnimations: (Boolean) -> Unit = {},
    onUnlock120Hz: () -> Unit = {},
    onSetGboardDefault: () -> Unit = {},
    onTogglePrivateDnsAdGuard: (Boolean) -> Unit = {},
    onDisableTelemetry: () -> Unit = {},
    onApplyVietnamTime: () -> Unit = {},
    onToggleStatusBarNotifIcons: (Boolean) -> Unit = {},
    onToggleStatusBarNetworkSpeed: (Boolean) -> Unit = {},
    onApplyRecommendedTweaks: () -> Unit = {},
    onRestoreDefaultTweaks: () -> Unit = {},
    onSelectProfile: (String) -> Unit = {},
    onToggleModule: (String) -> Unit = {},
    onSelectAllModules: () -> Unit = {},
    onSelectCoreModules: () -> Unit = {},
    onImportCustomPack: () -> Unit = {},
    onDownloadOtaPack: (String, String) -> Unit = { _, _ -> },
    onClearCustomPacks: () -> Unit = {},
    onRestoreBackup: (com.hypervi.app.model.BackupRecord) -> Unit = {},
    onApplyLocaleVi: () -> Unit = {},
    onApplyLocaleEn: () -> Unit = {},
    onApplyPerAppLocaleVi: () -> Unit = {},
    onRestorePreviousLocale: () -> Unit = {},
    onToggleAntiResetLock: (Boolean) -> Unit = {},
    onToggleGuardService: (Boolean) -> Unit = {},
    onSelectThemeMode: (AppThemeMode) -> Unit = {},
    onSelectIconStyle: (AppIconStyle) -> Unit = {},
    onCopyDiagnosticReport: () -> Unit = {},
    onShareDiagnosticReport: () -> Unit = {},
    onCheckAppUpdate: () -> Unit = {},
    onOpenUpdateUrl: (String) -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onOpenCitHardwareTest: () -> Unit = {}
) {
    val reducedMotion = rememberReducedMotion()
    val destinations = remember {
        listOf(
            DockDestination("Việt hóa", Icons.Outlined.Palette),
            DockDestination("Dọn & Tối ưu", Icons.Outlined.Build),
            DockDestination("Gói", Icons.Outlined.Translate),
            DockDestination("An toàn", Icons.Outlined.Shield)
        )
    }

    val topTitle = when (activeTabIndex) {
        0 -> "HyperVN"
        1 -> "Dọn rác & Dịch vụ"
        2 -> "Gói Việt hóa"
        else -> "An toàn & Sao lưu"
    }

    LiquidBackdrop {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                AnimatedContent(
                    targetState = topTitle,
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(tween(120)) togetherWith fadeOut(tween(100))
                        } else {
                            (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 16 }) togetherWith
                                (fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -it / 20 })
                        }
                    },
                    label = "liquid_header_title",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = HyperViTokens.SpaceMd + 4.dp,
                            end = HyperViTokens.SpaceMd,
                            top = 12.dp,
                            bottom = 8.dp
                        )
                ) { title ->
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                AnimatedContent(
                    targetState = activeTabIndex,
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(tween(140)) togetherWith fadeOut(tween(120))
                        } else {
                            val dir = if (targetState > initialState) 1 else -1
                            (fadeIn(tween(240)) +
                                scaleIn(initialScale = 0.985f, animationSpec = AppleMotion.fluidSpring()) +
                                slideInHorizontally(AppleMotion.fluidSpring()) { dir * (it / 14) }) togetherWith
                                (fadeOut(tween(150)) +
                                    slideOutHorizontally(tween(180)) { -dir * (it / 18) })
                        }
                    },
                    label = "liquid_tab_content",
                    modifier = Modifier.weight(1f)
                ) { tabIdx ->
                    when (tabIdx) {
                        0 -> ThemesScreen(
                            state = state,
                            onRefresh = onRefresh,
                            onOpenAdbPairing = onOpenAdbPairing,
                            onOpenDeveloperSettings = onOpenDeveloperSettings,
                            onRequestShizuku = onRequestShizuku,
                            onRunOneTapSetup = onRunOneTapSetup,
                            onTranslateActiveTheme = onTranslateActiveTheme,
                            onInjectTheme = onInjectTheme,
                            onCloneTheme = onCloneTheme,
                            onOpenThemeStore = onOpenThemeStore,
                            onInstallStockTheme = onInstallStockTheme,
                            onOpenStockThemeStore = onOpenStockThemeStore,
                            onExportStockMtz = onExportStockMtz,
                            onPatchLatestBak = onPatchLatestBak,
                            onCreateVietsubBackupAndMtz = onCreateVietsubBackupAndMtz,
                            onRepackLastThemeIntoBackup = onRepackLastThemeIntoBackup,
                            onCleanupGeneratedBackup = onCleanupGeneratedBackup,
                            onOpenMiuiBackup = onOpenMiuiBackup,
                            onPickBakToConvert = onPickBakToConvert,
                            onPickMtzToTranslate = onPickMtzToTranslate,
                            onTranslateAllChineseThemes = onTranslateAllChineseThemes,
                            onToggleDarkModeXml = onToggleDarkModeXml,
                            onToggleAutoLocale = onToggleAutoLocale,
                            onToggleCreateMissingModules = onToggleCreateMissingModules,
                            onToggleTranslateMaml = onToggleTranslateMaml,
                            onToggleOnlineTranslate = onToggleOnlineTranslate,
                            onCreateEmulatorSample = onCreateEmulatorSample
                        )
                        1 -> ToolsScreen(
                            state = state,
                            onToggleBloatSelection = onToggleBloatSelection,
                            onSelectBloatPreset = onSelectBloatPreset,
                            onRescanTools = onRescanTools,
                            onCleanSelectedBloat = onCleanSelectedBloat,
                            onRestoreBloatItem = onRestoreBloatItem,
                            onEnableGoogleServices = onEnableGoogleServices,
                            onPickApkToInstall = onPickApkToInstall,
                            onOpenDownloadUrl = onOpenDownloadUrl,
                            onOpenGoogleAccounts = onOpenGoogleAccounts,
                            onFixAllPriorityNotifications = onFixAllPriorityNotifications,
                            onFixSingleAppNotification = onFixSingleAppNotification,
                            onOpenXiaomiBatteryPage = onOpenXiaomiBatteryPage,
                            onOpenFcmDiagnostics = onOpenFcmDiagnostics,
                            onDisableSystemAds = onDisableSystemAds,
                            onToggleFastAnimations = onToggleFastAnimations,
                            onUnlock120Hz = onUnlock120Hz,
                            onSetGboardDefault = onSetGboardDefault,
                            onTogglePrivateDnsAdGuard = onTogglePrivateDnsAdGuard,
                            onDisableTelemetry = onDisableTelemetry,
                            onApplyVietnamTime = onApplyVietnamTime,
                            onToggleStatusBarNotifIcons = onToggleStatusBarNotifIcons,
                            onToggleStatusBarNetworkSpeed = onToggleStatusBarNetworkSpeed,
                            onApplyRecommendedTweaks = onApplyRecommendedTweaks,
                            onRestoreDefaultTweaks = onRestoreDefaultTweaks,
                            onOpenAdbPairing = onOpenAdbPairing
                        )
                        2 -> PacksScreen(
                            state = state,
                            onSelectProfile = onSelectProfile,
                            onToggleModule = onToggleModule,
                            onSelectAllModules = onSelectAllModules,
                            onSelectCoreModules = onSelectCoreModules,
                            onImportCustomPack = onImportCustomPack,
                            onDownloadOtaPack = onDownloadOtaPack,
                            onClearCustomPacks = onClearCustomPacks
                        )
                        else -> SafetyScreen(
                            state = state,
                            onRestoreBackup = onRestoreBackup,
                            onApplyLocaleVi = onApplyLocaleVi,
                            onApplyLocaleEn = onApplyLocaleEn,
                            onApplyPerAppLocaleVi = onApplyPerAppLocaleVi,
                            onRestorePreviousLocale = onRestorePreviousLocale,
                            onToggleAntiResetLock = onToggleAntiResetLock,
                            onToggleGuardService = onToggleGuardService,
                            onSelectThemeMode = onSelectThemeMode,
                            onSelectIconStyle = onSelectIconStyle,
                            onCopyDiagnosticReport = onCopyDiagnosticReport,
                            onShareDiagnosticReport = onShareDiagnosticReport,
                            onCheckAppUpdate = onCheckAppUpdate,
                            onOpenUpdateUrl = onOpenUpdateUrl,
                            onRefreshDiagnostics = onRefreshDiagnostics,
                            onOpenCitHardwareTest = onOpenCitHardwareTest
                        )
                    }
                }
            }

            // Bottom fade scrim reaching solid background before the top edge of LiquidGlassDock
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(124.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.32f to MaterialTheme.colorScheme.background.copy(alpha = 0.90f),
                                0.52f to MaterialTheme.colorScheme.background,
                                1.0f to MaterialTheme.colorScheme.background
                            )
                        )
                    )
            )

            LiquidGlassDock(
                items = destinations,
                selectedIndex = activeTabIndex,
                onSelect = onSelectTab,
                modifier = Modifier.align(Alignment.BottomCenter)
            )

            DynamicPillToast(
                toast = activeToast,
                onDismiss = onDismissToast,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 96.dp, start = HyperViTokens.SpaceMd, end = HyperViTokens.SpaceMd)
            )
        }
    }
}
