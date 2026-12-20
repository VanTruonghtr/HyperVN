package com.hypervi.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hypervi.app.BuildConfig
import com.hypervi.app.adb.AdbPairingNotificationHelper
import com.hypervi.app.data.AppPreferencesStore
import com.hypervi.app.data.AppUpdateChecker
import com.hypervi.app.data.DynamicIconManager
import com.hypervi.app.data.LocalizationPackRepository
import com.hypervi.app.data.OtaPackUpdater
import com.hypervi.app.data.XiaomiThemeRepository
import com.hypervi.app.model.AppUpdateUiState
import com.hypervi.app.model.BloatQuickSelectMode
import com.hypervi.app.model.BloatRiskLevel
import com.hypervi.app.ui.components.ToastSeverity
import com.hypervi.app.model.ActionLogEntry
import com.hypervi.app.model.AdbDiscoveryState
import com.hypervi.app.model.AntiResetState
import com.hypervi.app.model.AppIconStyle
import com.hypervi.app.model.AppThemeMode
import com.hypervi.app.model.BackupRecord
import com.hypervi.app.model.BloatwareItem
import com.hypervi.app.model.DeviceDiagnosticSnapshot
import com.hypervi.app.model.DeviceHyperOsInfo
import com.hypervi.app.model.GoogleComponentStatus
import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.model.LocalizationProfile
import com.hypervi.app.model.LogSeverity
import com.hypervi.app.model.NotifFixAppItem
import com.hypervi.app.model.PatchReport
import com.hypervi.app.model.QuickSetupProgress
import com.hypervi.app.model.RomTweakState
import com.hypervi.app.model.ShizukuStatus
import com.hypervi.app.model.ThemeRecord
import com.hypervi.app.protect.AntiResetController
import com.hypervi.app.protect.ThemeProtectService
import com.hypervi.app.shizuku.FileAccessBridge
import com.hypervi.app.tools.BloatwareCleanerEngine
import com.hypervi.app.tools.GoogleServicesManager
import com.hypervi.app.tools.HyperOsTweaksEngine
import com.hypervi.app.tools.NotificationFixEngine
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface NavDestination {
    data object Themes : NavDestination
    data object Tools : NavDestination
    data object Packs : NavDestination
    data object Safety : NavDestination
}

data class HyperViUiState(
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
    val adbDiscovery: AdbDiscoveryState = AdbDiscoveryState(),
    val deviceInfo: DeviceHyperOsInfo = DeviceHyperOsInfo(),
    val deviceDiagnostic: DeviceDiagnosticSnapshot = DeviceDiagnosticSnapshot(),
    val quickSetup: QuickSetupProgress = QuickSetupProgress(),
    val romTweaks: RomTweakState = RomTweakState(),
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val appIconStyle: AppIconStyle = AppIconStyle.PEARL,
    val resolvedDataRoot: String? = null,
    val isScanning: Boolean = false,
    val isPatchingThemeId: String? = null,
    val isCloningThemeId: String? = null,
    val themes: List<ThemeRecord> = emptyList(),
    val scanError: String? = null,
    val packVersion: String = "",
    val customPackOverlayCount: Int = 0,
    val isDownloadingOtaPack: Boolean = false,
    val appUpdate: AppUpdateUiState = AppUpdateUiState(),
    val profiles: List<LocalizationProfile> = emptyList(),
    val selectedProfileId: String = "hyperos_2",
    val modulesByProfile: Map<String, List<LocalizationModulePack>> = emptyMap(),
    val disabledModulePackages: Set<String> = emptySet(),
    val includeDarkModeXml: Boolean = true,
    val autoApplyVietnameseLocale: Boolean = true,
    val createMissingModuleMrcs: Boolean = true,
    val translateMamlAndMetadata: Boolean = true,
    val useOnlineTranslate: Boolean = true,
    val isBatchTranslatingThemes: Boolean = false,
    val batchTranslateStatus: String? = null,
    val isInstallingStockTheme: Boolean = false,
    val isExportingStockMtz: Boolean = false,
    val isPatchingBak: Boolean = false,
    val isCleaningBackup: Boolean = false,
    val lastGeneratedBackupDir: String? = null,
    val lastPatchReport: PatchReport? = null,
    val backups: List<BackupRecord> = emptyList(),
    val antiReset: AntiResetState = AntiResetState(),
    val currentSystemLocale: String? = null,
    val savedPreviousLocale: String? = null,
    // Tools state
    val bloatwareItems: List<BloatwareItem> = emptyList(),
    val selectedBloatPackages: Set<String> = emptySet(),
    val isScanningTools: Boolean = false,
    val isRunningToolAction: Boolean = false,
    val googleCoreControlEnabled: Boolean? = null,
    val googleComponents: List<GoogleComponentStatus> = emptyList(),
    val notifApps: List<NotifFixAppItem> = emptyList(),
    val fixedNotifPackages: Set<String> = emptySet(),
    val logs: List<ActionLogEntry> = emptyList()
) {
    val activeProfile: LocalizationProfile?
        get() = profiles.firstOrNull { it.id == selectedProfileId } ?: profiles.firstOrNull()

    val activeModules: List<LocalizationModulePack>
        get() = modulesByProfile[selectedProfileId].orEmpty()

    val enabledModules: List<LocalizationModulePack>
        get() = activeModules.filterNot { it.packageName in disabledModulePackages }

    val hasPrivilegedChannel: Boolean
        get() = shizukuStatus == ShizukuStatus.EMBEDDED_ADB_READY || shizukuStatus == ShizukuStatus.READY
}

sealed interface UiEvent {
    data class ShowMessage(
        val message: String,
        val isError: Boolean = false,
        val severity: ToastSeverity = if (isError) ToastSeverity.ERROR else ToastSeverity.SUCCESS
    ) : UiEvent
    data object AdbConnected : UiEvent
    data object OpenAdbPairing : UiEvent
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = AppPreferencesStore(application)
    private val bridge = FileAccessBridge(application)
    private val packRepo = LocalizationPackRepository(application)
    private val themeRepo = XiaomiThemeRepository(application, bridge)
    private val antiResetController = AntiResetController(bridge)
    private val bloatEngine = BloatwareCleanerEngine(application, bridge)
    private val googleManager = GoogleServicesManager(application, bridge)
    private val notifEngine = NotificationFixEngine(application, bridge)
    private val tweaksEngine = HyperOsTweaksEngine(bridge)
    private val logSeq = AtomicLong(1L)
    private val refreshEnvMutex = Mutex()
    private val refreshToolsMutex = Mutex()
    private val pendingEnvRefresh = AtomicBoolean(false)
    private val pendingToolsRefresh = AtomicBoolean(false)
    @Volatile
    private var lastResumeCheckMs = 0L

    private val _uiState = MutableStateFlow(
        HyperViUiState(
            appThemeMode = prefs.getAppThemeMode(),
            appIconStyle = prefs.getAppIconStyle(),
            selectedProfileId = prefs.getSelectedProfileId() ?: "hyperos_2",
            disabledModulePackages = prefs.getDisabledModules(),
            includeDarkModeXml = prefs.getIncludeDarkModeXml(),
            autoApplyVietnameseLocale = prefs.getAutoApplyLocale(),
            createMissingModuleMrcs = prefs.getCreateMissingModules(),
            translateMamlAndMetadata = prefs.getTranslateMamlAndMeta(),
            useOnlineTranslate = prefs.getUseOnlineTranslate(),
            fixedNotifPackages = prefs.getFixedNotifPackages(),
            lastGeneratedBackupDir = prefs.getLastGeneratedBackupDir()
        )
    )
    val uiState: StateFlow<HyperViUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            ThemeProtectService.isRunning.collect { running ->
                _uiState.update { it.copy(antiReset = it.antiReset.copy(guardServiceRunning = running)) }
            }
        }
        viewModelScope.launch {
            ThemeProtectService.blockedCount.collect { count ->
                _uiState.update { it.copy(antiReset = it.antiReset.copy(blockedChecksCount = count)) }
            }
        }
        viewModelScope.launch {
            AdbPairingNotificationHelper.pairedEvents.collect {
                appendLog("ADB tích hợp", "Đã ghép nối thành công qua thông báo nhập 6 số", severity = LogSeverity.SUCCESS)
                refreshEnvironmentAndThemes()
                refreshToolsData()
                emitMessage("Đã kích hoạt lõi ADB tích hợp thành công")
                _events.send(UiEvent.AdbConnected)
            }
        }
        initialize()
    }

    private fun initialize() {
        viewModelScope.launch {
            loadLocalizationCatalog()
            // Automatically reconnect embedded Wireless ADB if previously paired on this device
            if (prefs.hasEverPairedAdb()) {
                val reconnected = bridge.tryAutoReconnectEmbeddedAdb(prefs.getLastAdbConnectPort())
                if (reconnected) {
                    appendLog(
                        category = "ADB tích hợp",
                        message = "Đã tự động kết nối lại phiên shell UID 2000",
                        severity = LogSeverity.SUCCESS
                    )
                }
            }
            refreshEnvironmentAndThemes()
            refreshToolsData()
        }
    }

    private suspend fun loadLocalizationCatalog() {
        runCatching { packRepo.loadCatalog() }
            .onSuccess { catalog ->
                _uiState.update { state ->
                    val savedProfile = prefs.getSelectedProfileId()
                    val resolvedProfile = when {
                        savedProfile != null && catalog.profiles.any { it.id == savedProfile } -> savedProfile
                        catalog.profiles.any { it.id == state.selectedProfileId } -> state.selectedProfileId
                        else -> catalog.profiles.firstOrNull { it.id == "hyperos_2" }?.id
                            ?: catalog.profiles.firstOrNull()?.id
                            ?: "hyperos_2"
                    }
                    state.copy(
                        packVersion = catalog.packVersion,
                        customPackOverlayCount = catalog.customOverlayCount,
                        profiles = catalog.profiles,
                        selectedProfileId = resolvedProfile,
                        modulesByProfile = catalog.modulesByProfile
                    )
                }
                val activeId = _uiState.value.selectedProfileId
                val totalStrings = catalog.modulesByProfile[activeId]?.sumOf { it.stringCount } ?: 0
                val customNote = if (catalog.customOverlayCount > 0) " + ${catalog.customOverlayCount} gói ngoài" else ""
                appendLog(
                    category = "Gói ngôn ngữ",
                    message = "Đã nạp bộ Việt hóa v${catalog.packVersion} ($totalStrings chuỗi$customNote)",
                    severity = LogSeverity.INFO
                )
            }
            .onFailure { err ->
                appendLog(
                    category = "Gói ngôn ngữ",
                    message = "Không đọc được assets/vi: ${err.message}",
                    severity = LogSeverity.ERROR
                )
            }
    }

    fun refreshEnvironmentAndThemes() {
        pendingEnvRefresh.set(true)
        viewModelScope.launch {
            if (!refreshEnvMutex.tryLock()) return@launch
            try {
                while (pendingEnvRefresh.getAndSet(false)) {
                    _uiState.update { it.copy(isScanning = true, scanError = null) }
                    val status = bridge.ensurePrivilegedReady(allowLocalFallback = true)
                    val privileged = status == ShizukuStatus.EMBEDDED_ADB_READY || status == ShizukuStatus.READY
                    val devInfo = if (privileged) themeRepo.detectDeviceHyperOsInfo() else DeviceHyperOsInfo()
                    val (dataRoot, themes) = themeRepo.scanThemes(
                        activeThemeId = devInfo.activeThemeId,
                        deviceInfo = devInfo
                    )
                    val backups = themeRepo.listBackups()
                    val locale = if (privileged) themeRepo.getSystemLocales() else null
                    val prevLocale = themeRepo.getSavedPreviousLocale()
                    val livePair = if (privileged) tweaksEngine.inspectLiveDeviceAndTweaks(getApplication(), dataRoot) else null
                    val themeStoreLocked = if (privileged) antiResetController.isThemeManagerRestricted() else false

                    _uiState.update { state ->
                        // Auto-select detected HyperOS profile if user hasn't manually pinned one yet
                        val nextProfile = if (
                            prefs.getSelectedProfileId() == null &&
                            devInfo.suggestedProfileId != null &&
                            state.profiles.any { it.id == devInfo.suggestedProfileId }
                        ) {
                            devInfo.suggestedProfileId
                        } else {
                            state.selectedProfileId
                        }

                        val mergedTweaks = if (livePair != null) {
                            val live = livePair.first
                            live.copy(
                                powerKeeperUnlocked = state.romTweaks.powerKeeperUnlocked,
                                gboardSetDefault = state.romTweaks.gboardSetDefault,
                                perAppLocaleCount = state.romTweaks.perAppLocaleCount
                            )
                        } else {
                            state.romTweaks
                        }

                        state.copy(
                            shizukuStatus = status,
                            deviceInfo = devInfo,
                            deviceDiagnostic = livePair?.second ?: state.deviceDiagnostic,
                            selectedProfileId = nextProfile,
                            resolvedDataRoot = dataRoot,
                            isScanning = false,
                            themes = themes,
                            backups = backups,
                            currentSystemLocale = locale,
                            savedPreviousLocale = prevLocale,
                            romTweaks = mergedTweaks,
                            antiReset = if (privileged) {
                                state.antiReset.copy(themeStoreRestricted = themeStoreLocked)
                            } else state.antiReset,
                            scanError = if (dataRoot == null && privileged) {
                                "Chưa tìm thấy thư mục MIUI/theme/.data. Hãy mở ứng dụng Chủ đề Xiaomi và tải một chủ đề miễn phí rồi quét lại."
                            } else null
                        )
                    }

                    val osSuffix = devInfo.osVersionLabel?.let { " | $it" }.orEmpty()
                    appendLog(
                        category = "Quét thiết bị",
                        message = "Kênh quyền: $status$osSuffix | Chủ đề: ${themes.size} | Sao lưu: ${backups.size}",
                        command = dataRoot?.let { "scan $it/meta/theme/*.mrm" },
                        severity = LogSeverity.INFO
                    )
                }
            } finally {
                _uiState.update { if (it.isScanning) it.copy(isScanning = false) else it }
                refreshEnvMutex.unlock()
            }
        }
    }

    fun refreshToolsData(userInitiated: Boolean = false) {
        pendingToolsRefresh.set(true)
        viewModelScope.launch {
            if (!refreshToolsMutex.tryLock()) return@launch
            try {
                while (pendingToolsRefresh.getAndSet(false)) {
                    _uiState.update { it.copy(isScanningTools = true) }
                    val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
                    val privileged = status == ShizukuStatus.EMBEDDED_ADB_READY || status == ShizukuStatus.READY
                    val bloat = bloatEngine.loadCatalogAndScan()
                    val googleCore = if (privileged) googleManager.isGoogleCoreControlEnabled() else null
                    val google = googleManager.inspectGoogleStack()
                    val notifApps = notifEngine.scanCandidateApps(_uiState.value.fixedNotifPackages)
                    val installedBloat = bloat.filter { it.installed }
                    val activeInstalledPkgs = installedBloat.map { it.packageName }.toSet()
                    val preSelectedBloat = installedBloat
                        .filter { it.riskLevel == BloatRiskLevel.SAFE }
                        .map { it.packageName }
                        .toSet()

                    _uiState.update { state ->
                        val nextSelected = if (state.bloatwareItems.isEmpty()) {
                            preSelectedBloat
                        } else {
                            state.selectedBloatPackages.intersect(activeInstalledPkgs)
                        }
                        state.copy(
                            shizukuStatus = if (privileged) status else state.shizukuStatus,
                            isScanningTools = false,
                            bloatwareItems = bloat,
                            selectedBloatPackages = nextSelected,
                            googleCoreControlEnabled = googleCore,
                            googleComponents = google,
                            notifApps = notifApps
                        )
                    }
                    if (userInitiated) {
                        val runningCount = installedBloat.count { it.runningInBackground }
                        emitMessage(
                            "Đã quét xong: phát hiện ${installedBloat.size} app rác ($runningCount chạy ngầm)",
                            severity = ToastSeverity.INFO
                        )
                    }
                }
            } finally {
                _uiState.update { if (it.isScanningTools) it.copy(isScanningTools = false) else it }
                refreshToolsMutex.unlock()
            }
        }
    }

    // --- Beginner-First 1-Tap Full Localization & Persistent Setup ---

    fun runOneTapChinaRomSetup() {
        val initial = _uiState.value
        if (!initial.hasPrivilegedChannel) {
            emitMessage("Hãy bấm 'Bật kết nối ngay' và nhập 6 số để bắt đầu.", isError = true)
            return
        }
        if (initial.quickSetup.isRunning) return

        viewModelScope.launch {
            val summaryParts = mutableListOf<String>()
            val modules = _uiState.value.enabledModules

            // Step 1/6: System locale vi-VN + Vietnam timezone/24h + Android 13+ per-app Vietnamese
            _uiState.update {
                it.copy(
                    quickSetup = QuickSetupProgress(
                        isRunning = true,
                        currentStep = 1,
                        totalSteps = 6,
                        stepLabel = "1/6 · Chuyển Tiếng Việt, giờ VN & ngôn ngữ từng ứng dụng"
                    )
                )
            }
            val (locOk, _) = themeRepo.setSystemLocaleVi()
            val vnTimeRep = tweaksEngine.applyVietnamTimeAnd24h()
            val perAppRep = tweaksEngine.applyPerAppVietnameseLocales()
            val notifIconRep = tweaksEngine.setStatusBarNotificationIcons(true)
            if (locOk) summaryParts.add("vi-VN")
            if (vnTimeRep.ok) summaryParts.add("giờ VN")
            if (perAppRep.ok) summaryParts.add("${perAppRep.successCount} app vi-VN")
            if (notifIconRep.ok) summaryParts.add("icon thông báo")

            // Step 2/6: Install & permanently back up Stock HyperOS Vietnamese Theme (20 apps)
            _uiState.update {
                it.copy(
                    quickSetup = it.quickSetup.copy(
                        currentStep = 2,
                        stepLabel = "2/6 · Cài & sao lưu Chủ đề Việt hóa Gốc (20 ứng dụng)"
                    )
                )
            }
            var stockLocalId: String? = null
            if (modules.isNotEmpty()) {
                val stockRes = themeRepo.installStockVietsubTheme(
                    modules = modules,
                    profile = _uiState.value.activeProfile,
                    includeDarkMode = _uiState.value.includeDarkModeXml
                )
                stockRes.onSuccess { out ->
                    stockLocalId = out.localId
                    summaryParts.add("Chủ đề Gốc (${out.totalStrings} chuỗi)")
                    _uiState.update {
                        it.copy(
                            lastPatchReport = PatchReport(
                                themeId = out.localId,
                                themeTitle = out.title,
                                patchedModules = out.moduleCount,
                                createdModules = out.moduleCount,
                                totalStringsInjected = out.totalStrings,
                                totalStringsUpdated = 0,
                                skippedKeys = emptyList(),
                                preservedElements = 0,
                                backupPath = out.backupMtzFile?.absolutePath ?: out.mrmPath,
                                darkModePatched = out.darkModeIncluded,
                                localeApplied = locOk
                            )
                        )
                    }
                }
            }

            // Step 3/6: Preserve downloaded Store themes' DRM hashes (modifying them in-place triggers "server is down" on HyperOS CN)
            _uiState.update {
                it.copy(
                    quickSetup = it.quickSetup.copy(
                        currentStep = 3,
                        stepLabel = "3/6 · Giữ nguyên chữ ký DRM chủ đề tải từ Kho (tránh lỗi server is down)"
                    )
                )
            }

            // Step 4/6: Enable Google Basic Services + Fix notifications for messaging apps & FCM
            _uiState.update {
                it.copy(
                    quickSetup = it.quickSetup.copy(
                        currentStep = 4,
                        stepLabel = "4/6 · Bật Google & sửa trễ thông báo Zalo/Messenger/FCM"
                    )
                )
            }
            val gmsReport = googleManager.enableBasicGoogleServices()
            if (gmsReport.successCount > 0) summaryParts.add("Google")
            val priorityApps = notifEngine.scanCandidateApps(_uiState.value.fixedNotifPackages)
                .filter { it.isPriorityMessaging }
            val fixedNew = mutableSetOf<String>()
            for (app in priorityApps) {
                val rep = notifEngine.fixNotificationsForPackage(app.packageName)
                if (rep.successCommands > 0) fixedNew.add(app.packageName)
            }
            notifEngine.disableNighttimeSleepRestriction()
            if (fixedNew.isNotEmpty()) {
                val mergedFixed = _uiState.value.fixedNotifPackages + fixedNew
                prefs.setFixedNotifPackages(mergedFixed)
                _uiState.update { it.copy(fixedNotifPackages = mergedFixed) }
                summaryParts.add("thông báo ${fixedNew.size} app")
            }

            // Step 5/6: Ensure Theme Store is unrestricted BEFORE opening it to apply (restricting first causes "can't load rsc" on HyperOS)
            _uiState.update {
                it.copy(
                    quickSetup = it.quickSetup.copy(
                        currentStep = 5,
                        stepLabel = "5/6 · Chuẩn bị Kho Chủ đề sẵn sàng tải chủ đề mới"
                    )
                )
            }
            if (_uiState.value.antiReset.themeStoreRestricted) {
                val unlockReport = antiResetController.setThemeManagerRestricted(false)
                if (unlockReport.success) {
                    _uiState.update {
                        it.copy(antiReset = it.antiReset.copy(themeStoreRestricted = false, lastCommandSummary = unlockReport.summary))
                    }
                }
            }

            // Step 6/6: Refresh & open Xiaomi Theme Manager straight to the Stock Vietnamese Theme
            _uiState.update {
                it.copy(
                    quickSetup = it.quickSetup.copy(
                        currentStep = 6,
                        stepLabel = "6/6 · Hoàn tất & mở Chủ đề để nhấn Áp dụng"
                    )
                )
            }
            val summaryText = if (summaryParts.isNotEmpty()) {
                "Hoàn tất 1 chạm: ${summaryParts.joinToString(" · ")}. Tắt app vẫn giữ nguyên Tiếng Việt."
            } else {
                "Đã hoàn tất kiểm tra 6 bước thiết lập."
            }

            _uiState.update {
                it.copy(
                    quickSetup = QuickSetupProgress(
                        isRunning = false,
                        currentStep = 6,
                        totalSteps = 6,
                        stepLabel = "",
                        completedSummary = summaryText
                    ),
                    romTweaks = it.romTweaks.copy(
                        vietnamTimeApplied = vnTimeRep.ok || it.romTweaks.vietnamTimeApplied,
                        perAppLocaleCount = maxOf(perAppRep.successCount, it.romTweaks.perAppLocaleCount)
                    )
                )
            }
            appendLog("Việt hóa 1 chạm", summaryText, severity = LogSeverity.SUCCESS)
            refreshEnvironmentAndThemes()
            refreshToolsData()
            emitMessage("Đã xong. Nhấn Áp dụng ở trang Chủ đề vừa mở để giữ Tiếng Việt lâu dài.")
            if (stockLocalId != null) {
                themeRepo.openXiaomiThemeDetail(stockLocalId!!)
            }
        }
    }

    // --- Built-in Wireless ADB Pairing & Auto-Connect (Zero external Shizuku app!) ---

    fun onAppResumed() {
        val now = System.currentTimeMillis()
        if (now - lastResumeCheckMs < 4_000L) return
        lastResumeCheckMs = now
        val snap = _uiState.value
        if (snap.hasPrivilegedChannel || snap.adbDiscovery.isBusy || snap.isScanning || !prefs.hasEverPairedAdb()) {
            return
        }
        viewModelScope.launch {
            val ok = bridge.tryAutoReconnectEmbeddedAdb(prefs.getLastAdbConnectPort())
            if (ok) {
                appendLog("ADB tích hợp", "Đã tự kết nối lại khi mở lại ứng dụng", severity = LogSeverity.SUCCESS)
                refreshEnvironmentAndThemes()
                refreshToolsData()
            }
        }
    }

    fun startAdbMdnsDiscovery() {
        val net = bridge.embeddedAdb.getActiveNetworkInfo()
        val initialStatus = if (!net.isWifiConnected) {
            "Hãy kết nối Wi-Fi để tự dò Gỡ lỗi không dây"
        } else {
            "Đang tự dò cổng trên ${net.label} (${net.ipAddress ?: "cục bộ"})"
        }
        _uiState.update {
            it.copy(
                adbDiscovery = it.adbDiscovery.copy(
                    networkIp = net.ipAddress,
                    networkLabel = net.label,
                    isWifiConnected = net.isWifiConnected,
                    isScanningMdns = true,
                    statusDetail = initialStatus
                )
            )
        }
        bridge.embeddedAdb.startMdnsDiscovery(
            onPairingFound = { host, port ->
                AdbPairingNotificationHelper.updateDiscoveredPairing(host, port)
                if (AdbPairingNotificationHelper.isPairingNotificationActive) {
                    AdbPairingNotificationHelper.showPairingPrompt(
                        context = getApplication(),
                        pairingPort = port
                    )
                }
                _uiState.update {
                    it.copy(
                        adbDiscovery = it.adbDiscovery.copy(
                            pairingHost = host,
                            pairingPort = port,
                            statusDetail = "Đã tự nhận cổng ghép nối $port trên $host"
                        )
                    )
                }
            },
            onConnectFound = { host, port ->
                AdbPairingNotificationHelper.updateDiscoveredConnect(host, port)
                _uiState.update {
                    it.copy(
                        adbDiscovery = it.adbDiscovery.copy(
                            connectHost = host,
                            connectPort = port
                        )
                    )
                }
            },
            onPairingLost = {
                AdbPairingNotificationHelper.clearDiscoveredPairing()
                _uiState.update {
                    it.copy(
                        adbDiscovery = it.adbDiscovery.copy(
                            pairingHost = null,
                            pairingPort = null
                        )
                    )
                }
            },
            onConnectLost = {
                AdbPairingNotificationHelper.clearDiscoveredConnect()
                _uiState.update {
                    it.copy(
                        adbDiscovery = it.adbDiscovery.copy(
                            connectHost = null,
                            connectPort = null
                        )
                    )
                }
            }
        )
    }

    fun stopAdbMdnsDiscovery(force: Boolean = false) {
        if (!force && AdbPairingNotificationHelper.isPairingNotificationActive) {
            return
        }
        bridge.embeddedAdb.stopMdnsDiscovery()
        _uiState.update {
            it.copy(adbDiscovery = it.adbDiscovery.copy(isScanningMdns = false))
        }
    }

    fun pairAndConnectEmbeddedAdb(
        pairingCode: String,
        manualPairingPortText: String = "",
        manualConnectPortText: String = ""
    ) {
        viewModelScope.launch {
            val cleanCode = pairingCode.filter { it.isDigit() }
            if (cleanCode.isNotEmpty() && cleanCode.length != 6) {
                val msg = "Vui lòng nhập đủ 6 chữ số mã ghép nối"
                _uiState.update {
                    it.copy(adbDiscovery = it.adbDiscovery.copy(isBusy = false, statusDetail = msg))
                }
                emitMessage(msg, isError = true)
                return@launch
            }

            val net = bridge.embeddedAdb.getActiveNetworkInfo()
            _uiState.update {
                it.copy(
                    adbDiscovery = it.adbDiscovery.copy(
                        networkIp = net.ipAddress,
                        networkLabel = net.label,
                        isWifiConnected = net.isWifiConnected,
                        isBusy = true,
                        statusDetail = if (cleanCode.length == 6) {
                            "Đang tự dò cổng ghép nối trên ${net.label}..."
                        } else {
                            "Đang tự kết nối ADB trên ${net.label}..."
                        }
                    )
                )
            }

            if (cleanCode.length == 6) {
                val manualPairPort = manualPairingPortText.trim().toIntOrNull()
                var resolvedPairHost = _uiState.value.adbDiscovery.pairingHost ?: net.ipAddress
                var resolvedPairPort = manualPairPort ?: _uiState.value.adbDiscovery.pairingPort

                if (resolvedPairPort == null) {
                    val discovered = bridge.embeddedAdb.discoverPairingEndpoint(5500L)
                    if (discovered != null) {
                        resolvedPairHost = discovered.first
                        resolvedPairPort = discovered.second
                        _uiState.update {
                            it.copy(
                                adbDiscovery = it.adbDiscovery.copy(
                                    pairingHost = discovered.first,
                                    pairingPort = discovered.second
                                )
                            )
                        }
                    }
                }

                if (resolvedPairPort == null) {
                    val msg = "Chưa tự dò được cổng ghép nối. Hãy mở mục 'Ghép nối thiết bị bằng mã ghép nối' (chia đôi màn hình) rồi bấm thử lại, hoặc nhập cổng thủ công."
                    _uiState.update {
                        it.copy(adbDiscovery = it.adbDiscovery.copy(isBusy = false, statusDetail = msg))
                    }
                    appendLog("ADB tích hợp", msg, severity = LogSeverity.ERROR)
                    emitMessage(msg, isError = true)
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        adbDiscovery = it.adbDiscovery.copy(
                            statusDetail = "Đang ghép nối qua ${resolvedPairHost ?: "cục bộ"}:$resolvedPairPort..."
                        )
                    )
                }
                val pairRes = bridge.embeddedAdb.pairWireless(resolvedPairPort, cleanCode, resolvedPairHost)
                if (pairRes.isFailure) {
                    val msg = pairRes.exceptionOrNull()?.message ?: "Ghép nối thất bại"
                    _uiState.update {
                        it.copy(adbDiscovery = it.adbDiscovery.copy(isBusy = false, statusDetail = msg))
                    }
                    appendLog("ADB tích hợp", msg, severity = LogSeverity.ERROR)
                    emitMessage(msg, isError = true)
                    return@launch
                }
                appendLog(
                    "ADB tích hợp",
                    "Ghép nối thành công trên ${resolvedPairHost ?: "cục bộ"}:$resolvedPairPort",
                    severity = LogSeverity.SUCCESS
                )
            }

            _uiState.update {
                it.copy(adbDiscovery = it.adbDiscovery.copy(statusDetail = "Đang tự dò cổng kết nối ADB..."))
            }
            val cPort = manualConnectPortText.trim().toIntOrNull() ?: _uiState.value.adbDiscovery.connectPort
            val cHost = _uiState.value.adbDiscovery.connectHost ?: net.ipAddress
            val connRes = bridge.embeddedAdb.connectWireless(cPort, cHost)
            connRes.onSuccess {
                prefs.markAdbPaired(cPort ?: bridge.embeddedAdb.getLastConnectedPort())
                AdbPairingNotificationHelper.dismiss(getApplication())
                stopAdbMdnsDiscovery(force = true)
                _uiState.update {
                    it.copy(
                        adbDiscovery = it.adbDiscovery.copy(
                            isBusy = false,
                            statusDetail = "Đã kết nối ADB tích hợp (UID 2000)"
                        )
                    )
                }
                appendLog("ADB tích hợp", "Đã kết nối shell nội bộ không cần app Shizuku ngoài", severity = LogSeverity.SUCCESS)
                refreshEnvironmentAndThemes()
                refreshToolsData()
                emitMessage("Đã kích hoạt lõi ADB tích hợp thành công")
                viewModelScope.launch { _events.send(UiEvent.AdbConnected) }
            }.onFailure { err ->
                val msg = err.message ?: "Kết nối ADB tích hợp thất bại"
                _uiState.update {
                    it.copy(adbDiscovery = it.adbDiscovery.copy(isBusy = false, statusDetail = msg))
                }
                appendLog("ADB tích hợp", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun openWirelessDebuggingSettings() {
        val app = getApplication<Application>()
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = runCatching { app.startActivity(devIntent); true }.getOrDefault(false)
        if (!opened) {
            runCatching {
                app.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun openWifiSettings() {
        val app = getApplication<Application>()
        runCatching {
            app.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openDeviceInfoSettings() {
        val app = getApplication<Application>()
        val opened = runCatching {
            app.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (!opened) {
            runCatching {
                app.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun openStockThemeInStore() {
        val opened = themeRepo.openXiaomiThemeDetail(com.hypervi.app.engine.StockVietsubThemeBuilder.STOCK_LOCAL_ID)
        if (!opened) {
            emitMessage("Thiết bị này chưa cài ứng dụng Chủ đề Xiaomi.", isError = true)
        }
    }

    fun requestShizukuPermission() {
        val triggered = bridge.requestShizukuPermission()
        if (!triggered) {
            emitMessage("Shizuku ngoài chưa chạy. Bạn có thể dùng ngay ADB tích hợp sẵn trong HyperVN.", isError = true)
        }
    }

    // --- Theme Localization, Custom Pack Import, .bak -> .mtz & Auto vi-VN ---

    fun selectProfile(profileId: String) {
        prefs.setSelectedProfileId(profileId)
        _uiState.update { it.copy(selectedProfileId = profileId) }
    }

    fun toggleModuleEnabled(packageName: String) {
        _uiState.update { state ->
            val updated = state.disabledModulePackages.toMutableSet()
            if (packageName in updated) updated.remove(packageName) else updated.add(packageName)
            prefs.setDisabledModules(updated)
            state.copy(disabledModulePackages = updated)
        }
    }

    fun selectAllModules() {
        prefs.setDisabledModules(emptySet())
        _uiState.update { it.copy(disabledModulePackages = emptySet()) }
    }

    fun selectCoreModulesOnly() {
        val coreSet = setOf(
            "com.android.settings",
            "com.android.systemui",
            "miui.systemui.plugin",
            "com.miui.home",
            "com.miui.securitycenter",
            "framework-res",
            "framework-miui-res"
        )
        _uiState.update { state ->
            val disabled = state.activeModules
                .map { it.packageName }
                .filterNot { it in coreSet }
                .toSet()
            prefs.setDisabledModules(disabled)
            state.copy(disabledModulePackages = disabled)
        }
    }

    fun setIncludeDarkModeXml(enabled: Boolean) {
        prefs.setIncludeDarkModeXml(enabled)
        _uiState.update { it.copy(includeDarkModeXml = enabled) }
    }

    fun setAutoApplyVietnameseLocale(enabled: Boolean) {
        prefs.setAutoApplyLocale(enabled)
        _uiState.update { it.copy(autoApplyVietnameseLocale = enabled) }
    }

    fun setCreateMissingModuleMrcs(enabled: Boolean) {
        prefs.setCreateMissingModules(enabled)
        _uiState.update { it.copy(createMissingModuleMrcs = enabled) }
    }

    fun setTranslateMamlAndMetadata(enabled: Boolean) {
        prefs.setTranslateMamlAndMeta(enabled)
        _uiState.update { it.copy(translateMamlAndMetadata = enabled) }
    }

    fun setUseOnlineTranslate(enabled: Boolean) {
        prefs.setUseOnlineTranslate(enabled)
        _uiState.update { it.copy(useOnlineTranslate = enabled) }
    }

    fun translateAllChineseThemes() {
        viewModelScope.launch {
            val snapshot = _uiState.value
            val targets = snapshot.themes.filter { it.hasChineseText }
            if (targets.isEmpty()) {
                emitMessage("Không phát hiện chủ đề tiếng Trung nào trên máy", severity = ToastSeverity.INFO)
                return@launch
            }
            _uiState.update {
                it.copy(
                    isBatchTranslatingThemes = true,
                    batchTranslateStatus = "Đang chuẩn bị dịch ${targets.size} chủ đề..."
                )
            }
            var successThemes = 0
            var totalMaml = 0
            var totalMeta = 0
            for ((idx, theme) in targets.withIndex()) {
                _uiState.update {
                    it.copy(batchTranslateStatus = "${idx + 1}/${targets.size} · ${theme.title}")
                }
                val res = themeRepo.injectLocalization(
                    theme = theme,
                    selectedModules = snapshot.enabledModules,
                    includeDarkMode = snapshot.includeDarkModeXml,
                    createMissingModules = false,
                    translateMamlAndMetadata = true,
                    useOnlineTranslate = snapshot.useOnlineTranslate
                )
                res.onSuccess { r ->
                    successThemes++
                    totalMaml += r.mamlStringsTranslated
                    if (r.mrmMetadataTranslated) totalMeta++
                }
            }
            if (bridge.hasPrivilegedShell()) {
                bridge.execShell("am force-stop com.android.thememanager")
            }
            val msg = "Đã dịch $successThemes/${targets.size} chủ đề ($totalMeta tên .mrm, $totalMaml chuỗi MAML)"
            _uiState.update {
                it.copy(
                    isBatchTranslatingThemes = false,
                    batchTranslateStatus = msg
                )
            }
            appendLog("Dịch hàng loạt", msg, severity = LogSeverity.SUCCESS)
            refreshEnvironmentAndThemes()
            emitMessage(msg)
        }
    }

    fun translatePickedMtz(uri: Uri) {
        viewModelScope.launch {
            val snapshot = _uiState.value
            _uiState.update { it.copy(isRunningToolAction = true) }
            val res = themeRepo.translateMtzUri(
                uri = uri,
                selectedModules = snapshot.enabledModules,
                includeDarkMode = snapshot.includeDarkModeXml,
                useOnlineTranslate = snapshot.useOnlineTranslate
            )
            _uiState.update { it.copy(isRunningToolAction = false) }
            res.onSuccess { out ->
                val msg = "Đã dịch .mtz: ${out.mamlStringsTranslated} MAML, ${out.systemStringsInjected} chuỗi → ${out.outputFile.name}"
                appendLog("Dịch .mtz", msg, command = out.outputFile.absolutePath, severity = LogSeverity.SUCCESS)
                emitMessage(msg)
            }.onFailure { err ->
                val msg = err.message ?: "Không thể dịch tệp .mtz"
                appendLog("Dịch .mtz", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun importCustomLocalizationPack(uri: Uri) {
        viewModelScope.launch {
            val res = packRepo.importCustomPack(uri)
            res.onSuccess { info ->
                loadLocalizationCatalog()
                val msg = "Đã nhập ${info.importedModules} module gói ngoài (${info.importedStrings} chuỗi tiếng Việt)"
                appendLog("Nhập gói ngôn ngữ", msg, severity = LogSeverity.SUCCESS)
                emitMessage(msg)
            }.onFailure { err ->
                val msg = err.message ?: "Không nhập được gói ngôn ngữ"
                appendLog("Nhập gói ngôn ngữ", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun clearCustomLocalizationPacks() {
        viewModelScope.launch {
            packRepo.clearCustomPacks()
            loadLocalizationCatalog()
            appendLog("Gói ngôn ngữ", "Đã xóa gói ngôn ngữ nhập ngoài, quay về gói mặc định", severity = LogSeverity.INFO)
            emitMessage("Đã khôi phục bộ ngôn ngữ mặc định", severity = ToastSeverity.INFO)
        }
    }

    fun downloadOtaLocalizationPack(url: String, expectedSha256: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isDownloadingOtaPack = true) }
            val dlRes = OtaPackUpdater.downloadPack(url, expectedSha256.ifBlank { null })
            dlRes.onSuccess { pack ->
                val importRes = packRepo.importCustomPackBytes(pack.bytes, pack.fileName)
                importRes.onSuccess { result ->
                    loadLocalizationCatalog()
                    val shortHash = pack.sha256.take(12)
                    val msg = "Đã tải và nạp ${result.importedModules} module (${result.importedStrings} chuỗi) · SHA $shortHash"
                    appendLog("Gói OTA", msg, command = pack.fileName, severity = LogSeverity.SUCCESS)
                    emitMessage(msg)
                }.onFailure { err ->
                    val msg = err.message ?: "Không thể nạp gói OTA đã tải"
                    appendLog("Gói OTA", msg, severity = LogSeverity.ERROR)
                    emitMessage(msg, isError = true)
                }
            }.onFailure { err ->
                val msg = err.message ?: "Tải gói OTA thất bại"
                appendLog("Gói OTA", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
            _uiState.update { it.copy(isDownloadingOtaPack = false) }
        }
    }

    fun selectBloatPreset(mode: BloatQuickSelectMode) {
        _uiState.update { s ->
            val installed = s.bloatwareItems.filter { it.installed }
            val nextSelection = when (mode) {
                BloatQuickSelectMode.SAFE_ONLY -> installed
                    .filter { it.riskLevel == BloatRiskLevel.SAFE }
                    .map { it.packageName }
                    .toSet()
                BloatQuickSelectMode.ALL -> installed.map { it.packageName }.toSet()
                BloatQuickSelectMode.NONE -> emptySet()
            }
            s.copy(selectedBloatPackages = nextSelection)
        }
    }

    fun checkForAppUpdate() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(appUpdate = it.appUpdate.copy(isChecking = true, statusMessage = "Đang kiểm tra phiên bản mới..."))
            }
            val result = AppUpdateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)
            _uiState.update {
                it.copy(
                    appUpdate = AppUpdateUiState(
                        isChecking = false,
                        statusMessage = result.statusMessage,
                        latestVersion = result.latestVersion,
                        hasUpdate = result.hasUpdate,
                        releaseUrl = result.releaseUrl
                    )
                )
            }
            appendLog("Cập nhật", result.statusMessage, severity = if (result.hasUpdate) LogSeverity.SUCCESS else LogSeverity.INFO)
            emitMessage(
                result.statusMessage,
                severity = if (result.hasUpdate) ToastSeverity.SUCCESS else ToastSeverity.INFO
            )
        }
    }

    fun openExternalUrl(url: String) {
        googleManager.openExternalUrl(url)
    }

    fun buildDiagnosticReport(): String {
        val s = _uiState.value
        val sb = StringBuilder()
        sb.appendLine("=== HyperVN Diagnostic Report ===")
        sb.appendLine("App: HyperVN v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE}, SDK ${android.os.Build.VERSION.SDK_INT})")
        sb.appendLine("HyperOS: ${s.deviceInfo.osVersionLabel ?: "unknown"}")
        sb.appendLine("Privilege: ${s.shizukuStatus} | USB Security Settings: ${s.deviceDiagnostic.usbSecuritySettingsEnabled ?: "unknown"}")
        sb.appendLine("ADB Discovery: wifi=${s.adbDiscovery.isWifiConnected} ip=${s.adbDiscovery.networkIp ?: "none"} pairPort=${s.adbDiscovery.pairingPort ?: "none"} connectPort=${s.adbDiscovery.connectPort ?: "none"}")
        bridge.embeddedAdb.getLastErrorDetail()?.let { err ->
            sb.appendLine("ADB Last Error: $err")
        }
        sb.appendLine("Data root: ${s.resolvedDataRoot ?: "unresolved"} (writable=${s.deviceDiagnostic.themeDataWritable})")
        val bloatInstalled = s.bloatwareItems.count { it.installed }
        val bloatRunning = s.bloatwareItems.count { it.installed && it.runningInBackground }
        val bloatDeep = s.bloatwareItems.count { it.installed && it.detectedByDeepScan }
        sb.appendLine("Bloatware: $bloatInstalled installed ($bloatRunning running, $bloatDeep deep-scan) / ${s.bloatwareItems.size} catalog")
        sb.appendLine("Profile: ${s.selectedProfileId} (${s.enabledModules.size} modules, ${s.enabledModules.sumOf { it.stringCount }} strings)")
        sb.appendLine("Themes: ${s.themes.size} | Active: ${s.themes.firstOrNull { it.isActiveTheme }?.title ?: s.deviceInfo.activeThemeId ?: "none"} | Backups: ${s.backups.size} | Locale: ${s.currentSystemLocale ?: "unknown"}")
        sb.appendLine("FCM Doze=${s.deviceDiagnostic.fcmDozeWhitelisted} | MILLET=${s.deviceDiagnostic.fcmMilletWhitelisted} | Battery=${s.deviceDiagnostic.batteryLevel ?: "?"}%")
        sb.appendLine()
        sb.appendLine("--- Recent Logs (${s.logs.size}) ---")
        val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        s.logs.take(40).forEach { log ->
            val t = fmt.format(java.util.Date(log.timestampMillis))
            sb.appendLine("[$t][${log.severity}][${log.category}] ${log.message}")
            if (!log.command.isNullOrBlank()) {
                sb.appendLine("    $ ${log.command}")
            }
        }
        return sb.toString()
    }

    fun convertBakToMtz(uri: Uri) {
        viewModelScope.launch {
            val res = themeRepo.convertBakUriToMtz(uri)
            res.onSuccess { conv ->
                val msg = "Đã chuyển ${conv.title} (${conv.extractedModules} module) → ${conv.outputFile.name}"
                appendLog("Chuyển .bak → .mtz", msg, command = conv.outputFile.absolutePath, severity = LogSeverity.SUCCESS)
                emitMessage(msg)
            }.onFailure { err ->
                val msg = err.message ?: "Không thể chuyển đổi tệp .bak"
                appendLog("Chuyển .bak → .mtz", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun translateActiveTheme() {
        val currentState = _uiState.value
        if (!currentState.hasPrivilegedChannel && currentState.shizukuStatus != ShizukuStatus.LOCAL_FALLBACK) {
            emitMessage("Hãy kết nối máy (nhập 6 số) trước để dịch chủ đề đang áp dụng.", severity = ToastSeverity.INFO)
            viewModelScope.launch { _events.send(UiEvent.OpenAdbPairing) }
            return
        }
        val activeTheme = XiaomiThemeRepository.findActiveTheme(currentState.themes)
        if (activeTheme == null) {
            emitMessage(
                "Chưa nhận diện được chủ đề đang áp dụng. Hãy bấm Quét lại hoặc chọn chủ đề trong danh sách bên dưới.",
                severity = ToastSeverity.INFO
            )
            return
        }
        val selectedModules = currentState.enabledModules
        if (selectedModules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói ngôn ngữ.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPatchingThemeId = activeTheme.localId) }

            var localeApplied = false
            if (currentState.autoApplyVietnameseLocale && currentState.hasPrivilegedChannel) {
                val (ok, msg) = themeRepo.setSystemLocaleVi()
                localeApplied = ok
                appendLog(
                    category = "Ngôn ngữ hệ thống",
                    message = msg,
                    command = "settings put system system_locales vi-VN,en-US",
                    severity = if (ok) LogSeverity.SUCCESS else LogSeverity.WARNING
                )
            }

            val result = themeRepo.injectLocalization(
                theme = activeTheme,
                selectedModules = selectedModules,
                includeDarkMode = currentState.includeDarkModeXml,
                createMissingModules = currentState.createMissingModuleMrcs,
                translateMamlAndMetadata = true,
                useOnlineTranslate = currentState.useOnlineTranslate
            )
            result.onSuccess { rawReport ->
                val unlocked = if (currentState.hasPrivilegedChannel && currentState.antiReset.themeStoreRestricted) {
                    antiResetController.setThemeManagerRestricted(false).success
                } else false
                val report = rawReport.copy(localeApplied = localeApplied)
                val (_, updatedThemes) = themeRepo.scanThemes(
                    activeThemeId = currentState.deviceInfo.activeThemeId,
                    deviceInfo = currentState.deviceInfo
                )
                val updatedBackups = themeRepo.listBackups()
                val newLocale = if (currentState.hasPrivilegedChannel) themeRepo.getSystemLocales() else currentState.currentSystemLocale
                _uiState.update { state ->
                    state.copy(
                        isPatchingThemeId = null,
                        themes = updatedThemes,
                        backups = updatedBackups,
                        lastPatchReport = report,
                        currentSystemLocale = newLocale,
                        savedPreviousLocale = themeRepo.getSavedPreviousLocale(),
                        antiReset = if (unlocked) state.antiReset.copy(themeStoreRestricted = false) else state.antiReset
                    )
                }
                val mamlNote = if (report.mamlStringsTranslated > 0) ", ${report.mamlStringsTranslated} chuỗi MAML" else ""
                val msg = "Đã Việt hóa chủ đề đang dùng '${report.themeTitle}' (+${report.totalStringsInjected} chuỗi$mamlNote). Mở Chủ đề để áp dụng lại."
                appendLog(
                    category = "Dịch chủ đề đang dùng",
                    message = msg,
                    command = "patch active ${activeTheme.localId} (${report.patchedModules} module)",
                    severity = LogSeverity.SUCCESS
                )
                emitMessage(msg)
            }.onFailure { err ->
                _uiState.update { it.copy(isPatchingThemeId = null) }
                appendLog("Dịch chủ đề đang dùng", err.message ?: "Lỗi dịch chủ đề đang áp dụng", severity = LogSeverity.ERROR)
                emitMessage(err.message ?: "Không thể dịch chủ đề đang áp dụng", isError = true)
            }
        }
    }

    fun injectVietnameseIntoTheme(theme: ThemeRecord) {
        val currentState = _uiState.value
        if (!currentState.hasPrivilegedChannel && currentState.shizukuStatus != ShizukuStatus.LOCAL_FALLBACK) {
            emitMessage("Hãy kết nối máy (nhập 6 số) trước để Việt hóa chủ đề.", severity = ToastSeverity.INFO)
            viewModelScope.launch { _events.send(UiEvent.OpenAdbPairing) }
            return
        }
        val selectedModules = currentState.enabledModules
        if (selectedModules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói ngôn ngữ.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPatchingThemeId = theme.localId) }

            var localeApplied = false
            if (currentState.autoApplyVietnameseLocale && currentState.hasPrivilegedChannel) {
                val (ok, msg) = themeRepo.setSystemLocaleVi()
                localeApplied = ok
                appendLog(
                    category = "Ngôn ngữ hệ thống",
                    message = msg,
                    command = "settings put system system_locales vi-VN,en-US",
                    severity = if (ok) LogSeverity.SUCCESS else LogSeverity.WARNING
                )
            }

            val result = themeRepo.injectLocalization(
                theme = theme,
                selectedModules = selectedModules,
                includeDarkMode = currentState.includeDarkModeXml,
                createMissingModules = currentState.createMissingModuleMrcs,
                translateMamlAndMetadata = currentState.translateMamlAndMetadata,
                useOnlineTranslate = currentState.useOnlineTranslate
            )
            result.onSuccess { rawReport ->
                val report = rawReport.copy(localeApplied = localeApplied)
                val (_, updatedThemes) = themeRepo.scanThemes(
                    activeThemeId = currentState.deviceInfo.activeThemeId,
                    deviceInfo = currentState.deviceInfo
                )
                val updatedBackups = themeRepo.listBackups()
                val newLocale = if (currentState.hasPrivilegedChannel) themeRepo.getSystemLocales() else currentState.currentSystemLocale
                _uiState.update { state ->
                    state.copy(
                        isPatchingThemeId = null,
                        themes = updatedThemes,
                        backups = updatedBackups,
                        lastPatchReport = report,
                        currentSystemLocale = newLocale,
                        savedPreviousLocale = themeRepo.getSavedPreviousLocale()
                    )
                }
                val createdNote = if (report.createdModules > 0) ", tạo mới ${report.createdModules} module" else ""
                val localeNote = if (localeApplied) ", đã chuyển vi-VN" else ""
                appendLog(
                    category = "Tiêm Việt hóa",
                    message = "${report.themeTitle}: +${report.totalStringsInjected} chuỗi$createdNote$localeNote, giữ ${report.preservedElements} thẻ gốc",
                    command = "patch ${theme.localId} (${report.patchedModules} module, dark=${report.darkModePatched})",
                    severity = LogSeverity.SUCCESS
                )
                emitMessage("Đã Việt hóa ${report.themeTitle} (+${report.totalStringsInjected} chuỗi). Mở Chủ đề để áp dụng lại.")
            }.onFailure { err ->
                _uiState.update { it.copy(isPatchingThemeId = null) }
                appendLog("Tiêm Việt hóa", err.message ?: "Lỗi tiêm tệp .mrc", severity = LogSeverity.ERROR)
                emitMessage(err.message ?: "Không thể tiêm Việt hóa", isError = true)
            }
        }
    }

    fun installStockVietsubTheme(openStoreAfter: Boolean = true) {
        val currentState = _uiState.value
        if (!currentState.hasPrivilegedChannel && currentState.shizukuStatus != ShizukuStatus.LOCAL_FALLBACK) {
            emitMessage("Hãy kết nối máy (nhập 6 số) trước để cài trực tiếp vào Kho Chủ đề.", severity = ToastSeverity.INFO)
            viewModelScope.launch { _events.send(UiEvent.OpenAdbPairing) }
            return
        }
        val modules = currentState.enabledModules
        if (modules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isInstallingStockTheme = true) }

            var localeApplied = false
            var perAppCount = 0
            if (currentState.hasPrivilegedChannel) {
                if (currentState.autoApplyVietnameseLocale) {
                    val (ok, msg) = themeRepo.setSystemLocaleVi()
                    localeApplied = ok
                    appendLog(
                        category = "Ngôn ngữ hệ thống",
                        message = msg,
                        command = "settings put system system_locales vi-VN,en-US",
                        severity = if (ok) LogSeverity.SUCCESS else LogSeverity.WARNING
                    )
                }
                tweaksEngine.applyVietnamTimeAnd24h()
                val perApp = tweaksEngine.applyPerAppVietnameseLocales()
                if (perApp.ok) perAppCount = perApp.successCount
            }

            val res = themeRepo.installStockVietsubTheme(
                modules = modules,
                profile = currentState.activeProfile,
                includeDarkMode = currentState.includeDarkModeXml
            )
            res.onSuccess { out ->
                // Keep Theme Manager unrestricted while opening it so HyperOS loads the new theme without "can't load rsc"
                val unlocked = if (currentState.hasPrivilegedChannel && currentState.antiReset.themeStoreRestricted) {
                    antiResetController.setThemeManagerRestricted(false).success
                } else false
                val (_, updatedThemes) = themeRepo.scanThemes(
                    activeThemeId = currentState.deviceInfo.activeThemeId,
                    deviceInfo = currentState.deviceInfo
                )
                val updatedBackups = themeRepo.listBackups()
                val newLocale = if (currentState.hasPrivilegedChannel) themeRepo.getSystemLocales() else currentState.currentSystemLocale
                _uiState.update { s ->
                    s.copy(
                        isInstallingStockTheme = false,
                        themes = updatedThemes,
                        backups = updatedBackups,
                        currentSystemLocale = newLocale,
                        savedPreviousLocale = themeRepo.getSavedPreviousLocale(),
                        antiReset = if (unlocked) s.antiReset.copy(themeStoreRestricted = false) else s.antiReset,
                        romTweaks = if (perAppCount > 0) s.romTweaks.copy(perAppLocaleCount = perAppCount) else s.romTweaks,
                        lastPatchReport = PatchReport(
                            themeId = out.localId,
                            themeTitle = out.title,
                            patchedModules = out.moduleCount,
                            createdModules = out.moduleCount,
                            totalStringsInjected = out.totalStrings,
                            totalStringsUpdated = 0,
                            skippedKeys = emptyList(),
                            preservedElements = 0,
                            backupPath = out.backupMtzFile?.absolutePath ?: out.mrmPath,
                            darkModePatched = out.darkModeIncluded,
                            localeApplied = localeApplied
                        )
                    )
                }
                val mtzNote = out.backupMtzFile?.let { " + đã lưu sao lưu ${it.name}" }.orEmpty()
                val msg = "Đã cài & lưu Chủ đề Việt hóa Gốc (${out.totalStrings} chuỗi$mtzNote). Tắt app vẫn giữ nguyên Tiếng Việt."
                appendLog("Chủ đề gốc Vietsub", msg, command = out.mrmPath, severity = LogSeverity.SUCCESS)
                emitMessage(msg)
                if (openStoreAfter) {
                    themeRepo.openXiaomiThemeDetail(out.localId)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isInstallingStockTheme = false) }
                val msg = err.message ?: "Không thể cài Chủ đề Việt hóa Gốc"
                appendLog("Chủ đề gốc Vietsub", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun cloneAndLocalizeTheme(theme: ThemeRecord) {
        val currentState = _uiState.value
        if (!currentState.hasPrivilegedChannel && currentState.shizukuStatus != ShizukuStatus.LOCAL_FALLBACK) {
            emitMessage("Hãy kết nối máy (nhập 6 số) trước để nhân bản chủ đề.", severity = ToastSeverity.INFO)
            viewModelScope.launch { _events.send(UiEvent.OpenAdbPairing) }
            return
        }
        val modules = currentState.enabledModules
        if (modules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCloningThemeId = theme.localId) }
            val res = themeRepo.cloneThemeAsNewVietsub(
                sourceTheme = theme,
                selectedModules = modules,
                includeDarkMode = currentState.includeDarkModeXml,
                createMissingModules = currentState.createMissingModuleMrcs,
                translateMamlAndMetadata = currentState.translateMamlAndMetadata,
                useOnlineTranslate = currentState.useOnlineTranslate
            )
            res.onSuccess { rep ->
                val unlocked = if (currentState.hasPrivilegedChannel && currentState.antiReset.themeStoreRestricted) {
                    antiResetController.setThemeManagerRestricted(false).success
                } else false
                val (_, updatedThemes) = themeRepo.scanThemes(
                    activeThemeId = currentState.deviceInfo.activeThemeId,
                    deviceInfo = currentState.deviceInfo
                )
                val updatedBackups = themeRepo.listBackups()
                _uiState.update { s ->
                    s.copy(
                        isCloningThemeId = null,
                        themes = updatedThemes,
                        backups = updatedBackups,
                        antiReset = if (unlocked) s.antiReset.copy(themeStoreRestricted = false) else s.antiReset,
                        lastPatchReport = rep
                    )
                }
                val msg = "Đã sao lưu thành chủ đề mới '${rep.themeTitle}' (giữ nguyên bản gốc). Mở Chủ đề để nhấn Áp dụng."
                appendLog("Nhân bản Việt hóa", msg, command = "clone ${theme.localId} -> ${rep.themeId}", severity = LogSeverity.SUCCESS)
                emitMessage(msg)
                themeRepo.openXiaomiThemeDetail(rep.themeId)
            }.onFailure { err ->
                _uiState.update { it.copy(isCloningThemeId = null) }
                val msg = err.message ?: "Không thể nhân bản chủ đề"
                appendLog("Nhân bản Việt hóa", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun exportStockVietsubMtz() {
        val currentState = _uiState.value
        val modules = currentState.enabledModules
        if (modules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExportingStockMtz = true) }
            val res = themeRepo.exportStockVietsubMtz(
                modules = modules,
                profile = currentState.activeProfile,
                includeDarkMode = currentState.includeDarkModeXml
            )
            _uiState.update { it.copy(isExportingStockMtz = false) }
            res.onSuccess { out ->
                val msg = "Đã xuất ${out.outputFile.name} (${out.moduleCount} app, ${out.totalStrings} chuỗi)"
                appendLog("Xuất .mtz gốc", msg, command = out.outputFile.absolutePath, severity = LogSeverity.SUCCESS)
                emitMessage(msg)
            }.onFailure { err ->
                val msg = err.message ?: "Không thể xuất tệp .mtz"
                appendLog("Xuất .mtz gốc", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun openMiuiBackupApp() { if (!themeRepo.openMiuiBackupAndRestore()) { emitMessage("Hãy mở Cài đặt → Giới thiệu điện thoại → Sao lưu & khôi phục → Thiết bị di động.", severity = ToastSeverity.INFO) } }

    fun createVietsubBackupAndExportMtz() {
        val currentState = _uiState.value
        val modules = currentState.enabledModules
        if (modules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPatchingBak = true) }
            val unlocked = if (currentState.hasPrivilegedChannel && currentState.antiReset.themeStoreRestricted) {
                antiResetController.setThemeManagerRestricted(false).success
            } else false
            val res = themeRepo.createStandaloneVietsubBackupAndExportMtz(
                modules = modules,
                profile = currentState.activeProfile,
                includeDarkMode = currentState.includeDarkModeXml
            )
            res.onSuccess { rep ->
                prefs.setLastGeneratedBackupDir(rep.newBackupDirPath)
                _uiState.update { s ->
                    s.copy(
                        isPatchingBak = false,
                        lastGeneratedBackupDir = rep.newBackupDirPath,
                        antiReset = if (unlocked) s.antiReset.copy(themeStoreRestricted = false) else s.antiReset,
                        lastPatchReport = PatchReport(
                            themeId = com.hypervi.app.engine.StockVietsubThemeBuilder.STOCK_LOCAL_ID,
                            themeTitle = com.hypervi.app.engine.StockVietsubThemeBuilder.STOCK_TITLE_VI,
                            patchedModules = rep.moduleCount,
                            createdModules = rep.moduleCount,
                            totalStringsInjected = rep.totalStrings,
                            totalStringsUpdated = 0,
                            skippedKeys = emptyList(),
                            preservedElements = 0,
                            backupPath = rep.newBackupDirPath,
                            darkModePatched = currentState.includeDarkModeXml
                        )
                    )
                }
                val dbNote = if (rep.dbRowsInserted > 0) " · DB +${rep.dbRowsInserted} dòng (${rep.dbTablesUpdated} bảng)" else ""
                val compNote = if (rep.wasZlibCompressed) " · nén zlib" else ""
                val msg = "Đã tạo bản sao lưu mới '${rep.newBackupFolderName}' (thêm Chủ đề Việt hóa ${rep.moduleCount} app) & xuất ${rep.mtzFile.name} ra Download. Chọn Khôi phục bản mới nhất trên cùng."
                appendLog(
                    category = "Tạo Backup Global",
                    message = "$msg$dbNote$compNote",
                    command = "${rep.bakPath} | ${rep.mtzFile.absolutePath}",
                    severity = LogSeverity.SUCCESS
                )
                emitMessage(msg)
                themeRepo.openMiuiBackupAndRestore()
            }.onFailure { err ->
                _uiState.update { it.copy(isPatchingBak = false) }
                val msg = err.message ?: "Không thể tạo bản sao lưu chủ đề Việt hóa"
                appendLog("Tạo Backup Global", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun cleanupGeneratedBackupAndKeepTheme() {
        val currentState = _uiState.value
        val targetDir = currentState.lastGeneratedBackupDir
        viewModelScope.launch {
            _uiState.update { it.copy(isCleaningBackup = true) }
            var deletedOk = true
            if (!targetDir.isNullOrBlank()) {
                deletedOk = themeRepo.deleteGeneratedBackupFolder(targetDir).getOrDefault(false)
            }
            var lockApplied = currentState.antiReset.themeStoreRestricted
            if (currentState.hasPrivilegedChannel) {
                val lockRep = antiResetController.setThemeManagerRestricted(true)
                if (lockRep.success) lockApplied = true
            }
            prefs.setLastGeneratedBackupDir(null)
            _uiState.update { s ->
                s.copy(
                    isCleaningBackup = false,
                    lastGeneratedBackupDir = null,
                    antiReset = s.antiReset.copy(themeStoreRestricted = lockApplied)
                )
            }
            val msg = if (deletedOk) {
                "Đã xóa gói sao lưu tạm, giữ nguyên chủ đề Việt hóa và bật khóa chống đặt lại (file .mtz vẫn lưu trong Download)."
            } else {
                "Đã bật khóa chống đặt lại giữ chủ đề Việt hóa. Không xóa được thư mục tạm, bạn có thể xóa thủ công trong MIUI/backup/AllBackup."
            }
            appendLog(
                category = "Giữ theme & Dọn backup",
                message = msg,
                command = targetDir ?: "lock-only",
                severity = if (deletedOk) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            emitMessage(msg, isError = false, severity = if (deletedOk) ToastSeverity.SUCCESS else ToastSeverity.INFO)
        }
    }

    fun patchLatestThemeBackupBak() {
        val currentState = _uiState.value
        val modules = currentState.enabledModules
        if (modules.isEmpty()) {
            emitMessage("Cần bật ít nhất một module trong tab Gói.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPatchingBak = true) }
            val res = themeRepo.patchLatestThemeBackupBak(
                selectedModules = modules,
                includeDarkMode = currentState.includeDarkModeXml,
                translateMaml = currentState.translateMamlAndMetadata
            )
            _uiState.update { it.copy(isPatchingBak = false) }
            res.onSuccess { rep ->
                val injectedNote = if (rep.injectedMrcEntries > 0) ", bổ sung ${rep.injectedMrcEntries} module mới" else ""
                val mamlNote = if (rep.mamlStringsTranslated > 0) ", dịch ${rep.mamlStringsTranslated} chuỗi MAML" else ""
                val descriptNote = if (rep.descriptXmlUpdated) ", đã cập nhật descript.xml" else ""
                val msg = "Đã vá ${rep.patchedMrcEntries} module trong file .bak (+${rep.systemStringsInjected} chuỗi$injectedNote$mamlNote$descriptNote). Mở Sao lưu & Khôi phục → Khôi phục bản vừa tạo."
                appendLog("Vá sao lưu .bak", msg, command = rep.bakPath, severity = LogSeverity.SUCCESS)
                emitMessage(msg)
                themeRepo.openMiuiBackupAndRestore()
            }.onFailure { err ->
                val msg = err.message ?: "Không thể vá tệp sao lưu .bak"
                appendLog("Vá sao lưu .bak", msg, severity = LogSeverity.ERROR)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun applySystemLocaleVietnamese() {
        viewModelScope.launch {
            val (ok, msg) = themeRepo.setSystemLocaleVi()
            appendLog(
                category = "Ngôn ngữ hệ thống",
                message = msg,
                command = "settings put system system_locales vi-VN,en-US",
                severity = if (ok) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            if (ok) {
                _uiState.update {
                    it.copy(
                        currentSystemLocale = "vi-VN,en-US",
                        savedPreviousLocale = themeRepo.getSavedPreviousLocale()
                    )
                }
            }
            emitMessage(msg, isError = !ok)
        }
    }

    fun applySystemLocaleEnglish() {
        viewModelScope.launch {
            val (ok, msg) = themeRepo.setSystemLocale("en-US")
            appendLog(
                category = "Ngôn ngữ hệ thống",
                message = msg,
                command = "settings put system system_locales en-US",
                severity = if (ok) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            if (ok) {
                _uiState.update {
                    it.copy(
                        currentSystemLocale = "en-US",
                        savedPreviousLocale = themeRepo.getSavedPreviousLocale()
                    )
                }
            }
            emitMessage(msg, isError = !ok)
        }
    }

    fun applyPerAppVietnameseLocales() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.applyPerAppVietnameseLocales()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(perAppLocaleCount = rep.successCount) else it.romTweaks
                )
            }
            appendLog(
                category = "Ngôn ngữ từng app",
                message = rep.summary,
                command = "cmd locale set-app-locales <pkg> --locales vi-VN",
                severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun restorePreviousSystemLocale() {
        viewModelScope.launch {
            val (ok, msg) = themeRepo.restorePreviousSystemLocale()
            appendLog(
                category = "Ngôn ngữ hệ thống",
                message = msg,
                command = "settings put system system_locales <previous>",
                severity = if (ok) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            if (ok) {
                val cur = themeRepo.getSystemLocales()
                _uiState.update { it.copy(currentSystemLocale = cur, savedPreviousLocale = null) }
            }
            emitMessage(msg, isError = !ok)
        }
    }

    // --- Bloatware Cleaner ---

    fun toggleBloatSelection(packageName: String) {
        _uiState.update { state ->
            val set = state.selectedBloatPackages.toMutableSet()
            if (packageName in set) set.remove(packageName) else set.add(packageName)
            state.copy(selectedBloatPackages = set)
        }
    }

    fun cleanSelectedBloatware() {
        val state = _uiState.value
        val targets = state.bloatwareItems.filter { it.installed && it.packageName in state.selectedBloatPackages }
        if (targets.isEmpty()) {
            emitMessage("Không có ứng dụng rác nào đang được chọn để gỡ.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val result = bloatEngine.removePackages(targets)
            _uiState.update { it.copy(isRunningToolAction = false) }
            appendLog(
                category = "Dọn app rác",
                message = "Đã gỡ/ẩn ${result.succeeded.size}/${targets.size} ứng dụng (${result.failed.size} lỗi)",
                command = "pm uninstall -k --user 0 (${targets.size} gói)",
                severity = if (result.failed.isEmpty()) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            refreshToolsData()
            emitMessage(
                if (result.succeeded.isNotEmpty()) "Đã dọn sạch ${result.succeeded.size} ứng dụng rác Xiaomi"
                else "Chưa gỡ được ứng dụng nào — kiểm tra kết nối ADB tích hợp hoặc Shizuku",
                isError = result.succeeded.isEmpty()
            )
        }
    }

    fun restoreRemovedBloatware(item: BloatwareItem) {
        viewModelScope.launch {
            val (ok, msg) = bloatEngine.restorePackage(item)
            appendLog(
                category = "Khôi phục ứng dụng",
                message = "${item.label}: $msg",
                command = "cmd package install-existing ${item.packageName}",
                severity = if (ok) LogSeverity.SUCCESS else LogSeverity.ERROR
            )
            refreshToolsData()
            emitMessage(if (ok) "Đã khôi phục ${item.label}" else msg, isError = !ok)
        }
    }

    // --- Google Services & Play Store (.apk / .apks / .xapk) ---

    fun enableGoogleServices() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val report = googleManager.enableBasicGoogleServices()
            _uiState.update { it.copy(isRunningToolAction = false) }
            for ((cmd, out) in report.commandOutputs) {
                appendLog(
                    category = "Dịch vụ Google",
                    message = out,
                    command = cmd,
                    severity = if (out.startsWith("exit=0")) LogSeverity.SUCCESS else LogSeverity.WARNING
                )
            }
            refreshToolsData()
            val ok = report.successCount > 0
            emitMessage(
                if (ok) "Đã kích hoạt dịch vụ Google cơ bản (${report.successCount}/${report.totalCommands} lệnh)"
                else "Cần kết nối ADB tích hợp hoặc Shizuku để kích hoạt GMS",
                isError = !ok
            )
        }
    }

    fun installPickedApk(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val (ok, msg) = googleManager.installApkFromUri(uri)
            _uiState.update { it.copy(isRunningToolAction = false) }
            appendLog(
                category = "Cài đặt gói APK",
                message = msg,
                command = "pm install / install-create <package>",
                severity = if (ok) LogSeverity.SUCCESS else LogSeverity.ERROR
            )
            refreshToolsData()
            emitMessage(if (ok) msg else msg, isError = !ok)
        }
    }

    fun openGoogleDownloadPage(url: String) {
        googleManager.openExternalUrl(url)
    }

    fun openGoogleAccountsSettings() {
        googleManager.openSystemAccountsSettings()
    }

    // --- Notification Fix ---

    fun fixNotificationsForApp(item: NotifFixAppItem) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val report = notifEngine.fixNotificationsForPackage(item.packageName)
            _uiState.update { state ->
                val updatedFixed = if (report.successCommands > 0) {
                    (state.fixedNotifPackages + item.packageName).also { prefs.setFixedNotifPackages(it) }
                } else state.fixedNotifPackages
                state.copy(
                    isRunningToolAction = false,
                    fixedNotifPackages = updatedFixed,
                    notifApps = state.notifApps.map {
                        if (it.packageName == item.packageName && report.successCommands > 0) {
                            it.copy(isFixedInSession = true)
                        } else it
                    }
                )
            }
            appendLog(
                category = "Sửa thông báo",
                message = "${item.appLabel}: hoàn tất ${report.successCommands}/${report.totalCommands} chính sách (Tự khởi chạy + Chạy nền + Gỡ tối ưu pin + Millet)",
                command = "appops 10008/10021/RUN_IN_BACKGROUND + deviceidle + MILLET_NO_RESTRICT_APP ${item.packageName}",
                severity = if (report.successCommands > 0) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            emitMessage(
                if (report.successCommands > 0) "Đã ép tự khởi chạy và chạy nền cho ${item.appLabel}"
                else "Cần kết nối ADB tích hợp hoặc Shizuku để áp dụng sửa thông báo",
                isError = report.successCommands == 0
            )
        }
    }

    fun fixAllPriorityMessagingApps() {
        val priorityApps = _uiState.value.notifApps.filter { it.isPriorityMessaging }
        if (priorityApps.isEmpty()) {
            emitMessage("Chưa tìm thấy ứng dụng nhắn tin ưu tiên nào trên máy.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            var fixedCount = 0
            val newlyFixed = mutableSetOf<String>()
            for (app in priorityApps) {
                val report = notifEngine.fixNotificationsForPackage(app.packageName)
                if (report.successCommands > 0) {
                    fixedCount++
                    newlyFixed.add(app.packageName)
                }
            }
            val (nightOk, nightMsg) = notifEngine.disableNighttimeSleepRestriction()
            _uiState.update { state ->
                val allFixed = (state.fixedNotifPackages + newlyFixed).also { prefs.setFixedNotifPackages(it) }
                state.copy(
                    isRunningToolAction = false,
                    fixedNotifPackages = allFixed,
                    notifApps = state.notifApps.map { it.copy(isFixedInSession = it.packageName in allFixed) }
                )
            }
            appendLog(
                category = "Sửa thông báo hàng loạt",
                message = "Đã tối ưu $fixedCount/${priorityApps.size} app ưu tiên + FCM; $nightMsg",
                command = "batch notif-fix + sec_pc_config_scenario_policies_open=0",
                severity = if (fixedCount > 0 || nightOk) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            emitMessage(
                if (fixedCount > 0) "Đã sửa trễ thông báo cho $fixedCount ứng dụng ưu tiên và Google FCM"
                else "Cần kết nối ADB tích hợp hoặc Shizuku để chạy sửa thông báo",
                isError = fixedCount == 0
            )
        }
    }

    fun openXiaomiBatteryDetail(packageName: String) {
        if (!notifEngine.openXiaomiAppBatterySettings(packageName)) {
            emitMessage("Không mở được trang cài đặt pin ứng dụng trên thiết bị này.", isError = true)
        }
    }

    fun openFcmDiagnostics() {
        if (!notifEngine.openFcmDiagnostics()) {
            emitMessage("Không mở được màn hình chẩn đoán FCM. Hãy quay số *#*#426#*#* để kiểm tra.", isError = true)
        }
    }

    fun openXiaomiCitHardwareTest() {
        if (!HyperOsTweaksEngine.openXiaomiCitHardwareTest(getApplication())) {
            emitMessage("Thiết bị không có trình kiểm tra phần cứng CIT. Hãy quay số *#*#6484#*#*.", isError = true)
        }
    }

    // --- HyperOS ROM Tweaks (Ads / 0.5x Anim / 120Hz / Gboard) ---

    fun disableSystemAds() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.disableSystemAds()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(adsDisabled = true) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "disable MSA/systemAdSolution", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun toggleFastAnimations(fast: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.setFastAnimations(fast)
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(fastAnimationsEnabled = fast) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "animation_scale=${if (fast) "0.5" else "1.0"}", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun unlockHighRefreshRate() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.unlockHighRefreshRate()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(powerKeeperUnlocked = true) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "pm clear com.miui.powerkeeper + 120Hz", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun setGboardDefault() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.setGboardAsDefault()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(gboardSetDefault = true) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "ime set Gboard", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun togglePrivateDnsAdGuard(enable: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.setPrivateDnsAdGuard(enable)
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(privateDnsAdGuardEnabled = enable) else it.romTweaks
                )
            }
            appendLog(
                "Tối ưu HyperOS",
                rep.summary,
                command = if (enable) "private_dns_specifier=${HyperOsTweaksEngine.ADGUARD_DNS_HOST}" else "private_dns_mode=opportunistic",
                severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING
            )
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun disableTelemetryAndLoggers() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.disableTelemetryAndLoggers()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(telemetryDisabled = true) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "disable miui.daemon/bugreport/miservice", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun applyVietnamTimeAnd24h() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.applyVietnamTimeAnd24h()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(vietnamTimeApplied = true) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "Asia/Ho_Chi_Minh + time_12_24=24", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun toggleStatusBarNotifIcons(enable: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.setStatusBarNotificationIcons(enable)
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(statusBarNotifIconsEnabled = enable) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "status_bar_show_notification_icon=${if (enable) 1 else 0}", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun toggleStatusBarNetworkSpeed(enable: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.setStatusBarNetworkSpeed(enable)
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(statusBarNetworkSpeedEnabled = enable) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "status_bar_show_network_speed=${if (enable) 1 else 0}", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun applyRecommendedChinaRomTweaks() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.applyRecommendedChinaRomTweaks()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(
                        adsDisabled = true,
                        telemetryDisabled = true,
                        vietnamTimeApplied = true,
                        fastAnimationsEnabled = true,
                        statusBarNotifIconsEnabled = true
                    ) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "batch recommended China ROM tweaks", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    fun restoreDefaultRomTweaks() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningToolAction = true) }
            val rep = tweaksEngine.restoreDefaultTweaks()
            _uiState.update {
                it.copy(
                    isRunningToolAction = false,
                    romTweaks = if (rep.ok) it.romTweaks.copy(
                        fastAnimationsEnabled = false,
                        privateDnsAdGuardEnabled = false
                    ) else it.romTweaks
                )
            }
            appendLog("Tối ưu HyperOS", rep.summary, command = "restore default animation + DNS", severity = if (rep.ok) LogSeverity.SUCCESS else LogSeverity.WARNING)
            emitMessage(rep.summary, isError = !rep.ok)
        }
    }

    // --- In-App Appearance & Dynamic HyperOS 4 Icon Switcher ---

    fun setAppThemeMode(mode: AppThemeMode) {
        prefs.setAppThemeMode(mode)
        _uiState.update { it.copy(appThemeMode = mode) }
    }

    fun setAppIconStyle(style: AppIconStyle) {
        val ok = DynamicIconManager.applyIcon(getApplication(), style)
        if (ok) {
            prefs.setAppIconStyle(style)
            _uiState.update { it.copy(appIconStyle = style) }
            appendLog("Biểu tượng", "Đã đổi biểu tượng ứng dụng sang ${style.label}", severity = LogSeverity.SUCCESS)
            emitMessage("Đã đổi icon HyperVN sang ${style.label} (màn hình chính sẽ cập nhật sau vài giây)")
        } else {
            emitMessage("Không thể đổi biểu tượng trên thiết bị này", isError = true)
        }
    }

    // --- Backup, Rollback & Anti-Reset ---

    fun restoreBackup(backup: BackupRecord) {
        viewModelScope.launch {
            val result = themeRepo.restoreBackup(backup)
            result.onSuccess { count ->
                val (_, updatedThemes) = themeRepo.scanThemes(
                    activeThemeId = _uiState.value.deviceInfo.activeThemeId,
                    deviceInfo = _uiState.value.deviceInfo
                )
                val updatedBackups = themeRepo.listBackups()
                _uiState.update { it.copy(themes = updatedThemes, backups = updatedBackups) }
                val cleanedNote = if (backup.createdPaths.isNotEmpty()) ", đã dọn ${backup.createdPaths.size} module phụ" else ""
                appendLog(
                    category = "Khôi phục gốc",
                    message = "Đã khôi phục $count tệp gốc cho ${backup.themeTitle}$cleanedNote (xác minh SHA-256)",
                    command = "restore ${backup.backupDirPath}",
                    severity = LogSeverity.SUCCESS
                )
                emitMessage("Đã khôi phục bản gốc cho ${backup.themeTitle}")
            }.onFailure { err ->
                appendLog("Khôi phục gốc", err.message ?: "Khôi phục thất bại", severity = LogSeverity.ERROR)
                emitMessage(err.message ?: "Khôi phục thất bại", isError = true)
            }
        }
    }

    fun openThemeInXiaomiStore(theme: ThemeRecord) {
        val opened = themeRepo.openXiaomiThemeDetail(theme.localId)
        if (opened) {
            appendLog(
                category = "Chủ đề Xiaomi",
                message = "Đã mở chi tiết chủ đề ${theme.title} để áp dụng lại",
                command = "am start com.android.thememanager/.activity.ThemeTabActivity (enter_local_theme=true)",
                severity = LogSeverity.INFO
            )
        } else {
            emitMessage("Thiết bị này chưa cài ứng dụng Chủ đề Xiaomi (com.android.thememanager).", isError = true)
        }
    }

    fun toggleThemeStoreBackgroundLock(restricted: Boolean) {
        viewModelScope.launch {
            val report = antiResetController.setThemeManagerRestricted(restricted)
            _uiState.update { state ->
                state.copy(
                    antiReset = state.antiReset.copy(
                        themeStoreRestricted = if (report.success) restricted else state.antiReset.themeStoreRestricted,
                        lastCommandSummary = report.summary
                    )
                )
            }
            for ((cmd, out) in report.executedCommands) {
                appendLog(
                    category = "Chống đặt lại",
                    message = out,
                    command = cmd,
                    severity = if (report.success) LogSeverity.SUCCESS else LogSeverity.WARNING
                )
            }
            emitMessage(report.summary, isError = !report.success)
        }
    }

    fun toggleProtectGuardService(enable: Boolean) {
        val app = getApplication<Application>()
        val intent = Intent(app, ThemeProtectService::class.java)
        runCatching {
            prefs.setGuardServicePreferred(enable)
            if (enable) {
                ContextCompat.startForegroundService(app, intent)
                appendLog("Dịch vụ bảo vệ", "Đã bật dịch vụ giám sát tín hiệu đặt lại chủ đề (tự chạy lại sau khởi động)", severity = LogSeverity.SUCCESS)
            } else {
                app.stopService(intent)
                appendLog("Dịch vụ bảo vệ", "Đã tắt dịch vụ giám sát chạy nền", severity = LogSeverity.INFO)
            }
        }.onFailure { err ->
            emitMessage("Không thể thay đổi trạng thái dịch vụ bảo vệ: ${err.message}", isError = true)
        }
    }

    fun createSampleThemeForEmulator() {
        viewModelScope.launch {
            themeRepo.createEmulatorSampleTheme()
                .onSuccess { path ->
                    appendLog("Dữ liệu kiểm thử", "Đã tạo chủ đề mẫu tại $path", severity = LogSeverity.SUCCESS)
                    refreshEnvironmentAndThemes()
                    emitMessage("Đã tạo chủ đề mẫu HyperOS để kiểm thử tiêm XML và khôi phục")
                }
                .onFailure { err ->
                    emitMessage("Không thể tạo chủ đề mẫu: ${err.message}", isError = true)
                }
        }
    }

    private fun appendLog(
        category: String,
        message: String,
        command: String? = null,
        severity: LogSeverity = LogSeverity.INFO
    ) {
        val entry = ActionLogEntry(
            id = logSeq.getAndIncrement(),
            timestampMillis = System.currentTimeMillis(),
            category = category,
            message = message,
            command = command,
            severity = severity
        )
        _uiState.update { state ->
            state.copy(logs = (listOf(entry) + state.logs).take(100))
        }
    }

    private fun emitMessage(
        message: String,
        isError: Boolean = false,
        severity: ToastSeverity? = null
    ) {
        val resolved = severity ?: if (isError) ToastSeverity.ERROR else ToastSeverity.SUCCESS
        viewModelScope.launch {
            _events.send(UiEvent.ShowMessage(message, isError = resolved == ToastSeverity.ERROR, severity = resolved))
        }
    }

    override fun onCleared() {
        bridge.unbind()
        super.onCleared()
    }
}
