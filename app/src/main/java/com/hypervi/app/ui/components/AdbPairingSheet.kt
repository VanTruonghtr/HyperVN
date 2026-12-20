package com.hypervi.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypervi.app.model.AdbDiscoveryState
import com.hypervi.app.ui.theme.HyperViTokens
import com.hypervi.app.ui.theme.LocalLiquidPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdbPairingSheet(
    discoveryState: AdbDiscoveryState,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onOpenDeveloperSettings: () -> Unit,
    onOpenWifiSettings: () -> Unit = {},
    onOpenDeviceInfo: () -> Unit = {},
    onPairAndConnect: (pairingCode: String, manualPairingPort: String, manualConnectPort: String) -> Unit,
    onDismiss: () -> Unit
) {
    val liquid = LocalLiquidPalette.current
    var pairingCode by remember { mutableStateOf("") }
    var showManualPorts by remember { mutableStateOf(false) }
    var showDevHelp by remember { mutableStateOf(false) }
    var manualPairingPort by remember { mutableStateOf("") }
    var manualConnectPort by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose { onStopDiscovery() }
    }

    LaunchedEffect(discoveryState.statusDetail) {
        val detail = discoveryState.statusDetail.orEmpty()
        if (detail.contains("thủ công", ignoreCase = true) || detail.contains("Chưa tự dò", ignoreCase = true)) {
            showManualPorts = true
        }
    }

    val cleanCode = pairingCode.filter(Char::isDigit)
    val submitAction = {
        onPairAndConnect(
            cleanCode,
            if (showManualPorts) manualPairingPort else "",
            if (showManualPorts) manualConnectPort else ""
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(
            topStart = HyperViTokens.RadiusSheet,
            topEnd = HyperViTokens.RadiusSheet
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = HyperViTokens.SpaceMd, vertical = HyperViTokens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(HyperViTokens.CardGap)
        ) {
            Text(
                text = "Kết nối điện thoại (30 giây)",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "1. Bật Wi-Fi, chạm 'Mở Gỡ lỗi không dây & Hiện thông báo'.\n2. Bật 'Gỡ lỗi không dây' và 'Gỡ lỗi USB (Cài đặt bảo mật)' → chọn 'Ghép nối bằng mã'.\n3. Kéo thanh thông báo xuống nhập 6 số trực tiếp (không cần thoát hộp thoại), hoặc dùng chia đôi màn hình.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!discoveryState.isWifiConnected) {
                LiquidGlassCard(tone = LiquidSurfaceTone.ALERT) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        Text(
                            text = "Chưa bật Wi-Fi — cần kết nối Wi-Fi để bật Gỡ lỗi không dây.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenWifiSettings) {
                            Text("Mở Wi-Fi", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // Auto-detected network & mDNS status card
            LiquidGlassCard(
                animateSize = true,
                showBorderBeam = discoveryState.isBusy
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
                            imageVector = Icons.Outlined.Wifi,
                            contentDescription = null,
                            tint = if (discoveryState.networkIp != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(HyperViTokens.IconSize)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (discoveryState.networkIp != null) {
                                    "${discoveryState.networkLabel} · ${discoveryState.networkIp}"
                                } else {
                                    discoveryState.networkLabel
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = discoveryState.statusDetail
                                    ?: "Đang tự động quét cổng Gỡ lỗi không dây...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onStartDiscovery,
                            enabled = !discoveryState.isBusy
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Quét lại mạng",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(HyperViTokens.IconSize)
                            )
                        }
                    }

                    if (discoveryState.pairingPort != null || discoveryState.connectPort != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceMd),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            discoveryState.pairingPort?.let { port ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = liquid.successTint,
                                        modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                                    )
                                    Text(
                                        text = "Cổng ghép: $port",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = liquid.successTint
                                    )
                                }
                            }
                            discoveryState.connectPort?.let { port ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceXs)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = liquid.successTint,
                                        modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                                    )
                                    Text(
                                        text = "Cổng ADB: $port",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = liquid.successTint
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Single prominent 6-digit pairing code input
            OutlinedTextField(
                value = pairingCode,
                onValueChange = { pairingCode = it.filter(Char::isDigit).take(6) },
                label = { Text("Mã ghép nối 6 số") },
                placeholder = { Text("Ví dụ: 482910") },
                singleLine = true,
                shape = RoundedCornerShape(HyperViTokens.RadiusControl),
                textStyle = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 6.sp,
                    fontFeatureSettings = "tnum",
                    textAlign = TextAlign.Center
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (!discoveryState.isBusy) submitAction()
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )

            LiquidPrimaryButton(
                onClick = submitAction,
                enabled = !discoveryState.isBusy && (cleanCode.length == 6 || cleanCode.isEmpty()),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (discoveryState.isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(HyperViTokens.IconSizeSmall),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                    Text("Đang kết nối...", style = MaterialTheme.typography.labelLarge)
                } else if (cleanCode.length == 6) {
                    Text("Ghép nối & kết nối ADB", style = MaterialTheme.typography.labelLarge)
                } else {
                    Text("Kết nối nhanh (đã ghép nối)", style = MaterialTheme.typography.labelLarge)
                }
            }

            LiquidGlassButton(
                onClick = onOpenDeveloperSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Outlined.Splitscreen,
                    contentDescription = null,
                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceSm))
                Text("Mở Gỡ lỗi không dây & Hiện thông báo", style = MaterialTheme.typography.labelLarge)
            }

            TextButton(
                onClick = { showDevHelp = !showDevHelp },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = HyperViTokens.SpaceXs)
            ) {
                Icon(
                    imageVector = if (showDevHelp) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                Text(
                    text = "Chưa thấy mục Gỡ lỗi không dây?",
                    style = MaterialTheme.typography.labelMedium
                )
            }

            AnimatedVisibility(
                visible = showDevHelp,
                enter = fadeIn() + expandVertically(AppleMotion.fluidSpring()),
                exit = fadeOut() + shrinkVertically(AppleMotion.fluidSpring())
            ) {
                LiquidGlassCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                    ) {
                        Text(
                            text = "Vào Giới thiệu điện thoại → chạm liên tiếp 7 lần vào dòng 'Phiên bản HyperOS' để bật Tùy chọn nhà phát triển, sau đó quay lại đây nhấn Chia đôi màn.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LiquidGlassButton(
                            onClick = onOpenDeviceInfo,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Mở Giới thiệu điện thoại", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // Hidden optional fallback when router blocks mDNS multicast
            TextButton(
                onClick = { showManualPorts = !showManualPorts },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = HyperViTokens.SpaceXs)
            ) {
                Icon(
                    imageVector = if (showManualPorts) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(HyperViTokens.IconSizeSmall)
                )
                Spacer(modifier = Modifier.width(HyperViTokens.SpaceXs))
                Text(
                    text = "Nhập cổng thủ công (khi mạng chặn tự dò)",
                    style = MaterialTheme.typography.labelMedium
                )
            }

            AnimatedVisibility(
                visible = showManualPorts,
                enter = fadeIn() + expandVertically(AppleMotion.fluidSpring()),
                exit = fadeOut() + shrinkVertically(AppleMotion.fluidSpring())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HyperViTokens.SpaceSm)
                ) {
                    OutlinedTextField(
                        value = manualPairingPort,
                        onValueChange = { manualPairingPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Cổng ghép nối") },
                        placeholder = { Text(discoveryState.pairingPort?.toString() ?: "Tự dò") },
                        singleLine = true,
                        shape = RoundedCornerShape(HyperViTokens.RadiusControl),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = manualConnectPort,
                        onValueChange = { manualConnectPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Cổng ADB") },
                        placeholder = { Text(discoveryState.connectPort?.toString() ?: "5555") },
                        singleLine = true,
                        shape = RoundedCornerShape(HyperViTokens.RadiusControl),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(HyperViTokens.SpaceMd))
        }
    }
}
