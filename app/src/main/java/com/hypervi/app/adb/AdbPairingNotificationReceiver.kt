package com.hypervi.app.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.hypervi.app.data.AppPreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles the 6-digit pairing code (and optional manual port) submitted straight from
 * the notification RemoteInput, as well as the notification "Hủy" dismiss action.
 */
class AdbPairingNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AdbPairingNotificationHelper.ACTION_DISMISS_PAIRING) {
            AdbPairingNotificationHelper.dismiss(context)
            runCatching { EmbeddedAdbManager.getInstance(context.applicationContext).stopMdnsDiscovery() }
            return
        }

        val rawInput = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(AdbPairingNotificationHelper.KEY_PAIRING_CODE)
            ?.toString()
            .orEmpty()
        val (cleanCode, manualPort) = parseNotificationPairingInput(rawInput)

        if (cleanCode.length != 6) {
            AdbPairingNotificationHelper.showPairingResult(
                context = context,
                success = false,
                message = "Vui lòng nhập đúng 6 chữ số mã ghép nối (có thể kèm cổng, ví dụ: 482910 38412)."
            )
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Stay strictly under Android's 10s BroadcastReceiver.goAsync() hard deadline
                val completed = withTimeoutOrNull(8_500L) {
                    val adb = EmbeddedAdbManager.getInstance(appContext)
                    var pairHost = AdbPairingNotificationHelper.lastPairingHost ?: adb.getActiveNetworkInfo().ipAddress
                    var pairPort = manualPort ?: AdbPairingNotificationHelper.lastPairingPort

                    if (pairPort == null) {
                        val discovered = adb.discoverPairingEndpoint(2_500L)
                        if (discovered != null) {
                            pairHost = discovered.first
                            pairPort = discovered.second
                            AdbPairingNotificationHelper.updateDiscoveredPairing(pairHost, pairPort)
                        }
                    }

                    if (pairPort == null) {
                        AdbPairingNotificationHelper.showPairingResult(
                            context = appContext,
                            success = false,
                            message = "Chưa tự dò được cổng ghép nối. Hãy nhập 'mã6số cổng' (ví dụ 482910 38412) hoặc mở lại HyperVN."
                        )
                        return@withTimeoutOrNull true
                    }

                    val pairRes = adb.pairWireless(pairPort, cleanCode, pairHost)
                    if (pairRes.isFailure) {
                        val errMsg = pairRes.exceptionOrNull()?.message ?: "Ghép nối thất bại"
                        AdbPairingNotificationHelper.showPairingResult(
                            context = appContext,
                            success = false,
                            message = errMsg
                        )
                        return@withTimeoutOrNull true
                    }

                    var connectHost = AdbPairingNotificationHelper.lastConnectHost ?: adb.getActiveNetworkInfo().ipAddress
                    var connectPort = AdbPairingNotificationHelper.lastConnectPort
                    if (connectPort == null) {
                        delay(250L)
                        val discoveredConnect = adb.discoverConnectEndpoint(2_200L)
                        if (discoveredConnect != null) {
                            connectHost = discoveredConnect.first
                            connectPort = discoveredConnect.second
                            AdbPairingNotificationHelper.updateDiscoveredConnect(connectHost, connectPort)
                        }
                    }

                    val connRes = adb.connectWireless(connectPort, connectHost)
                    if (connRes.isSuccess) {
                        AppPreferencesStore(appContext).markAdbPaired(connectPort ?: adb.getLastConnectedPort())
                        adb.stopMdnsDiscovery()
                        AdbPairingNotificationHelper.showPairingResult(
                            context = appContext,
                            success = true,
                            message = "Chạm để quay lại HyperVN và bắt đầu sử dụng."
                        )
                    } else {
                        // Pairing succeeded even if auto-connect port discovery took too long; mark paired so app auto-connects on resume
                        AppPreferencesStore(appContext).markAdbPaired(connectPort)
                        adb.stopMdnsDiscovery()
                        AdbPairingNotificationHelper.showPairingResult(
                            context = appContext,
                            success = true,
                            message = "Đã ghép nối xong. Chạm mở lại HyperVN để tự kết nối."
                        )
                    }
                    true
                }
                if (completed == null) {
                    AdbPairingNotificationHelper.showPairingResult(
                        context = appContext,
                        success = false,
                        message = "Quá thời gian phản hồi mạng. Hãy mở lại HyperVN và bấm Kết nối nhanh."
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        /**
         * Parses notification RemoteInput supporting:
         * - "482910" -> ("482910", null)
         * - "482910 38412" -> ("482910", 38412)
         * - "38412:482910" -> ("482910", 38412)
         */
        fun parseNotificationPairingInput(raw: String): Pair<String, Int?> {
            val tokens = Regex("\\d+").findAll(raw).map { it.value }.toList()
            if (tokens.size == 1 && tokens[0].length == 6) {
                return tokens[0] to null
            }
            if (tokens.size >= 2) {
                val codeIdx = tokens.indexOfFirst { it.length == 6 }
                if (codeIdx >= 0) {
                    val code = tokens[codeIdx]
                    val port = tokens
                        .filterIndexed { i, _ -> i != codeIdx }
                        .firstOrNull { it.length in 4..5 && (it.toIntOrNull() ?: 0) in 1024..65535 }
                        ?.toIntOrNull()
                    return code to port
                }
            }
            val digitsOnly = raw.filter(Char::isDigit)
            return if (digitsOnly.length == 6) digitsOnly to null else "" to null
        }
    }
}
