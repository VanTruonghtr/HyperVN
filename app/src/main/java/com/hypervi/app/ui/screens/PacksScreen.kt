package com.hypervi.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypervi.app.HyperViUiState
import com.hypervi.app.data.OtaPackUpdater
import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.ui.components.LiquidGlassButton
import com.hypervi.app.ui.components.LiquidGlassCard
import com.hypervi.app.ui.components.LiquidSegmentedControl
import com.hypervi.app.ui.theme.HyperViTokens
import com.hypervi.app.ui.theme.LocalLiquidPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PacksScreen(
    state: HyperViUiState,
    onSelectProfile: (String) -> Unit,
    onToggleModule: (String) -> Unit,
    onSelectAllModules: () -> Unit = {},
    onSelectCoreModules: () -> Unit = {},
    onImportCustomPack: () -> Unit,
    onDownloadOtaPack: (String, String) -> Unit,
    onClearCustomPacks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val liquid = LocalLiquidPalette.current
    var inspectingModule by remember { mutableStateOf<LocalizationModulePack?>(null) }
    var moduleSearchQuery by remember { mutableStateOf("") }
    var showOtaDialog by remember { mutableStateOf(false) }
    var otaUrl by remember { mutableStateOf(OtaPackUpdater.DEFAULT_OTA_PACK_URL) }
    var otaSha256 by remember { mutableStateOf("") }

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
        item(key = "profile_selector") {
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
                            text = "Phiên bản HyperOS mục tiêu",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (state.packVersion.isNotEmpty()) {
                            Text(
                                text = "v${state.packVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (state.profiles.isNotEmpty()) {
                        val selectedIdx = state.profiles
                            .indexOfFirst { it.id == state.selectedProfileId }
                            .coerceAtLeast(0)
                        LiquidSegmentedControl(
                            options = state.profiles.map { it.label },
                            selectedIndex = selectedIdx,
                            onSelect = { idx ->
                                state.profiles.getOrNull(idx)?.let { onSelectProfile(it.id) }
                            }
                        )
                    }

                    state.activeProfile?.let { profile ->
                        Text(
                            text = profile.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "uiVersion=${profile.uiVersion}  adapter=${profile.adapterVersion}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = liquid.dividerColor)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        LiquidGlassButton(
                            onClick = onImportCustomPack,
                            enabled = !state.isDownloadingOtaPack,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.UploadFile,
                                contentDescription = null,
                                modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                            )
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Nhập .xml/.zip", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                        LiquidGlassButton(
                            onClick = { showOtaDialog = true },
                            enabled = !state.isDownloadingOtaPack,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.isDownloadingOtaPack) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(HyperViTokens.IconSizeSmall),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                                )
                            }
                            Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                            Text("Tải OTA", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                        if (state.customPackOverlayCount > 0) {
                            LiquidGlassButton(onClick = onClearCustomPacks) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Xóa gói ngoài",
                                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "modules_header") {
            val enabledCount = state.enabledModules.size
            val totalStrings = state.enabledModules.sumOf { it.stringCount }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Module áp dụng",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "$enabledCount/${state.activeModules.size} module · $totalStrings chuỗi",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)) {
                    TextButton(
                        onClick = onSelectAllModules,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = 0.dp)
                    ) {
                        Text("Bật hết", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = onSelectCoreModules,
                        contentPadding = PaddingValues(horizontal = HyperViTokens.SpaceSm, vertical = 0.dp)
                    ) {
                        Text("Chỉ lõi hệ thống", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        item(key = "modules_list_surface") {
            LiquidGlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.activeModules.forEachIndexed { index, module ->
                        val enabled = module.packageName !in state.disabledModulePackages
                        ModulePackRow(
                            module = module,
                            enabled = enabled,
                            onToggle = { onToggleModule(module.packageName) },
                            onInspect = { inspectingModule = module }
                        )
                        if (index < state.activeModules.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 60.dp, end = HyperViTokens.SpaceMd),
                                color = liquid.dividerColor
                            )
                        }
                    }
                }
            }
        }
    }

    if (showOtaDialog) {
        AlertDialog(
            onDismissRequest = { showOtaDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(HyperViTokens.RadiusCard),
            title = {
                Text("Tải gói ngôn ngữ OTA", style = MaterialTheme.typography.titleLarge)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)) {
                    Text(
                        text = "Nhập đường dẫn HTTPS trỏ tới tệp .xml hoặc .zip gói Việt hóa HyperOS. Có thể kèm mã SHA-256 để xác minh toàn vẹn.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = otaUrl,
                        onValueChange = { otaUrl = it },
                        label = { Text("URL gói (.xml / .zip)") },
                        placeholder = { Text("https://.../hyperos-vi.zip") },
                        singleLine = true,
                        shape = RoundedCornerShape(HyperViTokens.RadiusControl),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = otaSha256,
                        onValueChange = { otaSha256 = it.trim() },
                        label = { Text("Mã SHA-256 (tùy chọn)") },
                        placeholder = { Text("Để trống nếu không yêu cầu") },
                        singleLine = true,
                        shape = RoundedCornerShape(HyperViTokens.RadiusControl),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = otaUrl.trim().startsWith("https://", ignoreCase = true),
                    onClick = {
                        val urlCopy = otaUrl.trim()
                        val hashCopy = otaSha256.trim()
                        showOtaDialog = false
                        onDownloadOtaPack(urlCopy, hashCopy)
                    }
                ) {
                    Text("Tải & nạp")
                }
            },
            dismissButton = {
                TextButton(onClick = { showOtaDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    inspectingModule?.let { module ->
        val filteredEntries = remember(module, moduleSearchQuery) {
            val q = moduleSearchQuery.trim().lowercase()
            if (q.isEmpty()) module.entries
            else module.entries.filter {
                it.value.lowercase().contains(q) || it.name.lowercase().contains(q)
            }
        }
        ModalBottomSheet(
            onDismissRequest = {
                inspectingModule = null
                moduleSearchQuery = ""
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(
                topStart = HyperViTokens.RadiusSheet,
                topEnd = HyperViTokens.RadiusSheet
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HyperViTokens.SpaceMd)
            ) {
                Text(
                    text = module.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${module.packageName} · ${filteredEntries.size}/${module.stringCount} chuỗi",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(HyperViTokens.SpaceSm))
                OutlinedTextField(
                    value = moduleSearchQuery,
                    onValueChange = { moduleSearchQuery = it },
                    placeholder = { Text("Tìm chuỗi tiếng Việt hoặc khóa XML", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                        )
                    },
                    trailingIcon = {
                        if (moduleSearchQuery.isNotEmpty()) {
                            IconButton(onClick = { moduleSearchQuery = "" }) {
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
                Spacer(modifier = Modifier.height(HyperViTokens.SpaceSm))
                HorizontalDivider(color = liquid.dividerColor)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                    contentPadding = PaddingValues(vertical = HyperViTokens.SpaceSm),
                    verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    if (filteredEntries.isEmpty()) {
                        item(key = "empty_search_entries") {
                            Text(
                                text = "Không tìm thấy chuỗi khớp từ khóa",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = HyperViTokens.SpaceMd)
                            )
                        }
                    } else {
                        items(items = filteredEntries, key = { it.name }) { entry ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = entry.value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(HyperViTokens.SpaceMd))
            }
        }
    }
}

@Composable
private fun ModulePackRow(
    module: LocalizationModulePack,
    enabled: Boolean,
    onToggle: () -> Unit,
    onInspect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onInspect)
            .padding(start = 8.dp, end = HyperViTokens.SpaceMd, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = enabled,
            onCheckedChange = { onToggle() }
        )
        Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = module.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = module.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
        Text(
            text = "${module.stringCount}",
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
