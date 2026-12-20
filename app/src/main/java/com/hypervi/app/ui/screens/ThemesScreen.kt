package com.hypervi.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypervi.app.HyperViUiState
import com.hypervi.app.data.XiaomiThemeRepository
import com.hypervi.app.engine.StockVietsubThemeBuilder
import com.hypervi.app.model.DeliveredThemeResult
import com.hypervi.app.model.PatchReport
import com.hypervi.app.model.QuickSetupProgress
import com.hypervi.app.model.ShizukuStatus
import com.hypervi.app.model.ThemeRecord
import com.hypervi.app.ui.components.AppleMotion
import com.hypervi.app.ui.components.LiquidGlassButton
import com.hypervi.app.ui.components.LiquidGlassCard
import com.hypervi.app.ui.components.LiquidPrimaryButton
import com.hypervi.app.ui.components.LiquidSurfaceTone
import com.hypervi.app.ui.theme.HyperViTokens
import com.hypervi.app.ui.theme.LocalLiquidPalette

@Composable
fun ThemesScreen(
    state: HyperViUiState,
    onRefresh: () -> Unit,
    onOpenAdbPairing: () -> Unit,
    onOpenDeveloperSettings: () -> Unit = {},
    onRequestShizuku: () -> Unit,
    onRunOneTapSetup: () -> Unit,
    onTranslateActiveTheme: () -> Unit = {},
    onInjectTheme: (ThemeRecord) -> Unit,
    onCloneTheme: (ThemeRecord) -> Unit = {},
    onOpenThemeStore: (ThemeRecord) -> Unit,
    onInstallStockTheme: (Boolean) -> Unit = {},
    onOpenStockThemeStore: () -> Unit = {},
    onExportStockMtz: () -> Unit = {},
    onPatchLatestBak: () -> Unit = {},
    onCreateVietsubBackupAndMtz: () -> Unit = {},
    onRepackLastThemeIntoBackup: () -> Unit = {},
    onCleanupGeneratedBackup: () -> Unit = {},
    onOpenMiuiBackup: () -> Unit = {},
    onPickBakToConvert: () -> Unit,
    onPickMtzToTranslate: () -> Unit = {},
    onTranslateAllChineseThemes: () -> Unit = {},
    onToggleDarkModeXml: (Boolean) -> Unit,
    onToggleAutoLocale: (Boolean) -> Unit,
    onToggleCreateMissingModules: (Boolean) -> Unit,
    onToggleTranslateMaml: (Boolean) -> Unit = {},
    onToggleOnlineTranslate: (Boolean) -> Unit = {},
    onCreateEmulatorSample: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAdvancedOptions by rememberSaveable { mutableStateOf(false) }
    val stockInstalled = state.themes.any { it.localId == StockVietsubThemeBuilder.STOCK_LOCAL_ID }
    val activeTheme = XiaomiThemeRepository.findActiveTheme(state.themes)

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
        item(key = "privilege_status") {
            PrivilegeStatusPanel(
                status = state.shizukuStatus,
                dataRoot = state.resolvedDataRoot,
                osVersionLabel = state.deviceInfo.osVersionLabel,
                currentLocale = state.currentSystemLocale,
                antiResetLocked = state.antiReset.themeStoreRestricted,
                usbSecurityEnabled = state.deviceDiagnostic.usbSecuritySettingsEnabled,
                isScanning = state.isScanning,
                onRefresh = onRefresh,
                onOpenAdbPairing = onOpenAdbPairing,
                onRequestShizuku = onRequestShizuku
            )
        }

        if (state.hasPrivilegedChannel && state.deviceDiagnostic.usbSecuritySettingsEnabled == false) {
            item(key = "xiaomi_usb_security_warning") {
                LiquidGlassCard(tone = LiquidSurfaceTone.ALERT) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        Text(
                            text = "Cần bật thêm Gỡ lỗi USB (Cài đặt bảo mật)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Trên Xiaomi HyperOS, hãy bật công tắc 'Gỡ lỗi USB (Cài đặt bảo mật)' trong Tùy chọn nhà phát triển để cho phép chuyển ngôn ngữ hệ thống, gỡ app rác và sửa thông báo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        LiquidGlassButton(
                            onClick = onOpenDeveloperSettings,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Mở Tùy chọn nhà phát triển", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        state.lastDeliveredTheme?.let { delivered ->
            item(key = "delivered_theme_guide") {
                DeliveredThemeGuideCard(
                    delivered = delivered,
                    busy = state.quickSetup.isRunning || state.isPatchingThemeId != null || state.isPatchingBak || state.isCleaningBackup,
                    isCleaning = state.isCleaningBackup,
                    onOpenBackup = onOpenMiuiBackup,
                    onOpenThemes = onOpenStockThemeStore,
                    onRepackIntoBackup = onRepackLastThemeIntoBackup,
                    onCleanupBackup = onCleanupGeneratedBackup
                )
            }
        }

        item(key = "one_tap_full_vietsub") {
            OneTapFullVietsubPanel(
                connected = state.hasPrivilegedChannel,
                progress = state.quickSetup,
                moduleCount = state.enabledModules.size,
                totalStringCount = state.enabledModules.sumOf { it.stringCount },
                stockInstalled = stockInstalled,
                isInstallingStock = state.isInstallingStockTheme,
                isExportingMtz = state.isExportingStockMtz,
                isPatchingBak = state.isPatchingBak,
                isCleaningBackup = state.isCleaningBackup,
                lastGeneratedBackupDir = state.lastGeneratedBackupDir,
                onRunOneTap = {
                    if (state.hasPrivilegedChannel) onRunOneTapSetup() else onOpenAdbPairing()
                },
                onInstallStock = { onInstallStockTheme(true) },
                onOpenStockStore = onOpenStockThemeStore,
                onExportMtz = onExportStockMtz,
                onCreateVietsubBackupAndMtz = if (onCreateVietsubBackupAndMtz != {}) onCreateVietsubBackupAndMtz else onPatchLatestBak,
                onCleanupGeneratedBackup = onCleanupGeneratedBackup,
                onOpenMiuiBackup = onOpenMiuiBackup
            )
        }

        if (activeTheme != null) {
            item(key = "active_theme_quick_translate") {
                ActiveThemeQuickTranslateCard(
                    theme = activeTheme,
                    isPatching = state.isPatchingThemeId == activeTheme.localId,
                    busy = state.quickSetup.isRunning ||
                        state.isPatchingThemeId != null ||
                        state.isCloningThemeId != null ||
                        state.isInstallingStockTheme ||
                        state.isExportingStockMtz ||
                        state.isPatchingBak ||
                        state.isCleaningBackup ||
                        state.enabledModules.isEmpty(),
                    onTranslate = onTranslateActiveTheme
                )
            }
        }

        item(key = "last_patch_report") {
            AnimatedVisibility(
                visible = state.lastPatchReport != null,
                enter = fadeIn() + expandVertically(AppleMotion.fluidSpring()),
                exit = fadeOut() + shrinkVertically(AppleMotion.fluidSpring())
            ) {
                state.lastPatchReport?.let { report ->
                    PatchSummaryBanner(report = report)
                }
            }
        }

        item(key = "advanced_options_toggle") {
            val liquid = LocalLiquidPalette.current
            LiquidGlassCard(animateSize = true) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedOptions = !showAdvancedOptions },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(HyperViTokens.IconSize)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Tùy chọn nâng cao",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Mặc định đã tối ưu sẵn (${state.activeProfile?.label ?: "HyperOS 2"} · ${state.enabledModules.sumOf { it.stringCount }} chuỗi)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = if (showAdvancedOptions) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = if (showAdvancedOptions) "Thu gọn" else "Mở rộng",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AnimatedVisibility(
                        visible = showAdvancedOptions,
                        enter = fadeIn() + expandVertically(AppleMotion.fluidSpring()),
                        exit = fadeOut() + shrinkVertically(AppleMotion.fluidSpring())
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = HyperViTokens.SpaceSm),
                            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                        ) {
                            HorizontalDivider(color = liquid.dividerColor)
                            WorkbenchOptionsContent(
                                includeDarkModeXml = state.includeDarkModeXml,
                                autoApplyLocale = state.autoApplyVietnameseLocale,
                                createMissingModules = state.createMissingModuleMrcs,
                                translateMaml = state.translateMamlAndMetadata,
                                useOnlineTranslate = state.useOnlineTranslate,
                                currentLocale = state.currentSystemLocale,
                                onToggleDarkModeXml = onToggleDarkModeXml,
                                onToggleAutoLocale = onToggleAutoLocale,
                                onToggleCreateMissingModules = onToggleCreateMissingModules,
                                onToggleTranslateMaml = onToggleTranslateMaml,
                                onToggleOnlineTranslate = onToggleOnlineTranslate
                            )
                        }
                    }
                }
            }
        }

        item(key = "themes_section_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Chủ đề (${state.themes.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)) {
                    TextButton(
                        onClick = onPickMtzToTranslate,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Translate,
                            contentDescription = null,
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                        )
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Dịch .mtz", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = onPickBakToConvert,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = HyperViTokens.SpaceXs)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                        )
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text(".bak→.mtz", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (state.isScanning && state.themes.isEmpty()) {
            item(key = "scanning_state") {
                LiquidGlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceMd)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Đang quét tệp .mrm trong MIUI/theme/.data",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        } else if (state.themes.isEmpty()) {
            item(key = "empty_themes") {
                EmptyThemesPanel(
                    scanError = state.scanError,
                    hasPrivilegedChannel = state.hasPrivilegedChannel,
                    onRefresh = onRefresh,
                    onCreateSample = onCreateEmulatorSample
                )
            }
        } else {
            items(items = state.themes, key = { it.localId }) { theme ->
                ThemeWorkbenchItem(
                    theme = theme,
                    isPatching = state.isPatchingThemeId == theme.localId,
                    isCloning = state.isCloningThemeId == theme.localId,
                    anyPatching = state.isPatchingThemeId != null || state.isCloningThemeId != null || state.quickSetup.isRunning,
                    onInject = { onInjectTheme(theme) },
                    onClone = { onCloneTheme(theme) },
                    onOpenStore = { onOpenThemeStore(theme) }
                )
            }
        }
    }
}

@Composable
private fun OneTapFullVietsubPanel(
    connected: Boolean,
    progress: QuickSetupProgress,
    moduleCount: Int,
    totalStringCount: Int,
    stockInstalled: Boolean,
    isInstallingStock: Boolean,
    isExportingMtz: Boolean,
    isPatchingBak: Boolean = false,
    isCleaningBackup: Boolean = false,
    lastGeneratedBackupDir: String? = null,
    onRunOneTap: () -> Unit,
    onInstallStock: () -> Unit,
    onOpenStockStore: () -> Unit = {},
    onExportMtz: () -> Unit,
    onCreateVietsubBackupAndMtz: () -> Unit = {},
    onRepackLastThemeIntoBackup: () -> Unit = {},
    onCleanupGeneratedBackup: () -> Unit = {},
    onOpenMiuiBackup: () -> Unit = {}
) {
    val liquid = LocalLiquidPalette.current
    val busy = progress.isRunning || isInstallingStock || isExportingMtz || isPatchingBak || isCleaningBackup
    val rawTarget = (progress.currentStep.toFloat() / progress.totalSteps.coerceAtLeast(1)).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = if (progress.isRunning) rawTarget else 0f,
        animationSpec = tween(durationMillis = 320),
        label = "one_tap_progress"
    )
    val stackActions = LocalDensity.current.fontScale >= 1.35f

    LiquidGlassCard(
        tone = if ((progress.completedSummary != null || stockInstalled) && !busy) {
            LiquidSurfaceTone.SUCCESS
        } else {
            LiquidSurfaceTone.NEUTRAL
        },
        animateSize = true,
        showBorderBeam = busy
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Bolt,
                    contentDescription = null,
                    tint = if ((progress.completedSummary != null || stockInstalled) && !busy) {
                        liquid.successTint
                    } else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Việt hóa toàn bộ máy (1 chạm)",
                        style = MaterialTheme.typography.titleMedium,
                        color = if ((progress.completedSummary != null || stockInstalled) && !busy) {
                            liquid.successOnSurface
                        } else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = progress.completedSummary
                            ?: "Tự chuyển Tiếng Việt, cài & sao lưu Chủ đề Việt hóa Gốc ($moduleCount app · $totalStringCount chuỗi, trọng tâm Cài đặt), giữ nguyên chữ ký DRM chủ đề Kho, bật Google & sửa thông báo. Tắt app vẫn giữ nguyên Tiếng Việt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if ((progress.completedSummary != null || stockInstalled) && !busy) {
                            liquid.successOnSurfaceMuted
                        } else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (progress.isRunning) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = progress.stepLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Text(
                        text = "Bước ${progress.currentStep}/${progress.totalSteps}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HyperViTokens.SpaceSm)
                        .clip(RoundedCornerShape(HyperViTokens.SpaceXs)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = liquid.dividerColor
                )
            } else {
                LiquidPrimaryButton(
                    onClick = onRunOneTap,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (connected) "Nhấn 1 lần để Việt hóa toàn bộ" else "Bật kết nối ngay (nhập 6 số)",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            HorizontalDivider(color = liquid.dividerColor)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                )
                Text(
                    text = if (stockInstalled) {
                        "Đã lưu Chủ đề Việt hóa Gốc & sao lưu .mtz"
                    } else {
                        "Chủ đề Việt hóa Gốc (giữ nguyên giao diện gốc HyperOS)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
            }

            if (stockInstalled) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
                ) {
                    Text(
                        text = "Nếu Chủ đề Gốc chưa hiện trong My Themes, bấm Nhập (Import) → chọn Download/HyperVN_Stock_Vietsub.mtz. Nếu bị lỗi không thể kết nối máy chủ, dùng quy trình 3 bước Tạo Backup bên dưới.",
                        style = MaterialTheme.typography.bodySmall,
                        color = liquid.successOnSurfaceMuted
                    )
                    LiquidGlassButton(
                        onClick = onOpenStockStore,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(HyperViTokens.IconSizeSmall))
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Mở Chủ đề của tôi", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            if (stackActions) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidGlassButton(
                        onClick = onInstallStock,
                        enabled = !busy && moduleCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isInstallingStock) {
                            CircularProgressIndicator(modifier = Modifier.size(HyperViTokens.IconSizeSmall), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Đang chèn & lưu...", style = MaterialTheme.typography.labelLarge)
                        } else {
                            Text(
                                text = if (stockInstalled) "Cập nhật & Mở Chủ đề" else "Chèn & Lưu Chủ đề Gốc",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    LiquidGlassButton(
                        onClick = onExportMtz,
                        enabled = !busy && moduleCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(HyperViTokens.IconSizeSmall))
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Xuất .mtz", style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidGlassButton(
                        onClick = onInstallStock,
                        enabled = !busy && moduleCount > 0,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isInstallingStock) {
                            CircularProgressIndicator(modifier = Modifier.size(HyperViTokens.IconSizeSmall), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Đang lưu...", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        } else {
                            Text(
                                text = if (stockInstalled) "Cập nhật & Mở Chủ đề" else "Chèn & Lưu Chủ đề Gốc",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                    LiquidGlassButton(
                        onClick = onExportMtz,
                        enabled = !busy && moduleCount > 0
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(HyperViTokens.IconSizeSmall))
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Xuất .mtz", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }

            HorizontalDivider(color = liquid.dividerColor)

            Text(
                text = "Vượt lỗi không thể kết nối máy chủ: Tạo sao lưu Chủ đề → Tạo Backup Việt hóa + .mtz → Khôi phục bản mới nhất → Xóa backup giữ theme.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (stackActions) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidGlassButton(
                        onClick = onOpenMiuiBackup,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("1. Mở Sao lưu", style = MaterialTheme.typography.labelLarge)
                    }
                    LiquidGlassButton(
                        onClick = onCreateVietsubBackupAndMtz,
                        enabled = !busy && moduleCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isPatchingBak) {
                            CircularProgressIndicator(modifier = Modifier.size(HyperViTokens.IconSizeSmall), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Đang tạo backup...", style = MaterialTheme.typography.labelLarge)
                        } else {
                            Text("2. Tạo Backup + .mtz", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidGlassButton(
                        onClick = onOpenMiuiBackup,
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("1. Mở Sao lưu", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    LiquidGlassButton(
                        onClick = onCreateVietsubBackupAndMtz,
                        enabled = !busy && moduleCount > 0,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isPatchingBak) {
                            CircularProgressIndicator(modifier = Modifier.size(HyperViTokens.IconSizeSmall), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Đang tạo...", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        } else {
                            Text("2. Tạo Backup + .mtz", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
            if (!lastGeneratedBackupDir.isNullOrBlank()) {
                val folderName = lastGeneratedBackupDir.replace('\\', '/').trimEnd('/').substringAfterLast('/')
                Text(
                    text = "Đã tạo bản sao lưu mới: $folderName (file .mtz đã lưu tại Download/HyperVN_Stock_Vietsub.mtz)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LiquidGlassButton(
                    onClick = onCleanupGeneratedBackup,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isCleaningBackup) {
                        CircularProgressIndicator(modifier = Modifier.size(HyperViTokens.IconSizeSmall), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Đang dọn backup...", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    } else {
                        Text("3. Xóa backup tạm & Giữ theme", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveThemeQuickTranslateCard(
    theme: ThemeRecord,
    isPatching: Boolean,
    busy: Boolean,
    onTranslate: () -> Unit
) {
    LiquidGlassCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Chủ đề đang áp dụng",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${theme.title} · ${theme.modules.size} thành phần",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            LiquidGlassButton(
                onClick = onTranslate,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isPatching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(HyperViTokens.IconSizeSmall),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                    Text("Đang dịch chủ đề...", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                } else {
                    Text("Dịch & Đóng gói chủ đề đang dùng", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DeliveredThemeGuideCard(
    delivered: DeliveredThemeResult,
    busy: Boolean,
    isCleaning: Boolean,
    onOpenBackup: () -> Unit,
    onOpenThemes: () -> Unit,
    onRepackIntoBackup: () -> Unit,
    onCleanupBackup: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val stackActions = LocalDensity.current.fontScale >= 1.35f
    val mamlNote = if (delivered.mamlStringsTranslated > 0) " · ${delivered.mamlStringsTranslated} MAML" else ""

    LiquidGlassCard(tone = LiquidSurfaceTone.SUCCESS, animateSize = true) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = liquid.successTint,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sẵn sàng nhập: ${delivered.themeTitle}",
                        style = MaterialTheme.typography.titleSmall,
                        color = liquid.successOnSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "File .mtz: Download/${delivered.mtzFileName} (${delivered.moduleCount} module · ${delivered.totalStrings} chuỗi$mamlNote)",
                        style = MaterialTheme.typography.bodySmall,
                        color = liquid.successOnSurfaceMuted
                    )
                }
            }

            if (delivered.backupFolderName != null) {
                Text(
                    text = "Đã đóng gói vào bản sao lưu mới ${delivered.backupFolderName}. Khôi phục ngược bản này sẽ thấy chủ đề Việt hóa ngay trong Chủ đề của tôi (không lỗi máy chủ).",
                    style = MaterialTheme.typography.bodySmall,
                    color = liquid.successOnSurfaceMuted
                )
                LiquidPrimaryButton(
                    onClick = onOpenBackup,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Mở Sao lưu để Khôi phục ngay", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                if (stackActions) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        LiquidGlassButton(onClick = onOpenThemes, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("Mở Chủ đề của tôi", style = MaterialTheme.typography.labelLarge)
                        }
                        LiquidGlassButton(onClick = onCleanupBackup, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (isCleaning) "Đang dọn..." else "Xóa backup & Giữ theme", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        LiquidGlassButton(onClick = onOpenThemes, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text("Mở Chủ đề", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                        LiquidGlassButton(onClick = onCleanupBackup, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(if (isCleaning) "Đang dọn..." else "Xóa backup & Giữ", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            } else {
                Text(
                    text = "Chưa có bản sao lưu gốc để chèn tự động. Bạn có thể mở Chủ đề → Nhập file trong Download, hoặc tạo 1 bản sao lưu Chủ đề rồi bấm Đóng gói vào Backup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = liquid.successOnSurfaceMuted
                )
                LiquidPrimaryButton(
                    onClick = onOpenThemes,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Mở Chủ đề để Nhập .mtz", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                if (stackActions) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        LiquidGlassButton(onClick = onOpenBackup, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("1. Mở Sao lưu", style = MaterialTheme.typography.labelLarge)
                        }
                        LiquidGlassButton(onClick = onRepackIntoBackup, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("2. Đóng gói vào Backup", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        LiquidGlassButton(onClick = onOpenBackup, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text("1. Mở Sao lưu", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                        LiquidGlassButton(onClick = onRepackIntoBackup, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text("2. Đóng gói Backup", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
private fun PrivilegeStatusPanel(
    status: ShizukuStatus,
    dataRoot: String?,
    osVersionLabel: String?,
    currentLocale: String? = null,
    antiResetLocked: Boolean = false,
    usbSecurityEnabled: Boolean? = null,
    isScanning: Boolean,
    onRefresh: () -> Unit,
    onOpenAdbPairing: () -> Unit,
    onRequestShizuku: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val (title, detail, isPositive) = when (status) {
        ShizukuStatus.EMBEDDED_ADB_READY -> Triple(
            if (osVersionLabel != null) "Đã kết nối · $osVersionLabel" else "Đã kết nối sẵn sàng",
            "Sẵn sàng Việt hóa toàn bộ máy & dọn dẹp an toàn",
            true
        )
        ShizukuStatus.READY -> Triple(
            if (osVersionLabel != null) "Đã kết nối (Shizuku) · $osVersionLabel" else "Đã kết nối (Shizuku)",
            "Sẵn sàng Việt hóa toàn bộ máy & dọn dẹp an toàn",
            true
        )
        ShizukuStatus.LOCAL_FALLBACK -> Triple(
            "Chế độ thử nghiệm cục bộ",
            "Đang đọc thư mục .data giả lập",
            true
        )
        ShizukuStatus.PERMISSION_REQUIRED -> Triple(
            "Chưa cấp quyền thực thi",
            "Nhấn kết nối bên dưới hoặc cấp quyền Shizuku",
            false
        )
        ShizukuStatus.NOT_RUNNING, ShizukuStatus.NOT_INSTALLED -> Triple(
            "Chưa kết nối điện thoại",
            "Chỉ cần bật Gỡ lỗi không dây & nhập 6 số (không cần app ngoài)",
            false
        )
    }

    val contentColor = if (isPositive) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    val statusDotColor = if (isPositive) liquid.successTint else MaterialTheme.colorScheme.error

    LiquidGlassCard(
        tone = if (isPositive) LiquidSurfaceTone.NEUTRAL else LiquidSurfaceTone.ALERT
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentColor
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isPositive) MaterialTheme.colorScheme.onSurfaceVariant else contentColor
                    )
                }
                if (status == ShizukuStatus.NOT_RUNNING || status == ShizukuStatus.NOT_INSTALLED) {
                    TextButton(onClick = onOpenAdbPairing) {
                        Text("Kết nối", style = MaterialTheme.typography.labelLarge)
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isScanning
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Quét lại thiết bị",
                        tint = contentColor,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                }
            }

            if (isPositive && (status == ShizukuStatus.EMBEDDED_ADB_READY || status == ShizukuStatus.READY)) {
                val summaryLine = buildList {
                    if (!currentLocale.isNullOrBlank()) add("Ngôn ngữ: $currentLocale")
                    add(if (antiResetLocked) "Khóa nền Chủ đề: Bật" else "Khóa nền Chủ đề: Tắt")
                    if (usbSecurityEnabled == true) add("Bảo mật ADB: Bật")
                }.joinToString(" · ")
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (status == ShizukuStatus.PERMISSION_REQUIRED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidGlassButton(onClick = onRequestShizuku, modifier = Modifier.weight(1f)) {
                        Text("Dùng Shizuku", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    LiquidGlassButton(onClick = onOpenAdbPairing, modifier = Modifier.weight(1f)) {
                        Text("Nhập 6 số ADB", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkbenchOptionsContent(
    includeDarkModeXml: Boolean,
    autoApplyLocale: Boolean,
    createMissingModules: Boolean,
    translateMaml: Boolean = true,
    useOnlineTranslate: Boolean = true,
    currentLocale: String?,
    onToggleDarkModeXml: (Boolean) -> Unit,
    onToggleAutoLocale: (Boolean) -> Unit,
    onToggleCreateMissingModules: (Boolean) -> Unit,
    onToggleTranslateMaml: (Boolean) -> Unit = {},
    onToggleOnlineTranslate: (Boolean) -> Unit = {}
) {
    val liquid = LocalLiquidPalette.current
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
    ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tự chuyển ngôn ngữ vi-VN",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = currentLocale?.let { "Hiện tại: $it (tự lưu bản cũ để khôi phục)" }
                            ?: "Mặc định đặt system_locales=vi-VN,en-US khi tiêm",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoApplyLocale,
                    onCheckedChange = onToggleAutoLocale,
                    colors = switchColors
                )
            }

            HorizontalDivider(color = liquid.dividerColor)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.DarkMode,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tiêm cả Chế độ tối",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Đồng bộ nightmode/theme_values.xml",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = includeDarkModeXml,
                    onCheckedChange = onToggleDarkModeXml,
                    colors = switchColors
                )
            }

            HorizontalDivider(color = liquid.dividerColor)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tự bổ sung module .mrc còn thiếu",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tạo thêm Cài đặt, SystemUI, Launcher cho chủ đề tối giản",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = createMissingModules,
                    onCheckedChange = onToggleCreateMissingModules,
                    colors = switchColors
                )
            }

            HorizontalDivider(color = liquid.dividerColor)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Dịch sâu MAML khóa/đồng hồ & tên",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Dịch lockstyle, clock_2x4, AOD và tên/mô tả .mrm",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = translateMaml,
                    onCheckedChange = onToggleTranslateMaml,
                    colors = switchColors
                )
            }

            if (translateMaml) {
                HorizontalDivider(color = liquid.dividerColor)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Translate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(HyperViTokens.IconSize)
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tự dịch online chuỗi tiếng Trung mới",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Bổ sung khi chuỗi chưa có trong từ điển offline",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useOnlineTranslate,
                        onCheckedChange = onToggleOnlineTranslate,
                        colors = switchColors
                    )
                }
            }
    }
}

@Composable
private fun PatchSummaryBanner(report: PatchReport) {
    val liquid = LocalLiquidPalette.current
    val createdSuffix = if (report.createdModules > 0) ", tạo mới ${report.createdModules} module" else ""
    val mamlSuffix = if (report.mamlStringsTranslated > 0) ", dịch ${report.mamlStringsTranslated} chuỗi MAML" else ""
    val metaSuffix = if (report.mrmMetadataTranslated) ", đã Việt hóa tên" else ""
    val localeSuffix = if (report.localeApplied) ", đã đặt vi-VN" else ""

    LiquidGlassCard(tone = LiquidSurfaceTone.SUCCESS) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
        ) {
            Text(
                text = "Hoàn tất tiêm cho ${report.themeTitle}",
                style = MaterialTheme.typography.titleSmall,
                color = liquid.successOnSurface
            )
            Text(
                text = "Đã xử lý ${report.patchedModules} tệp .mrc$createdSuffix, thêm ${report.totalStringsInjected} chuỗi$mamlSuffix$metaSuffix$localeSuffix, giữ nguyên ${report.preservedElements} thẻ giao diện gốc",
                style = MaterialTheme.typography.bodySmall,
                color = liquid.successOnSurfaceMuted
            )
            if (report.skippedKeys.isNotEmpty()) {
                Text(
                    text = "Đã bỏ qua ${report.skippedKeys.size} khóa lệch biến định dạng để tránh lỗi giao diện",
                    style = MaterialTheme.typography.labelMedium,
                    color = liquid.successOnSurface
                )
            }
        }
    }
}

@Composable
private fun ThemeWorkbenchItem(
    theme: ThemeRecord,
    isPatching: Boolean,
    isCloning: Boolean = false,
    anyPatching: Boolean,
    onInject: () -> Unit,
    onClone: () -> Unit = {},
    onOpenStore: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    val totalKb = (theme.modules.sumOf { it.sizeBytes } / 1024L).coerceAtLeast(1L)

    LiquidGlassCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (theme.isActiveTheme) "${theme.title} · Đang áp dụng" else theme.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (theme.isActiveTheme) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    val tags = buildList {
                        if (theme.hasChineseText) add("Có tiếng Trung")
                        if (theme.hasMamlModules) add("MAML khóa/đồng hồ")
                    }.joinToString(" · ")
                    Text(
                        text = buildString {
                            append("${theme.modules.size} thành phần · $totalKb KB")
                            if (tags.isNotEmpty()) append(" · $tags")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (theme.hasBackup) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.History,
                        contentDescription = null,
                        tint = liquid.successTint,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Đã sao lưu bản gốc để khôi phục",
                        style = MaterialTheme.typography.bodySmall,
                        color = liquid.successTint
                    )
                }
            }

            val stackActions = LocalDensity.current.fontScale >= 1.35f
            if (stackActions) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidPrimaryButton(
                        onClick = onInject,
                        enabled = !anyPatching,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isPatching) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                            Text("Đang Việt hóa", style = MaterialTheme.typography.labelLarge)
                        } else {
                            Text("Việt hóa", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    LiquidGlassButton(
                        onClick = onClone,
                        enabled = !anyPatching,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text(if (isCloning) "Đang tạo..." else "Lưu bản mới", style = MaterialTheme.typography.labelLarge)
                    }
                    LiquidGlassButton(
                        onClick = onOpenStore,
                        enabled = !anyPatching,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Mở Chủ đề", style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    LiquidPrimaryButton(
                        onClick = onInject,
                        enabled = !anyPatching,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isPatching) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Đang xử lý", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        } else {
                            Text("Dịch & Xuất", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                    LiquidGlassButton(
                        onClick = onClone,
                        enabled = !anyPatching
                    ) {
                        if (isCloning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Bản mới", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    LiquidGlassButton(
                        onClick = onOpenStore,
                        enabled = !anyPatching
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                        Text("Mở", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyThemesPanel(
    scanError: String?,
    hasPrivilegedChannel: Boolean,
    onRefresh: () -> Unit,
    onCreateSample: () -> Unit
) {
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
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(HyperViTokens.IconSize)
                )
                Text(
                    text = "Chưa tìm thấy chủ đề Xiaomi",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = scanError
                    ?: "Trên máy Xiaomi ROM nội địa, hãy tải một chủ đề miễn phí từ Kho Chủ đề rồi kết nối ADB tích hợp. Trên máy ảo AOSP, bạn có thể tạo chủ đề mẫu để kiểm thử bộ trộn XML và khôi phục.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(HyperViTokens.SpaceXs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
            ) {
                LiquidGlassButton(
                    onClick = onRefresh,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Quét lại", style = MaterialTheme.typography.labelLarge)
                }
                if (!hasPrivilegedChannel) {
                    LiquidPrimaryButton(
                        onClick = onCreateSample,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Tạo mẫu kiểm thử", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}
