package com.hypervi.app.tools

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import com.hypervi.app.adb.EmbeddedAdbManager
import com.hypervi.app.model.DeviceDiagnosticSnapshot
import com.hypervi.app.model.RomTweakState
import com.hypervi.app.shizuku.FileAccessBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Curated, safe UID 2000 shell optimizations for Xiaomi HyperOS China ROM devices:
 * - Disable MIUI System Ads (MSA / Analytics / personalized recommendations)
 * - Speed up system animations (0.5x Apple-snappy feel) or restore 1.0x
 * - Unlock 120Hz / clear PowerKeeper frame-rate throttle
 * - Set Gboard as default Vietnamese keyboard
 */
class HyperOsTweaksEngine(private val bridge: FileAccessBridge) {

    data class TweakReport(
        val successCount: Int,
        val totalCommands: Int,
        val summary: String,
        val outputs: List<Pair<String, String>>
    ) {
        val ok: Boolean get() = successCount > 0
    }

    companion object {
        val DISABLE_ADS_COMMANDS = listOf(
            "pm disable-user --user 0 com.miui.systemAdSolution",
            "pm disable-user --user 0 com.miui.analytics",
            "pm disable-user --user 0 com.miui.msa.global",
            "settings put global personalized_ad_enabled 0",
            "settings put secure miui_recommend_switch 0"
        )

        val FAST_ANIMATION_COMMANDS = listOf(
            "settings put global window_animation_scale 0.5",
            "settings put global transition_animation_scale 0.5",
            "settings put global animator_duration_scale 0.5"
        )

        val DEFAULT_ANIMATION_COMMANDS = listOf(
            "settings put global window_animation_scale 1.0",
            "settings put global transition_animation_scale 1.0",
            "settings put global animator_duration_scale 1.0"
        )

        val UNLOCK_120HZ_COMMANDS = listOf(
            "pm clear com.miui.powerkeeper",
            "settings put system user_refresh_rate 120",
            "settings put system min_refresh_rate 120",
            "settings put system peak_refresh_rate 120",
            "settings put secure miui_refresh_rate 120"
        )

        val SET_GBOARD_COMMANDS = listOf(
            "ime enable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME",
            "ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
        )

        const val ADGUARD_DNS_HOST = "dns.adguard-dns.com"

        val ENABLE_ADGUARD_DNS_COMMANDS = listOf(
            "settings put global private_dns_mode hostname",
            "settings put global private_dns_specifier $ADGUARD_DNS_HOST"
        )

        val DISABLE_ADGUARD_DNS_COMMANDS = listOf(
            "settings put global private_dns_mode opportunistic",
            "settings delete global private_dns_specifier"
        )

        // Safe telemetry/logger cleanup only (never disables com.xiaomi.joyose)
        val DISABLE_TELEMETRY_COMMANDS = listOf(
            "pm disable-user --user 0 com.miui.daemon",
            "pm disable-user --user 0 com.miui.bugreport",
            "pm disable-user --user 0 com.miui.miservice",
            "settings put secure upload_log_pref 0",
            "settings put secure send_action_app_error 0"
        )

        val VIETNAM_TIME_COMMANDS = listOf(
            "settings put system time_12_24 24",
            "settings put global auto_time 1",
            "settings put global auto_time_zone 1",
            "cmd alarm set-timezone Asia/Ho_Chi_Minh"
        )

        val ENABLE_STATUSBAR_NOTIF_ICONS = listOf(
            "settings put system status_bar_show_notification_icon 1"
        )

        val DISABLE_STATUSBAR_NOTIF_ICONS = listOf(
            "settings put system status_bar_show_notification_icon 0"
        )

        val ENABLE_NETWORK_SPEED = listOf(
            "settings put system status_bar_show_network_speed 1"
        )

        val DISABLE_NETWORK_SPEED = listOf(
            "settings put system status_bar_show_network_speed 0"
        )

        val RECOMMENDED_CHINA_ROM_COMMANDS = DISABLE_ADS_COMMANDS +
            DISABLE_TELEMETRY_COMMANDS +
            VIETNAM_TIME_COMMANDS +
            FAST_ANIMATION_COMMANDS +
            ENABLE_STATUSBAR_NOTIF_ICONS

        val RESTORE_DEFAULT_TWEAKS_COMMANDS = DEFAULT_ANIMATION_COMMANDS +
            DISABLE_ADGUARD_DNS_COMMANDS

        val PER_APP_VI_LOCALE_PACKAGES = listOf(
            "com.android.vending",
            "com.google.android.gms",
            "com.android.chrome",
            "com.google.android.youtube",
            "com.google.android.apps.maps",
            "com.google.android.gm",
            "com.google.android.apps.photos",
            "com.google.android.apps.docs",
            "com.google.android.inputmethod.latin",
            "com.google.android.calendar",
            "com.zing.zalo",
            "com.facebook.katana",
            "com.facebook.orca",
            "org.telegram.messenger",
            "com.ss.android.ugc.trill",
            "com.shopee.vn",
            "com.android.settings",
            "com.android.deskclock",
            "com.android.calendar",
            "com.android.contacts",
            "com.android.mms",
            "com.miui.gallery",
            "com.android.fileexplorer",
            "com.miui.notes"
        )

        fun buildPerAppLocaleCommand(packageName: String, locale: String = "vi-VN"): String {
            return "cmd locale set-app-locales $packageName --locales $locale"
        }

        fun parseLiveSnapshot(
            rawOutput: String,
            storageFreeGb: Float? = null,
            storageTotalGb: Float? = null
        ): Pair<RomTweakState, DeviceDiagnosticSnapshot> {
            val kv = HashMap<String, String>()
            var section = 0
            var batteryLevel: Int? = null
            var batteryTempC: Float? = null
            var batteryHealth: String? = null
            var memTotalKb: Long? = null
            var memAvailableKb: Long? = null
            var memFreeKb: Long? = null
            var memCachedKb: Long? = null
            val dozeLines = StringBuilder()

            fun cleanVal(raw: String?): String? {
                val t = raw?.trim().orEmpty()
                return if (t.isEmpty() || t.equals("null", ignoreCase = true)) null else t
            }

            rawOutput.lineSequence().forEach { line ->
                val t = line.trim()
                when {
                    t == "__DOZE_GMS__" -> section = 1
                    t == "__BAT__" -> section = 2
                    t == "__MEM__" -> section = 3
                    t.startsWith("__") && t.contains("=") -> {
                        section = 0
                        val eq = t.indexOf('=')
                        kv[t.substring(0, eq)] = t.substring(eq + 1)
                    }
                    section == 1 -> if (t.isNotEmpty()) dozeLines.appendLine(t)
                    section == 2 -> {
                        when {
                            t.startsWith("level:") -> batteryLevel = t.removePrefix("level:").trim().toIntOrNull()
                            t.startsWith("temperature:") -> {
                                val rawTemp = t.removePrefix("temperature:").trim().toFloatOrNull()
                                if (rawTemp != null) batteryTempC = rawTemp / 10f
                            }
                            t.startsWith("health:") -> {
                                batteryHealth = when (t.removePrefix("health:").trim().toIntOrNull()) {
                                    2 -> "Tốt"
                                    3 -> "Quá nhiệt"
                                    4 -> "Hỏng"
                                    5 -> "Quá áp"
                                    6 -> "Lỗi chưa rõ"
                                    7 -> "Lạnh"
                                    else -> "Bình thường"
                                }
                            }
                        }
                    }
                    section == 3 -> {
                        val num = Regex("(\\d+)").find(t)?.groupValues?.getOrNull(1)?.toLongOrNull()
                        when {
                            t.startsWith("MemTotal:") -> memTotalKb = num
                            t.startsWith("MemAvailable:") -> memAvailableKb = num
                            t.startsWith("MemFree:") -> memFreeKb = num
                            t.startsWith("Cached:") -> memCachedKb = num
                        }
                    }
                }
            }

            val animScale = cleanVal(kv["__ANIM__"])?.toFloatOrNull()
            val dnsMode = cleanVal(kv["__DNS_MODE__"])
            val dnsHost = cleanVal(kv["__DNS_HOST__"])
            val adsPref = cleanVal(kv["__ADS__"])
            val telemPref = cleanVal(kv["__TELEM__"])
            val time24 = cleanVal(kv["__TIME24__"])
            val notifIcon = cleanVal(kv["__NOTIF_ICON__"])
            val netSpeed = cleanVal(kv["__NET_SPEED__"])

            val model = cleanVal(kv["__MODEL__"]) ?: cleanVal(kv["__MODEL_FALLBACK__"])
            val osVer = cleanVal(kv["__OS__"])
            val rel = cleanVal(kv["__REL__"])
            val sdk = cleanVal(kv["__SDK__"])?.toIntOrNull() ?: 0
            val nightPref = cleanVal(kv["__NIGHT__"])
            val milletRaw = cleanVal(kv["__MILLET__"]).orEmpty()
            val themeWritable = cleanVal(kv["__THEME_WRITABLE__"]) == "1"
            val usbSecEnabled = when (cleanVal(kv["__ADBINPUT__"])) {
                "1", "true" -> true
                "0", "false" -> false
                else -> null
            }

            val ramTotalMb = memTotalKb?.let { it / 1024L }
            val availKb = memAvailableKb ?: (memFreeKb?.let { it + (memCachedKb ?: 0L) })
            val ramUsedMb = if (memTotalKb != null && availKb != null) {
                ((memTotalKb - availKb).coerceAtLeast(0L)) / 1024L
            } else {
                null
            }

            val tweaks = RomTweakState(
                adsDisabled = adsPref == "0",
                fastAnimationsEnabled = animScale != null && animScale <= 0.6f,
                privateDnsAdGuardEnabled = dnsMode.equals("hostname", ignoreCase = true) &&
                    dnsHost?.contains("adguard", ignoreCase = true) == true,
                telemetryDisabled = telemPref == "0",
                vietnamTimeApplied = time24 == "24",
                statusBarNotifIconsEnabled = notifIcon == "1",
                statusBarNetworkSpeedEnabled = netSpeed == "1"
            )

            val dozeStr = dozeLines.toString()
            val diagnostic = DeviceDiagnosticSnapshot(
                modelName = model,
                hyperOsVersion = osVer,
                androidRelease = rel,
                sdkInt = sdk,
                batteryLevel = batteryLevel,
                batteryTempC = batteryTempC,
                batteryHealth = batteryHealth,
                ramUsedMb = ramUsedMb,
                ramTotalMb = ramTotalMb,
                storageFreeGb = storageFreeGb,
                storageTotalGb = storageTotalGb,
                fcmDozeWhitelisted = dozeStr.contains("com.google.android.gms"),
                fcmMilletWhitelisted = milletRaw.contains("com.google.android.gms"),
                nightSleepDisabled = nightPref == "0",
                themeDataWritable = themeWritable,
                usbSecuritySettingsEnabled = usbSecEnabled
            )
            return tweaks to diagnostic
        }

        fun openXiaomiCitHardwareTest(context: Context): Boolean {
            val candidates = listOf(
                ComponentName("com.miui.cit", "com.miui.cit.CitLauncherActivity"),
                ComponentName("com.miui.cit", "com.miui.cit.CitMainActivity")
            )
            for (comp in candidates) {
                val ok = runCatching {
                    context.startActivity(
                        Intent().apply {
                            component = comp
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            return runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode("*#*#6484#*#*"))).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                true
            }.getOrDefault(false)
        }
    }

    suspend fun disableSystemAds(): TweakReport = runBatch(
        commands = DISABLE_ADS_COMMANDS,
        okMessage = "Đã tắt quảng cáo hệ thống MIUI/HyperOS (MSA & Analytics)",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để tắt quảng cáo hệ thống"
    )

    suspend fun setFastAnimations(fast: Boolean): TweakReport = runBatch(
        commands = if (fast) FAST_ANIMATION_COMMANDS else DEFAULT_ANIMATION_COMMANDS,
        okMessage = if (fast) "Đã đặt tốc độ hoạt ảnh 0.5x mượt nhanh" else "Đã khôi phục tốc độ hoạt ảnh 1.0x gốc",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để chỉnh tốc độ hoạt ảnh"
    )

    suspend fun unlockHighRefreshRate(): TweakReport = runBatch(
        commands = UNLOCK_120HZ_COMMANDS,
        okMessage = "Đã gỡ giới hạn tần số quét PowerKeeper & ưu tiên 120Hz",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để gỡ giới hạn 120Hz"
    )

    suspend fun setGboardAsDefault(): TweakReport = runBatch(
        commands = SET_GBOARD_COMMANDS,
        okMessage = "Đã đặt Gboard làm bàn phím mặc định",
        failMessage = "Chưa đặt được Gboard — hãy đảm bảo đã cài Gboard và kết nối ADB"
    )

    suspend fun isAdGuardDnsActive(): Boolean = withContext(Dispatchers.IO) {
        val (code, out) = bridge.execShell(
            "echo \"\$(settings get global private_dns_mode 2>/dev/null)|\$(settings get global private_dns_specifier 2>/dev/null)\""
        )
        if (code != 0) return@withContext false
        val parts = out.trim().split('|')
        parts.size >= 2 &&
            parts[0].trim().equals("hostname", ignoreCase = true) &&
            parts[1].trim().contains("adguard", ignoreCase = true)
    }

    suspend fun setPrivateDnsAdGuard(enable: Boolean): TweakReport = runBatch(
        commands = if (enable) ENABLE_ADGUARD_DNS_COMMANDS else DISABLE_ADGUARD_DNS_COMMANDS,
        okMessage = if (enable) "Đã bật Private DNS AdGuard chặn quảng cáo toàn hệ thống" else "Đã chuyển Private DNS về chế độ tự động",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để cấu hình Private DNS"
    )

    suspend fun disableTelemetryAndLoggers(): TweakReport = runBatch(
        commands = DISABLE_TELEMETRY_COMMANDS,
        okMessage = "Đã tắt Telemetry & ghi nhật ký ngầm (giữ nguyên Joyose)",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để tắt Telemetry"
    )

    suspend fun applyVietnamTimeAnd24h(): TweakReport = runBatch(
        commands = VIETNAM_TIME_COMMANDS,
        okMessage = "Đã đặt múi giờ Việt Nam (Asia/Ho_Chi_Minh) & định dạng 24 giờ",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để chỉnh múi giờ"
    )

    suspend fun setStatusBarNotificationIcons(enable: Boolean): TweakReport = runBatch(
        commands = if (enable) ENABLE_STATUSBAR_NOTIF_ICONS else DISABLE_STATUSBAR_NOTIF_ICONS,
        okMessage = if (enable) "Đã bật biểu tượng thông báo trên thanh trạng thái" else "Đã ẩn biểu tượng thông báo thanh trạng thái",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để chỉnh thanh trạng thái"
    )

    suspend fun setStatusBarNetworkSpeed(enable: Boolean): TweakReport = runBatch(
        commands = if (enable) ENABLE_NETWORK_SPEED else DISABLE_NETWORK_SPEED,
        okMessage = if (enable) "Đã bật hiển thị tốc độ mạng trên thanh trạng thái" else "Đã tắt hiển thị tốc độ mạng trên thanh trạng thái",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để chỉnh thanh trạng thái"
    )

    suspend fun applyRecommendedChinaRomTweaks(): TweakReport = withContext(Dispatchers.IO) {
        val commands = RECOMMENDED_CHINA_ROM_COMMANDS
        val script = buildString {
            append("ok=0; sec=0; ")
            for (cmd in commands) {
                append("out=\$($cmd 2>&1); rc=\$?; ")
                append("if [ \$rc -eq 0 ] && ! echo \"\$out\" | grep -Eqi '${ShellOutputGuard.SHELL_FAILURE_GREP_REGEX}'; then ok=\$((ok + 1)); ")
                append("elif echo \"\$out\" | grep -Eqi 'SecurityException|Permission denial|neither user 2000'; then sec=1; fi; ")
            }
            append("echo \"OK_COUNT=\$ok|SEC_BLOCK=\$sec\"")
        }
        val (code, out) = bridge.execShell(script)
        val okCount = Regex("OK_COUNT=(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val secBlocked = out.contains("SEC_BLOCK=1") || ShellOutputGuard.isXiaomiSecurityToggleBlocked(out)
        TweakReport(
            successCount = okCount,
            totalCommands = commands.size,
            summary = when {
                okCount > 0 -> "Đã áp dụng tối ưu khuyến nghị ROM nội địa ($okCount/${commands.size} mục, giữ nguyên Joyose)"
                secBlocked -> ShellOutputGuard.XIAOMI_USB_SECURITY_HINT_VI
                else -> "Cần kết nối ADB tích hợp hoặc Shizuku để áp dụng tối ưu khuyến nghị"
            },
            outputs = listOf("batch recommended-china-rom" to "exit=$code | $okCount/${commands.size} | sec=$secBlocked")
        )
    }

    suspend fun restoreDefaultTweaks(): TweakReport = runBatch(
        commands = RESTORE_DEFAULT_TWEAKS_COMMANDS,
        okMessage = "Đã khôi phục hoạt ảnh 1.0x và Private DNS tự động",
        failMessage = "Cần kết nối ADB tích hợp hoặc Shizuku để khôi phục mặc định"
    )

    suspend fun inspectLiveDeviceAndTweaks(
        @Suppress("UNUSED_PARAMETER") context: Context,
        themeDataRoot: String?
    ): Pair<RomTweakState, DeviceDiagnosticSnapshot> = withContext(Dispatchers.IO) {
        val (freeGb, totalGb) = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val div = 1024.0 * 1024.0 * 1024.0
            ((stat.availableBytes / div).toFloat()) to ((stat.totalBytes / div).toFloat())
        }.getOrDefault(null to null)

        val checkThemeCmd = if (!themeDataRoot.isNullOrBlank()) {
            "if [ -d ${EmbeddedAdbManager.shellQuote(themeDataRoot)} ]; then echo 1; else echo 0; fi"
        } else {
            "echo 0"
        }

        val script = """
            echo "__ANIM__=${'$'}(settings get global window_animation_scale 2>/dev/null)"
            echo "__DNS_MODE__=${'$'}(settings get global private_dns_mode 2>/dev/null)"
            echo "__DNS_HOST__=${'$'}(settings get global private_dns_specifier 2>/dev/null)"
            echo "__ADS__=${'$'}(settings get global personalized_ad_enabled 2>/dev/null)"
            echo "__TELEM__=${'$'}(settings get secure upload_log_pref 2>/dev/null)"
            echo "__TIME24__=${'$'}(settings get system time_12_24 2>/dev/null)"
            echo "__NOTIF_ICON__=${'$'}(settings get system status_bar_show_notification_icon 2>/dev/null)"
            echo "__NET_SPEED__=${'$'}(settings get system status_bar_show_network_speed 2>/dev/null)"
            echo "__MODEL__=${'$'}(getprop ro.product.marketname 2>/dev/null)"
            echo "__MODEL_FALLBACK__=${'$'}(getprop ro.product.model 2>/dev/null)"
            echo "__OS__=${'$'}(getprop ro.mi.os.version.name 2>/dev/null)"
            echo "__REL__=${'$'}(getprop ro.build.version.release 2>/dev/null)"
            echo "__SDK__=${'$'}(getprop ro.build.version.sdk 2>/dev/null)"
            echo "__NIGHT__=${'$'}(settings get secure sec_pc_config_scenario_policies_open 2>/dev/null)"
            echo "__MILLET__=${'$'}(settings get system MILLET_NO_RESTRICT_APP 2>/dev/null)"
            echo "__ADBINPUT__=${'$'}(getprop persist.security.adbinput 2>/dev/null)"
            echo "__THEME_WRITABLE__=${'$'}($checkThemeCmd)"
            echo "__DOZE_GMS__"
            dumpsys deviceidle whitelist 2>/dev/null | grep -E 'com\.google\.android\.(gms|gsf)' | head -n 4
            echo "__BAT__"
            dumpsys battery 2>/dev/null | grep -E 'level:|temperature:|health:'
            echo "__MEM__"
            head -n 5 /proc/meminfo 2>/dev/null
        """.trimIndent()

        val (code, out) = bridge.execShell(script)
        if (code != 0 && out.isBlank()) {
            return@withContext RomTweakState() to DeviceDiagnosticSnapshot(
                storageFreeGb = freeGb,
                storageTotalGb = totalGb
            )
        }
        parseLiveSnapshot(out, storageFreeGb = freeGb, storageTotalGb = totalGb)
    }

    suspend fun applyPerAppVietnameseLocales(
        targetPackages: List<String> = PER_APP_VI_LOCALE_PACKAGES
    ): TweakReport = withContext(Dispatchers.IO) {
        val pkgList = targetPackages.joinToString(" ")
        val script = "ok=0; for p in $pkgList; do " +
            "if pm path \"\$p\" >/dev/null 2>&1; then " +
            "if cmd locale set-app-locales \"\$p\" --locales vi-VN >/dev/null 2>&1; then " +
            "ok=\$((ok + 1)); fi; fi; done; echo \"OK_COUNT=\$ok\""
        val (code, out) = bridge.execShell(script)
        val count = Regex("OK_COUNT=(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        TweakReport(
            successCount = count,
            totalCommands = targetPackages.size,
            summary = if (code == 0 && count > 0) {
                "Đã ép tiếng Việt (vi-VN) cho $count ứng dụng hỗ trợ (Android 13+)"
            } else {
                "Không áp dụng được per-app locale — cần Android 13+ và ADB tích hợp / Shizuku"
            },
            outputs = listOf("batch set-app-locales vi-VN" to "exit=$code | $out")
        )
    }

    private suspend fun runBatch(
        commands: List<String>,
        okMessage: String,
        failMessage: String
    ): TweakReport = withContext(Dispatchers.IO) {
        val outputs = mutableListOf<Pair<String, String>>()
        var okCount = 0
        var securityBlocked = false
        for (cmd in commands) {
            val (code, out) = bridge.execShell(cmd)
            if (ShellOutputGuard.isCommandSucceeded(code, out)) {
                okCount++
            } else if (ShellOutputGuard.isXiaomiSecurityToggleBlocked(out)) {
                securityBlocked = true
            }
            outputs.add(cmd to if (out.isBlank()) "exit=$code" else "exit=$code | $out")
        }
        val finalMessage = when {
            okCount > 0 -> okMessage
            securityBlocked -> ShellOutputGuard.XIAOMI_USB_SECURITY_HINT_VI
            else -> failMessage
        }
        TweakReport(
            successCount = okCount,
            totalCommands = commands.size,
            summary = finalMessage,
            outputs = outputs
        )
    }
}
