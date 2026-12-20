package com.hypervi.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypervi.app.BuildConfig
import com.hypervi.app.HyperViUiState
import com.hypervi.app.model.ActionLogEntry
import com.hypervi.app.model.AppIconStyle
import com.hypervi.app.model.AppThemeMode
import com.hypervi.app.model.AppUpdateUiState
import com.hypervi.app.model.BackupRecord
import com.hypervi.app.model.DeviceDiagnosticSnapshot
import com.hypervi.app.model.LogSeverity
import com.hypervi.app.protect.AntiResetController
import com.hypervi.app.ui.components.AppleMotion
import com.hypervi.app.ui.components.LiquidGlassButton
import com.hypervi.app.ui.components.LiquidGlassCard
import com.hypervi.app.ui.components.LiquidHoldConfirmButton
import com.hypervi.app.ui.components.LiquidPrimaryButton
import com.hypervi.app.ui.components.LiquidSegmentedControl
import com.hypervi.app.ui.theme.HyperViTokens
import com.hypervi.app.ui.theme.LocalLiquidPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SafetyScreen(
    state: HyperViUiState,
    onRestoreBackup: (BackupRecord) -> Unit,
    onApplyLocaleVi: () -> Unit,
    onApplyLocaleEn: () -> Unit = {},
    onApplyPerAppLocaleVi: () -> Unit = {},
    onRestorePreviousLocale: () -> Unit,
    onToggleAntiResetLock: (Boolean) -> Unit,
    onToggleGuardService: (Boolean) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectIconStyle: (AppIconStyle) -> Unit,
    onCopyDiagnosticReport: () -> Unit = {},
    onShareDiagnosticReport: () -> Unit = {},
    onCheckAppUpdate: () -> Unit = {},
    onOpenUpdateUrl: (String) -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onOpenCitHardwareTest: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val liquid = LocalLiquidPalette.current
    var showCommandPreview by remember { mutableStateOf(false) }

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
        item(key = "anti_reset_panel") {
            AntiResetPanel(
                privilegedReady = state.hasPrivilegedChannel,
                restricted = state.antiReset.themeStoreRestricted,
                guardRunning = state.antiReset.guardServiceRunning,
                blockedCount = state.antiReset.blockedChecksCount,
                showCommandPreview = showCommandPreview,
                onTogglePreview = { showCommandPreview = !showCommandPreview },
                onToggleRestricted = onToggleAntiResetLock,
                onToggleGuardService = onToggleGuardService
            )
        }

        item(key = "device_diagnostics_panel") {
            DeviceDiagnosticsPanel(
                diagnostic = state.deviceDiagnostic,
                privilegedReady = state.hasPrivilegedChannel,
                isScanning = state.isScanning,
                onRefresh = onRefreshDiagnostics,
                onOpenCit = onOpenCitHardwareTest
            )
        }

        item(key = "appearance_and_icon_panel") {
            AppearanceAndIconPanel(
                themeMode = state.appThemeMode,
                iconStyle = state.appIconStyle,
                onSelectThemeMode = onSelectThemeMode,
                onSelectIconStyle = onSelectIconStyle
            )
        }

        item(key = "locale_restore_panel") {
            LocaleRecoveryPanel(
                privilegedReady = state.hasPrivilegedChannel,
                isBusy = state.isRunningToolAction,
                currentLocale = state.currentSystemLocale,
                previousLocale = state.savedPreviousLocale,
                perAppLocaleCount = state.romTweaks.perAppLocaleCount,
                onApplyVi = onApplyLocaleVi,
                onApplyEn = onApplyLocaleEn,
                onApplyPerAppVi = onApplyPerAppLocaleVi,
                onRestorePrevious = onRestorePreviousLocale
            )
        }

        item(key = "backups_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Bản sao lưu gốc (.mrc & .mrm)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${state.backups.size} bản",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (state.backups.isEmpty()) {
            item(key = "empty_backups") {
                LiquidGlassCard {
                    Text(
                        text = "Chưa có bản sao lưu nào. Trước mỗi lần tiêm tiếng Việt, HyperVN luôn tự động sao lưu tệp .mrc và .mrm gốc kèm mã SHA-256 tại đây.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(items = state.backups, key = { it.themeId }) { backup ->
                BackupItemCard(
                    backup = backup,
                    onRestore = { onRestoreBackup(backup) }
                )
            }
        }

        item(key = "logs_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Nhật ký thao tác (${state.logs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)) {
                    TextButton(
                        onClick = onCopyDiagnosticReport,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                        )
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Sao chép", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = onShareDiagnosticReport,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                        )
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Chia sẻ", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (state.logs.isNotEmpty()) {
            item(key = "logs_surface") {
                LiquidGlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        state.logs.forEachIndexed { index, entry ->
                            LogRow(entry = entry)
                            if (index < state.logs.lastIndex) {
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

        item(key = "app_update_panel") {
            AppUpdatePanel(
                updateState = state.appUpdate,
                onCheck = onCheckAppUpdate,
                onOpenRelease = onOpenUpdateUrl
            )
        }

        item(key = "app_signature_footer") {
            Text(
                text = "HyperVN v${BuildConfig.VERSION_NAME} — Ký tên bởi htr",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = HyperViTokens.SpaceXs, vertical = HyperViTokens.SpaceXs)
            )
        }
    }
}

@Composable
private fun DeviceDiagnosticsPanel(
    diagnostic: DeviceDiagnosticSnapshot,
    privilegedReady: Boolean,
    isScanning: Boolean,
    onRefresh: () -> Unit,
    onOpenCit: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val deviceLine = buildString {
        append(diagnostic.modelName ?: "Chưa đọc tên máy")
        diagnostic.hyperOsVersion?.let { append(" · $it") }
        diagnostic.androidRelease?.let { append(" · Android $it") }
    }
    val batteryLine = if (diagnostic.batteryLevel != null) {
        buildString {
            append("${diagnostic.batteryLevel}%")
            diagnostic.batteryTempC?.let { append(" · ${String.format(Locale.US, "%.1f", it)}°C") }
            diagnostic.batteryHealth?.let { append(" · $it") }
        }
    } else {
        "Chưa có dữ liệu"
    }
    val ramLine = if (diagnostic.ramUsedMb != null && diagnostic.ramTotalMb != null) {
        "${String.format(Locale.US, "%.1f", diagnostic.ramUsedMb / 1024f)} / ${String.format(Locale.US, "%.1f", diagnostic.ramTotalMb / 1024f)} GB"
    } else {
        "Chưa có dữ liệu"
    }
    val storageLine = if (diagnostic.storageFreeGb != null && diagnostic.storageTotalGb != null) {
        "Trống ${String.format(Locale.US, "%.1f", diagnostic.storageFreeGb)} / ${String.format(Locale.US, "%.0f", diagnostic.storageTotalGb)} GB"
    } else {
        "Chưa có dữ liệu"
    }
    val fcmLine = buildString {
        append("Doze: ")
        append(if (diagnostic.fcmDozeWhitelisted) "Đạt" else "Chưa")
        append(" · MILLET: ")
        append(if (diagnostic.fcmMilletWhitelisted) "Đạt" else "Chưa")
        append(" · Thư mục Theme: ")
        append(if (diagnostic.themeDataWritable) "Sẵn sàng" else "Chưa thấy")
        diagnostic.usbSecuritySettingsEnabled?.let { enabled ->
            append(" · Bảo mật ADB: ")
            append(if (enabled) "Bật" else "Tắt")
        }
    }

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
                    imageVector = Icons.Outlined.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = "Chẩn đoán thiết bị & HyperOS",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)) {
                DiagnosticMetricRow(label = "Thiết bị", value = deviceLine)
                DiagnosticMetricRow(label = "Pin", value = batteryLine)
                DiagnosticMetricRow(label = "RAM", value = ramLine)
                DiagnosticMetricRow(label = "Bộ nhớ", value = storageLine)
            }

            HorizontalDivider(color = liquid.dividerColor)

            Text(
                text = fcmLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                LiquidGlassButton(
                    onClick = onRefresh,
                    enabled = privilegedReady && !isScanning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isScanning) "Đang quét..." else "Quét lại", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                LiquidGlassButton(
                    onClick = onOpenCit,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Test phần cứng", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AppearanceAndIconPanel(
    themeMode: AppThemeMode,
    iconStyle: AppIconStyle,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectIconStyle: (AppIconStyle) -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val themeModes = AppThemeMode.entries
    val iconStyles = AppIconStyle.entries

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
                    imageVector = Icons.Outlined.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = "Giao diện & Biểu tượng HyperOS 4",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = "Chế độ hiển thị Liquid Glass",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LiquidSegmentedControl(
                options = themeModes.map { it.label },
                selectedIndex = themeModes.indexOf(themeMode).coerceAtLeast(0),
                onSelect = { idx -> themeModes.getOrNull(idx)?.let(onSelectThemeMode) }
            )

            HorizontalDivider(color = liquid.dividerColor)

            Text(
                text = "Biểu tượng ứng dụng trên màn hình chính",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LiquidSegmentedControl(
                options = iconStyles.map { it.label },
                selectedIndex = iconStyles.indexOf(iconStyle).coerceAtLeast(0),
                onSelect = { idx -> iconStyles.getOrNull(idx)?.let(onSelectIconStyle) }
            )
        }
    }
}

@Composable
private fun LocaleRecoveryPanel(
    privilegedReady: Boolean,
    isBusy: Boolean = false,
    currentLocale: String?,
    previousLocale: String?,
    perAppLocaleCount: Int = 0,
    onApplyVi: () -> Unit,
    onApplyEn: () -> Unit = {},
    onApplyPerAppVi: () -> Unit = {},
    onRestorePrevious: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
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
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = "Ngôn ngữ & Vùng (system_locales)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = buildString {
                    append("Hiện tại: ")
                    append(currentLocale ?: "chưa đọc được")
                    if (previousLocale != null) {
                        append(" | Đã lưu gốc: ")
                        append(previousLocale)
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                LiquidGlassButton(
                    onClick = onApplyVi,
                    enabled = privilegedReady && !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Đặt vi-VN", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                LiquidGlassButton(
                    onClick = onApplyEn,
                    enabled = privilegedReady && !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Đặt en-US", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                LiquidGlassButton(
                    onClick = onRestorePrevious,
                    enabled = privilegedReady && !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Khôi phục", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
            HorizontalDivider(color = liquid.dividerColor)
            Text(
                text = if (perAppLocaleCount > 0) {
                    "Đã ép vi-VN cho $perAppLocaleCount ứng dụng (Google, Chrome, Zalo, Cài đặt...)."
                } else {
                    "Chạy cmd locale set-app-locales vi-VN cho Google, Chrome, Zalo, Cài đặt... (Android 13+)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LiquidGlassButton(
                onClick = onApplyPerAppVi,
                enabled = privilegedReady && !isBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Ép tiếng Việt cho từng ứng dụng", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
private fun AntiResetPanel(
    privilegedReady: Boolean,
    restricted: Boolean,
    guardRunning: Boolean,
    blockedCount: Long,
    showCommandPreview: Boolean,
    onTogglePreview: () -> Unit,
    onToggleRestricted: (Boolean) -> Unit,
    onToggleGuardService: (Boolean) -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    )

    LiquidGlassCard(animateSize = true) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = "Chống đặt lại chủ đề",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hạn chế nền Theme Store",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (privilegedReady) {
                            "Khóa AppOps và Standby cho com.android.thememanager sau khi áp dụng"
                        } else {
                            "Yêu cầu ADB tích hợp hoặc Shizuku để thực thi lệnh appops"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = restricted,
                    onCheckedChange = onToggleRestricted,
                    enabled = privilegedReady,
                    colors = switchColors
                )
            }

            HorizontalDivider(color = liquid.dividerColor)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Dịch vụ giám sát tín hiệu trial",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Đã ghi nhận $blockedCount tín hiệu kiểm tra (tự chạy lại sau khởi động)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = guardRunning,
                    onCheckedChange = onToggleGuardService,
                    colors = switchColors
                )
            }

            TextButton(
                onClick = onTogglePreview,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = HyperViTokens.SpaceXs)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Terminal,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                Text(if (showCommandPreview) "Ẩn lệnh thực thi" else "Xem lệnh shell sẽ chạy")
            }

            AnimatedVisibility(
                visible = showCommandPreview,
                enter = fadeIn() + expandVertically(AppleMotion.fluidSpring()),
                exit = fadeOut() + shrinkVertically(AppleMotion.fluidSpring())
            ) {
                val commands = if (restricted) AntiResetController.UNLOCK_COMMANDS else AntiResetController.LOCK_COMMANDS
                Text(
                    text = commands.joinToString("\n"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(HyperViTokens.RadiusControl))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f))
                        .padding(HyperViTokens.SpaceSm)
                )
            }
        }
    }
}

@Composable
private fun BackupItemCard(
    backup: BackupRecord,
    onRestore: () -> Unit
) {
    val kb = (backup.totalBytes / 1024L).coerceAtLeast(1L)
    val timeText = remember(backup.createdAtMillis) {
        SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()).format(Date(backup.createdAtMillis))
    }
    val extraNote = if (backup.createdPaths.isNotEmpty()) ", +${backup.createdPaths.size} module phụ" else ""

    val isCreatedThemeOnly = backup.fileCount == 0 && backup.createdPaths.isNotEmpty()
    val subtitleText = if (isCreatedThemeOnly) {
        "Chủ đề Việt hóa tạo mới (${backup.createdPaths.size} tệp), tạo lúc $timeText"
    } else {
        "${backup.fileCount} tệp gốc$extraNote, ${kb} KB, lưu lúc $timeText"
    }

    LiquidGlassCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = backup.themeTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LiquidHoldConfirmButton(
                label = if (isCreatedThemeOnly) "Giữ để gỡ chủ đề tạo mới" else "Giữ để khôi phục bản gốc",
                holdingLabel = if (isCreatedThemeOnly) "Tiếp tục giữ để gỡ..." else "Tiếp tục giữ để khôi phục...",
                leadingIcon = Icons.Outlined.Restore,
                isDestructive = true,
                onConfirm = onRestore
            )
        }
    }
}

@Composable
private fun LogRow(entry: ActionLogEntry) {
    val liquid = LocalLiquidPalette.current
    val timeText = remember(entry.timestampMillis) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMillis))
    }
    val accent = when (entry.severity) {
        LogSeverity.SUCCESS -> liquid.successTint
        LogSeverity.ERROR -> MaterialTheme.colorScheme.error
        LogSeverity.WARNING -> MaterialTheme.colorScheme.primary
        LogSeverity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HyperViTokens.SpaceMd, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = entry.category,
                style = MaterialTheme.typography.labelMedium,
                color = accent
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = entry.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        entry.command?.let { cmd ->
            Text(
                text = "$ $cmd",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AppUpdatePanel(
    updateState: AppUpdateUiState,
    onCheck: () -> Unit,
    onOpenRelease: (String) -> Unit
) {
    LiquidGlassCard(animateSize = true) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = "Cập nhật ứng dụng HyperVN",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = updateState.statusMessage
                    ?: "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} (bản dựng ${BuildConfig.VERSION_CODE}).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                LiquidGlassButton(
                    onClick = onCheck,
                    enabled = !updateState.isChecking,
                    modifier = Modifier.weight(1f)
                ) {
                    if (updateState.isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Đang kiểm tra", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    } else {
                        Text("Kiểm tra bản mới", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
                if (updateState.hasUpdate && updateState.releaseUrl != null) {
                    LiquidPrimaryButton(
                        onClick = { onOpenRelease(updateState.releaseUrl) }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                        )
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Tải v${updateState.latestVersion}", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}
