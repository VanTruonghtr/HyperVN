package com.hypervi.app.model

enum class ShizukuStatus {
    EMBEDDED_ADB_READY,
    READY,
    LOCAL_FALLBACK,
    PERMISSION_REQUIRED,
    NOT_RUNNING,
    NOT_INSTALLED
}

enum class AppThemeMode(val label: String) {
    SYSTEM("Hệ thống"),
    DARK("Tối"),
    LIGHT("Sáng")
}

enum class AppIconStyle(val aliasSuffix: String, val label: String) {
    PEARL(".LauncherPearl", "Pearl Azure"),
    OBSIDIAN(".LauncherObsidian", "Obsidian Cyan"),
    BLUE(".LauncherBlue", "Liquid Blue")
}

data class DeviceHyperOsInfo(
    val osVersionLabel: String? = null,
    val suggestedProfileId: String? = null,
    val activeThemeId: String? = null,
    val mamlThemeName: String? = null,
    val activeThemeSizes: Map<String, Long> = emptyMap()
)

data class QuickSetupProgress(
    val isRunning: Boolean = false,
    val currentStep: Int = 0,
    val totalSteps: Int = 6,
    val stepLabel: String = "",
    val completedSummary: String? = null
)

data class RomTweakState(
    val adsDisabled: Boolean = false,
    val fastAnimationsEnabled: Boolean = false,
    val powerKeeperUnlocked: Boolean = false,
    val gboardSetDefault: Boolean = false,
    val privateDnsAdGuardEnabled: Boolean = false,
    val telemetryDisabled: Boolean = false,
    val vietnamTimeApplied: Boolean = false,
    val statusBarNotifIconsEnabled: Boolean = false,
    val statusBarNetworkSpeedEnabled: Boolean = false,
    val perAppLocaleCount: Int = 0
)

data class DeviceDiagnosticSnapshot(
    val modelName: String? = null,
    val hyperOsVersion: String? = null,
    val androidRelease: String? = null,
    val sdkInt: Int = 0,
    val batteryLevel: Int? = null,
    val batteryTempC: Float? = null,
    val batteryHealth: String? = null,
    val ramUsedMb: Long? = null,
    val ramTotalMb: Long? = null,
    val storageFreeGb: Float? = null,
    val storageTotalGb: Float? = null,
    val fcmDozeWhitelisted: Boolean = false,
    val fcmMilletWhitelisted: Boolean = false,
    val nightSleepDisabled: Boolean = false,
    val themeDataWritable: Boolean = false,
    val usbSecuritySettingsEnabled: Boolean? = null
)

data class AdbDiscoveryState(
    val networkIp: String? = null,
    val networkLabel: String = "Đang kiểm tra mạng",
    val isWifiConnected: Boolean = true,
    val pairingHost: String? = null,
    val pairingPort: Int? = null,
    val connectHost: String? = null,
    val connectPort: Int? = null,
    val isScanningMdns: Boolean = false,
    val isBusy: Boolean = false,
    val statusDetail: String? = null
)

data class ThemeModuleTarget(
    val resourceCode: String,
    val packageName: String,
    val mrcPath: String,
    val sizeBytes: Long,
    val hasBackup: Boolean = false
)

data class ThemeRecord(
    val localId: String,
    val title: String,
    val author: String,
    val version: String,
    val uiVersion: Int,
    val mrmPath: String,
    val dataRoot: String,
    val modules: List<ThemeModuleTarget>,
    val hasBackup: Boolean = false,
    val isActiveTheme: Boolean = false,
    val lastPatchedAtMillis: Long? = null,
    val lastModifiedEpochSec: Long = 0L,
    val hasChineseText: Boolean = false,
    val hasMamlModules: Boolean = false,
    val rawMrmJson: String? = null
)

data class DeliveredThemeResult(
    val themeTitle: String,
    val localId: String,
    val sourceThemeId: String? = null,
    val mtzFileName: String,
    val mtzPath: String,
    val backupFolderName: String? = null,
    val backupDirPath: String? = null,
    val moduleCount: Int,
    val totalStrings: Int,
    val mamlStringsTranslated: Int = 0,
    val dbRowsInserted: Int = 0
)

data class LocalizationProfile(
    val id: String,
    val label: String,
    val uiVersion: Int,
    val adapterVersion: String,
    val description: String
)

data class LocalizationEntry(
    val name: String,
    val value: String
)

data class LocalizationModulePack(
    val packageName: String,
    val resourceCode: String,
    val fallbackSlot: String,
    val displayName: String,
    val entries: List<LocalizationEntry>
) {
    val stringCount: Int get() = entries.size
}

data class XmlMergeResult(
    val mergedXml: String,
    val addedCount: Int,
    val updatedCount: Int,
    val skippedPlaceholderMismatch: List<String>,
    val preservedNonStringCount: Int
)

data class PatchReport(
    val themeId: String,
    val themeTitle: String,
    val patchedModules: Int,
    val createdModules: Int = 0,
    val totalStringsInjected: Int,
    val totalStringsUpdated: Int,
    val skippedKeys: List<String>,
    val preservedElements: Int,
    val backupPath: String,
    val darkModePatched: Boolean,
    val localeApplied: Boolean = false,
    val mamlStringsTranslated: Int = 0,
    val mrmMetadataTranslated: Boolean = false,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class BackupRecord(
    val themeId: String,
    val themeTitle: String,
    val backupDirPath: String,
    val createdAtMillis: Long,
    val fileCount: Int,
    val totalBytes: Long,
    val fileEntries: List<BackupFileEntry>,
    val createdPaths: List<String> = emptyList()
)

data class BackupFileEntry(
    val resourceCode: String,
    val originalPath: String,
    val backupFilePath: String,
    val sizeBytes: Long,
    val sha256: String
)

enum class LogSeverity {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

data class ActionLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val category: String,
    val message: String,
    val command: String? = null,
    val severity: LogSeverity = LogSeverity.INFO
)

data class AntiResetState(
    val themeStoreRestricted: Boolean = false,
    val guardServiceRunning: Boolean = false,
    val blockedChecksCount: Long = 0L,
    val lastCommandSummary: String? = null
)

// --- Xiaomi China ROM Toolkit Models ---

enum class BloatCategory(val label: String, val shortLabel: String) {
    CHINA_APPS("Ứng dụng nội địa Trung Quốc", "App TQ"),
    XIAOMI_BLOAT("App thừa Xiaomi", "App Xiaomi"),
    JUNK_SERVICES("Dịch vụ nền & Quảng cáo", "Dịch vụ nền"),
    INSTALLER_SERVICES("Gói tự cài & Kho nội địa", "Gói tự cài")
}

enum class BloatRiskLevel(val label: String) {
    SAFE("An toàn"),
    MODERATE("Cẩn trọng")
}

enum class BloatAction {
    UNINSTALL,
    DISABLE
}

data class BloatwareItem(
    val packageName: String,
    val label: String,
    val category: BloatCategory,
    val action: BloatAction,
    val riskLevel: BloatRiskLevel = BloatRiskLevel.SAFE,
    val reason: String = "",
    val installed: Boolean = false,
    val disabledOnDevice: Boolean = false,
    val runningInBackground: Boolean = false,
    val detectedByDeepScan: Boolean = false,
    val removedByHyperVi: Boolean = false
)

data class GoogleComponentStatus(
    val packageName: String,
    val displayName: String,
    val roleDescription: String,
    val installed: Boolean,
    val enabled: Boolean,
    val officialDownloadUrl: String
)

enum class BloatQuickSelectMode {
    SAFE_ONLY,
    ALL,
    NONE
}

data class AppUpdateUiState(
    val isChecking: Boolean = false,
    val statusMessage: String? = null,
    val latestVersion: String? = null,
    val hasUpdate: Boolean = false,
    val releaseUrl: String? = null
)

data class NotifFixAppItem(
    val packageName: String,
    val appLabel: String,
    val isPriorityMessaging: Boolean,
    val isFixedInSession: Boolean = false
)
