package com.hypervi.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypervi.app.HyperViUiState
import com.hypervi.app.model.BloatAction
import com.hypervi.app.model.BloatCategory
import com.hypervi.app.model.BloatQuickSelectMode
import com.hypervi.app.model.BloatRiskLevel
import com.hypervi.app.model.BloatwareItem
import com.hypervi.app.model.DeviceDiagnosticSnapshot
import com.hypervi.app.model.GoogleComponentStatus
import com.hypervi.app.model.NotifFixAppItem
import com.hypervi.app.model.RomTweakState
import com.hypervi.app.ui.components.LiquidGlassButton
import com.hypervi.app.ui.components.LiquidGlassCard
import com.hypervi.app.ui.components.LiquidHoldConfirmButton
import com.hypervi.app.ui.components.LiquidPrimaryButton
import com.hypervi.app.ui.components.LiquidSegmentedControl
import com.hypervi.app.ui.components.rememberReducedMotion
import com.hypervi.app.ui.theme.HyperViTokens
import com.hypervi.app.ui.theme.LocalLiquidPalette

@Composable
fun ToolsScreen(
    state: HyperViUiState,
    onToggleBloatSelection: (String) -> Unit,
    onSelectBloatPreset: (BloatQuickSelectMode) -> Unit,
    onRescanTools: () -> Unit = {},
    onCleanSelectedBloat: () -> Unit,
    onRestoreBloatItem: (BloatwareItem) -> Unit,
    onEnableGoogleServices: () -> Unit,
    onPickApkToInstall: () -> Unit,
    onOpenDownloadUrl: (String) -> Unit,
    onOpenGoogleAccounts: () -> Unit,
    onFixAllPriorityNotifications: () -> Unit,
    onFixSingleAppNotification: (NotifFixAppItem) -> Unit,
    onOpenXiaomiBatteryPage: (String) -> Unit,
    onOpenFcmDiagnostics: () -> Unit = {},
    onDisableSystemAds: () -> Unit,
    onToggleFastAnimations: (Boolean) -> Unit,
    onUnlock120Hz: () -> Unit,
    onSetGboardDefault: () -> Unit,
    onTogglePrivateDnsAdGuard: (Boolean) -> Unit = {},
    onDisableTelemetry: () -> Unit = {},
    onApplyVietnamTime: () -> Unit = {},
    onToggleStatusBarNotifIcons: (Boolean) -> Unit = {},
    onToggleStatusBarNetworkSpeed: (Boolean) -> Unit = {},
    onApplyRecommendedTweaks: () -> Unit = {},
    onRestoreDefaultTweaks: () -> Unit = {},
    onOpenAdbPairing: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSection by remember { mutableIntStateOf(0) }
    val sections = remember { listOf("Dọn rác", "Google", "Thông báo", "Tối ưu") }
    val reducedMotion = rememberReducedMotion()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = HyperViTokens.SpaceMd,
            end = HyperViTokens.SpaceMd,
            top = HyperViTokens.SpaceXs,
            bottom = HyperViTokens.DockClearance
        ),
        verticalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)
    ) {
        item(key = "tools_switcher") {
            LiquidSegmentedControl(
                options = sections,
                selectedIndex = selectedSection,
                onSelect = { selectedSection = it }
            )
        }

        if (!state.hasPrivilegedChannel) {
            item(key = "tools_adb_notice") {
                LiquidGlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Cần ADB tích hợp để thực thi",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Kết nối Gỡ lỗi không dây trực tiếp trong HyperVN mà không cần cài Shizuku ngoài",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LiquidGlassButton(onClick = onOpenAdbPairing) {
                            Text("Kết nối", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        item(key = "tools_active_section") {
            AnimatedContent(
                targetState = selectedSection,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(140)) togetherWith fadeOut(tween(110))
                    } else {
                        val dir = if (targetState > initialState) 1 else -1
                        (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { dir * (it / 16) }) togetherWith
                            (fadeOut(tween(140)) + slideOutHorizontally(tween(180)) { -dir * (it / 18) })
                    }
                },
                label = "tools_section_transition"
            ) { section ->
                when (section) {
                    0 -> BloatwareSection(
                        items = state.bloatwareItems,
                        selectedPackages = state.selectedBloatPackages,
                        isScanning = state.isScanningTools,
                        isBusy = state.isRunningToolAction,
                        onToggle = onToggleBloatSelection,
                        onSelectPreset = onSelectBloatPreset,
                        onRescan = onRescanTools,
                        onClean = onCleanSelectedBloat,
                        onRestore = onRestoreBloatItem
                    )
                    1 -> GoogleServicesSection(
                        googleCoreControlEnabled = state.googleCoreControlEnabled,
                        components = state.googleComponents,
                        isBusy = state.isRunningToolAction,
                        onEnableGms = onEnableGoogleServices,
                        onPickApk = onPickApkToInstall,
                        onOpenUrl = onOpenDownloadUrl,
                        onOpenAccounts = onOpenGoogleAccounts
                    )
                    2 -> NotificationFixSection(
                        apps = state.notifApps,
                        diagnostic = state.deviceDiagnostic,
                        isBusy = state.isRunningToolAction,
                        onFixAllPriority = onFixAllPriorityNotifications,
                        onFixSingle = onFixSingleAppNotification,
                        onOpenBattery = onOpenXiaomiBatteryPage,
                        onOpenFcmDiagnostics = onOpenFcmDiagnostics
                    )
                    else -> RomTweaksSection(
                        tweaks = state.romTweaks,
                        privilegedReady = state.hasPrivilegedChannel,
                        isBusy = state.isRunningToolAction,
                        onDisableAds = onDisableSystemAds,
                        onToggleFastAnim = onToggleFastAnimations,
                        onUnlock120Hz = onUnlock120Hz,
                        onSetGboard = onSetGboardDefault,
                        onTogglePrivateDns = onTogglePrivateDnsAdGuard,
                        onDisableTelemetry = onDisableTelemetry,
                        onApplyVietnamTime = onApplyVietnamTime,
                        onToggleStatusBarNotifIcons = onToggleStatusBarNotifIcons,
                        onToggleStatusBarNetworkSpeed = onToggleStatusBarNetworkSpeed,
                        onApplyRecommendedTweaks = onApplyRecommendedTweaks,
                        onRestoreDefaultTweaks = onRestoreDefaultTweaks
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactSearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(HyperViTokens.IconSizeSmall)
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Xóa tìm kiếm",
                        modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(HyperViTokens.RadiusControl),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun BloatFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    } else {
        LocalLiquidPalette.current.dividerColor
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(RoundedCornerShape(HyperViTokens.RadiusControl))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(HyperViTokens.RadiusControl))
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun BloatwareSection(
    items: List<BloatwareItem>,
    selectedPackages: Set<String>,
    isScanning: Boolean = false,
    isBusy: Boolean,
    onToggle: (String) -> Unit,
    onSelectPreset: (BloatQuickSelectMode) -> Unit,
    onRescan: () -> Unit,
    onClean: () -> Unit,
    onRestore: (BloatwareItem) -> Unit
) {
    val liquid = LocalLiquidPalette.current
    var searchQuery by remember { mutableStateOf("") }
    // 0 = all, 1 = running in background, 2..5 = BloatCategory ordinal
    var activeFilter by remember { mutableIntStateOf(0) }

    val installedBloat = remember(items) { items.filter { it.installed } }
    val runningCount = remember(installedBloat) { installedBloat.count { it.runningInBackground } }
    val deepScanCount = remember(installedBloat) { installedBloat.count { it.detectedByDeepScan } }
    val chinaCount = remember(installedBloat) { installedBloat.count { it.category == BloatCategory.CHINA_APPS } }
    val xiaomiCount = remember(installedBloat) { installedBloat.count { it.category == BloatCategory.XIAOMI_BLOAT } }
    val serviceCount = remember(installedBloat) { installedBloat.count { it.category == BloatCategory.JUNK_SERVICES } }
    val installerCount = remember(installedBloat) { installedBloat.count { it.category == BloatCategory.INSTALLER_SERVICES } }

    val filteredInstalled = remember(installedBloat, searchQuery, activeFilter) {
        val byFilter = when (activeFilter) {
            1 -> installedBloat.filter { it.runningInBackground }
            2 -> installedBloat.filter { it.category == BloatCategory.CHINA_APPS }
            3 -> installedBloat.filter { it.category == BloatCategory.XIAOMI_BLOAT }
            4 -> installedBloat.filter { it.category == BloatCategory.JUNK_SERVICES }
            5 -> installedBloat.filter { it.category == BloatCategory.INSTALLER_SERVICES }
            else -> installedBloat
        }
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) byFilter
        else byFilter.filter {
            it.label.lowercase().contains(q) ||
                it.packageName.lowercase().contains(q) ||
                it.reason.lowercase().contains(q)
        }
    }
    val removedBloat = items.filter { it.removedByHyperVi }
    val selectedCount = installedBloat.count { it.packageName in selectedPackages }

    Column(verticalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)) {
        LiquidGlassCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Quét sâu app rác & dịch vụ chạy nền",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        onClick = onRescan,
                        enabled = !isBusy && !isScanning,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (isScanning) "Đang quét..." else "Quét lại",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                Text(
                    text = "${installedBloat.size} phát hiện · $runningCount chạy ngầm · $deepScanCount quét sâu (từ kho ${items.size} gói, bảo vệ lõi hệ thống)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (installedBloat.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
                    ) {
                        TextButton(
                            onClick = { onSelectPreset(BloatQuickSelectMode.SAFE_ONLY) },
                            contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                        ) {
                            Text("Khuyên dùng (An toàn)", style = MaterialTheme.typography.labelMedium)
                        }
                        TextButton(
                            onClick = { onSelectPreset(BloatQuickSelectMode.ALL) },
                            contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                        ) {
                            Text("Chọn hết", style = MaterialTheme.typography.labelMedium)
                        }
                        TextButton(
                            onClick = { onSelectPreset(BloatQuickSelectMode.NONE) },
                            contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                        ) {
                            Text("Bỏ chọn", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                LiquidHoldConfirmButton(
                    label = if (selectedCount > 0) "Giữ để dọn sạch $selectedCount app & dịch vụ" else "Không phát hiện mục cần dọn",
                    holdingLabel = "Tiếp tục giữ để dọn...",
                    busyLabel = "Đang dọn dẹp",
                    leadingIcon = Icons.Outlined.CleaningServices,
                    enabled = selectedCount > 0,
                    isBusy = isBusy,
                    isDestructive = true,
                    onConfirm = onClean
                )
            }
        }

        if (installedBloat.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)) {
                item {
                    BloatFilterChip(
                        label = "Tất cả (${installedBloat.size})",
                        selected = activeFilter == 0,
                        onClick = { activeFilter = 0 }
                    )
                }
                if (runningCount > 0) {
                    item {
                        BloatFilterChip(
                            label = "Chạy ngầm ($runningCount)",
                            selected = activeFilter == 1,
                            onClick = { activeFilter = 1 }
                        )
                    }
                }
                item {
                    BloatFilterChip(
                        label = "App TQ ($chinaCount)",
                        selected = activeFilter == 2,
                        onClick = { activeFilter = 2 }
                    )
                }
                item {
                    BloatFilterChip(
                        label = "App Xiaomi ($xiaomiCount)",
                        selected = activeFilter == 3,
                        onClick = { activeFilter = 3 }
                    )
                }
                item {
                    BloatFilterChip(
                        label = "Dịch vụ nền ($serviceCount)",
                        selected = activeFilter == 4,
                        onClick = { activeFilter = 4 }
                    )
                }
                item {
                    BloatFilterChip(
                        label = "Gói tự cài ($installerCount)",
                        selected = activeFilter == 5,
                        onClick = { activeFilter = 5 }
                    )
                }
            }
        }

        if (installedBloat.size > 4) {
            CompactSearchField(
                query = searchQuery,
                placeholder = "Tìm tên ứng dụng, dịch vụ hoặc lý do...",
                onQueryChange = { searchQuery = it }
            )
        }

        if (filteredInstalled.isNotEmpty()) {
            LiquidGlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    filteredInstalled.forEachIndexed { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 64.dp)
                                .clickable(role = Role.Checkbox) { onToggle(item.packageName) }
                                .padding(start = 8.dp, end = HyperViTokens.SpaceMd, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = item.packageName in selectedPackages,
                                onCheckedChange = null
                            )
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.reason.isNotBlank()) {
                                    Text(
                                        text = item.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val metaLine = buildString {
                                    append(item.category.shortLabel)
                                    if (item.runningInBackground) append(" · Đang chạy ngầm")
                                    if (item.detectedByDeepScan) append(" · Quét sâu")
                                    append(" · ")
                                    append(item.packageName)
                                }
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.runningInBackground) {
                                        MaterialTheme.colorScheme.primary
                                    } else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = if (item.action == BloatAction.DISABLE) "Tắt" else "Gỡ",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (item.riskLevel == BloatRiskLevel.MODERATE) {
                                    Text(
                                        text = "Cẩn trọng",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        if (idx < filteredInstalled.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 60.dp, end = HyperViTokens.SpaceMd),
                                color = liquid.dividerColor
                            )
                        }
                    }
                }
            }
        } else if (installedBloat.isNotEmpty()) {
            LiquidGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Không có mục nào khớp bộ lọc hiện tại",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            searchQuery = ""
                            activeFilter = 0
                        }
                    ) {
                        Text("Xóa bộ lọc", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (removedBloat.isNotEmpty()) {
            Text(
                text = "Đã gỡ gần đây (${removedBloat.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            LiquidGlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    removedBloat.forEachIndexed { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = HyperViTokens.SpaceMd, vertical = HyperViTokens.SpaceSm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.label, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    item.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { onRestore(item) }) {
                                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Khôi phục")
                            }
                        }
                        if (idx < removedBloat.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = HyperViTokens.SpaceMd),
                                color = liquid.dividerColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoogleServicesSection(
    googleCoreControlEnabled: Boolean? = null,
    components: List<GoogleComponentStatus>,
    isBusy: Boolean,
    onEnableGms: () -> Unit,
    onPickApk: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenAccounts: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val coreStatusText = when (googleCoreControlEnabled) {
        true -> "Dịch vụ Google gốc (google_core_control): Đang bật"
        false -> "Dịch vụ Google gốc (google_core_control): Đang tắt — nhấn Kích hoạt"
        null -> "Kiểm tra ${components.size} gói dịch vụ Google, cấu hình & cài trực tiếp .apk / .apks / .xapk"
    }
    Column(verticalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)) {
        LiquidGlassCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Text(
                    text = "Gói dịch vụ Google & Cài đặt APK",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = coreStatusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (googleCoreControlEnabled == true) liquid.successTint else MaterialTheme.colorScheme.onSurfaceVariant
                )
                LiquidPrimaryButton(
                    onClick = onEnableGms,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kích hoạt Dịch vụ Google cơ bản", style = MaterialTheme.typography.labelLarge)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidGlassButton(
                        onClick = onPickApk,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Cài APK/XAPK", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    LiquidGlassButton(
                        onClick = onOpenAccounts,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Tài khoản Google", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }

        LiquidGlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
            Column(modifier = Modifier.fillMaxWidth()) {
                components.forEachIndexed { idx, comp ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 60.dp)
                            .padding(horizontal = HyperViTokens.SpaceMd, vertical = HyperViTokens.SpaceSm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = comp.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = comp.roleDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                        if (comp.enabled) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = liquid.successTint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Sẵn sàng",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = liquid.successTint
                                )
                            }
                        } else {
                            TextButton(onClick = { onOpenUrl(comp.officialDownloadUrl) }) {
                                Text(if (comp.installed) "Đang tắt" else "Tải APK")
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                                )
                            }
                        }
                    }
                    if (idx < components.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = HyperViTokens.SpaceMd),
                            color = liquid.dividerColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationFixSection(
    apps: List<NotifFixAppItem>,
    diagnostic: DeviceDiagnosticSnapshot = DeviceDiagnosticSnapshot(),
    isBusy: Boolean,
    onFixAllPriority: () -> Unit,
    onFixSingle: (NotifFixAppItem) -> Unit,
    onOpenBattery: (String) -> Unit,
    onOpenFcmDiagnostics: () -> Unit = {}
) {
    val liquid = LocalLiquidPalette.current
    var searchQuery by remember { mutableStateOf("") }
    val priorityCount = apps.count { it.isPriorityMessaging }
    val filteredApps = remember(apps, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) apps.take(30)
        else apps.filter { it.appLabel.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)) {
        LiquidGlassCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Text(
                    text = "Sửa lỗi trễ thông báo HyperOS",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Ép bật Tự khởi chạy (AppOps 10008), chạy nền (10021), WAKE_LOCK, gỡ tối ưu pin Doze, giữ mức Active và thêm vào MILLET_NO_RESTRICT_APP kèm Google FCM/GSF.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val healthLine = buildString {
                    append("FCM Doze: ")
                    append(if (diagnostic.fcmDozeWhitelisted) "Đạt" else "Chưa cấp")
                    append(" · MILLET: ")
                    append(if (diagnostic.fcmMilletWhitelisted) "Đạt" else "Chưa thêm")
                    append(" · Ngủ đêm: ")
                    append(if (diagnostic.nightSleepDisabled) "Đã tắt" else "Chưa tắt")
                }
                Text(
                    text = healthLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (diagnostic.fcmDozeWhitelisted && diagnostic.fcmMilletWhitelisted) {
                        liquid.successTint
                    } else MaterialTheme.colorScheme.onSurfaceVariant
                )
                LiquidPrimaryButton(
                    onClick = onFixAllPriority,
                    enabled = !isBusy && priorityCount > 0,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NotificationsActive,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                    Text(
                        text = if (priorityCount > 0) "Tối ưu nhanh $priorityCount app nhắn tin và FCM"
                        else "Chưa phát hiện Zalo, Messenger hoặc Gmail",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                LiquidGlassButton(
                    onClick = onOpenFcmDiagnostics,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kiểm tra kết nối FCM", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        if (apps.size > 4) {
            CompactSearchField(
                query = searchQuery,
                placeholder = "Tìm ứng dụng cần ép chạy nền...",
                onQueryChange = { searchQuery = it }
            )
        }

        if (filteredApps.isNotEmpty()) {
            LiquidGlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    filteredApps.forEachIndexed { idx, app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .padding(start = HyperViTokens.SpaceMd, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.appLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (app.isFixedInSession) {
                                Text(
                                    text = "Đã tối ưu",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = liquid.successTint,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            } else {
                                TextButton(
                                    onClick = { onFixSingle(app) },
                                    enabled = !isBusy
                                ) {
                                    Text("Ép chạy nền")
                                }
                            }
                            IconButton(onClick = { onOpenBattery(app.packageName) }) {
                                Icon(
                                    imageVector = Icons.Outlined.BatteryChargingFull,
                                    contentDescription = "Cài đặt pin không hạn chế cho ${app.appLabel}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(HyperViTokens.IconSize)
                                )
                            }
                        }
                        if (idx < filteredApps.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = HyperViTokens.SpaceMd),
                                color = liquid.dividerColor
                            )
                        }
                    }
                }
            }
        } else if (apps.isNotEmpty()) {
            LiquidGlassCard {
                Text(
                    text = "Không tìm thấy ứng dụng khớp từ khóa",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun RomTweaksSection(
    tweaks: RomTweakState,
    privilegedReady: Boolean,
    isBusy: Boolean,
    onDisableAds: () -> Unit,
    onToggleFastAnim: (Boolean) -> Unit,
    onUnlock120Hz: () -> Unit,
    onSetGboard: () -> Unit,
    onTogglePrivateDns: (Boolean) -> Unit = {},
    onDisableTelemetry: () -> Unit = {},
    onApplyVietnamTime: () -> Unit = {},
    onToggleStatusBarNotifIcons: (Boolean) -> Unit = {},
    onToggleStatusBarNetworkSpeed: (Boolean) -> Unit = {},
    onApplyRecommendedTweaks: () -> Unit = {},
    onRestoreDefaultTweaks: () -> Unit = {}
) {
    val liquid = LocalLiquidPalette.current
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    )

    Column(verticalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)) {
        LiquidGlassCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Text(
                        text = "Tối ưu chuyên sâu ROM nội địa",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidPrimaryButton(
                        onClick = onApplyRecommendedTweaks,
                        enabled = privilegedReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Tối ưu khuyến nghị 1 chạm", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    LiquidGlassButton(
                        onClick = onRestoreDefaultTweaks,
                        enabled = privilegedReady && !isBusy
                    ) {
                        Text("Mặc định", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 1. Disable System Ads
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Block,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tắt quảng cáo hệ thống & MSA",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Ẩn systemAdSolution, Analytics và tắt đề xuất nội địa",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onDisableAds,
                        enabled = privilegedReady && !isBusy
                    ) {
                        Text(if (tweaks.adsDisabled) "Đã tắt" else "Áp dụng")
                    }
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 2. Fast Animations 0.5x
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hoạt ảnh nhanh 0.5x",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tăng độ phản hồi đóng mở ứng dụng HyperOS",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = tweaks.fastAnimationsEnabled,
                        onCheckedChange = onToggleFastAnim,
                        enabled = privilegedReady && !isBusy,
                        colors = switchColors
                    )
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 3. Unlock 120Hz PowerKeeper
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DisplaySettings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Gỡ giới hạn 60Hz PowerKeeper",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Xóa cấu hình bóp khung hình và ưu tiên 120Hz",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onUnlock120Hz,
                        enabled = privilegedReady && !isBusy
                    ) {
                        Text(if (tweaks.powerKeeperUnlocked) "Đã mở" else "Mở khóa")
                    }
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 4. Default Gboard
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Keyboard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Đặt Gboard làm bàn phím mặc định",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Chuyển ngay sang bộ gõ Telex/VNI thay bàn phím Trung Quốc",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onSetGboard,
                        enabled = privilegedReady && !isBusy
                    ) {
                        Text(if (tweaks.gboardSetDefault) "Đã đặt" else "Chuyển")
                    }
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 5. Private DNS AdGuard
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Private DNS chặn quảng cáo (AdGuard)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Dùng dns.adguard-dns.com chặn quảng cáo toàn hệ thống không cần VPN",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = tweaks.privateDnsAdGuardEnabled,
                        onCheckedChange = onTogglePrivateDns,
                        enabled = privilegedReady && !isBusy,
                        colors = switchColors
                    )
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 6. Disable Telemetry & Loggers
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VisibilityOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tắt Telemetry & ghi nhật ký ngầm",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Ẩn miui.daemon, bugreport, miservice và tắt gửi log nền",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onDisableTelemetry,
                        enabled = privilegedReady && !isBusy
                    ) {
                        Text(if (tweaks.telemetryDisabled) "Đã tắt" else "Áp dụng")
                    }
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 7. Vietnam Timezone & 24h clock
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Múi giờ Việt Nam & đồng hồ 24h",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Đặt Asia/Ho_Chi_Minh và định dạng 24 giờ cho ROM nội địa",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onApplyVietnamTime,
                        enabled = privilegedReady && !isBusy
                    ) {
                        Text(if (tweaks.vietnamTimeApplied) "Đã đặt" else "Áp dụng")
                    }
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 8. Status bar notification icons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hiện biểu tượng thông báo thanh trạng thái",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Khắc phục ROM nội địa ẩn icon thông báo cạnh đồng hồ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = tweaks.statusBarNotifIconsEnabled,
                        onCheckedChange = onToggleStatusBarNotifIcons,
                        enabled = privilegedReady && !isBusy,
                        colors = switchColors
                    )
                }

                HorizontalDivider(color = liquid.dividerColor)

                // 9. Status bar real-time network speed
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NetworkCheck,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hiện tốc độ mạng thanh trạng thái",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Hiển thị tốc độ tải KB/s hoặc MB/s thời gian thực",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = tweaks.statusBarNetworkSpeedEnabled,
                        onCheckedChange = onToggleStatusBarNetworkSpeed,
                        enabled = privilegedReady && !isBusy,
                        colors = switchColors
                    )
                }
            }
        }
    }
}
