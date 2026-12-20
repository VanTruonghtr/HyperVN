package com.hypervi.app.tools

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.hypervi.app.adb.EmbeddedAdbManager
import com.hypervi.app.model.NotifFixAppItem
import com.hypervi.app.shizuku.FileAccessBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fixes delayed notifications on Xiaomi HyperOS China ROMs by applying real shell-level policies:
 * - Xiaomi hidden AppOps: 10008 (Autostart), 10021 (Background start), 10020 (Background popup),
 *   10017 (Lockscreen display), 10053 (MIUI background wake)
 * - Android AppOps: RUN_IN_BACKGROUND, RUN_ANY_IN_BACKGROUND, SCHEDULE_EXACT_ALARM, USE_FULL_SCREEN_INTENT
 * - Doze battery whitelist + Active standby bucket
 * - HyperOS Millet Freezer whitelist (MILLET_NO_RESTRICT_APP) for app + Google Play Services (FCM)
 */
class NotificationFixEngine(
    private val context: Context,
    private val bridge: FileAccessBridge
) {
    companion object {
        val PRIORITY_PACKAGES = linkedMapOf(
            "com.google.android.gms" to "Google Play Services (FCM)",
            "com.zing.zalo" to "Zalo",
            "com.facebook.orca" to "Messenger",
            "com.facebook.katana" to "Facebook",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.gm" to "Gmail",
            "com.viber.voip" to "Viber",
            "com.whatsapp" to "WhatsApp",
            "com.ss.android.lark" to "Lark",
            "com.microsoft.teams" to "Microsoft Teams"
        )

        val XIAOMI_APPOPS_CODES = listOf("10008", "10021", "10020", "10017", "10053")
        val ANDROID_APPOPS_NAMES = listOf(
            "RUN_IN_BACKGROUND",
            "RUN_ANY_IN_BACKGROUND",
            "WAKE_LOCK",
            "SCHEDULE_EXACT_ALARM",
            "USE_FULL_SCREEN_INTENT",
            "SYSTEM_ALERT_WINDOW"
        )

        fun buildFixCommandsForPackage(packageName: String): List<String> {
            val cmds = mutableListOf<String>()
            XIAOMI_APPOPS_CODES.forEach { op ->
                cmds.add("cmd appops set $packageName $op allow")
            }
            ANDROID_APPOPS_NAMES.forEach { op ->
                cmds.add("cmd appops set $packageName $op allow")
            }
            cmds.add("dumpsys deviceidle whitelist +$packageName")
            if (packageName == "com.google.android.gms") {
                cmds.add("dumpsys deviceidle whitelist +com.google.android.gsf")
            }
            cmds.add("am set-standby-bucket $packageName active")
            return cmds
        }
    }

    data class NotifFixReport(
        val packageName: String,
        val successCommands: Int,
        val totalCommands: Int,
        val milletUpdated: Boolean,
        val outputs: List<Pair<String, String>>
    )

    suspend fun scanCandidateApps(fixedPackages: Set<String> = emptySet()): List<NotifFixAppItem> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val found = LinkedHashMap<String, NotifFixAppItem>()

            // Priority messaging + FCM apps first if installed
            for ((pkg, defaultName) in PRIORITY_PACKAGES) {
                val info = runCatching {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }.getOrNull()
                if (info != null) {
                    val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(defaultName)
                    found[pkg] = NotifFixAppItem(
                        packageName = pkg,
                        appLabel = label.ifBlank { defaultName },
                        isPriorityMessaging = true,
                        isFixedInSession = pkg in fixedPackages
                    )
                }
            }

            // Other installed 3rd-party user apps
            val installedApps = runCatching {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
            }.getOrDefault(emptyList())

            for (info in installedApps) {
                if (info.packageName == context.packageName) continue
                if (info.packageName in found) continue
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                if (isSystem) continue
                val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
                found[info.packageName] = NotifFixAppItem(
                    packageName = info.packageName,
                    appLabel = label,
                    isPriorityMessaging = false,
                    isFixedInSession = info.packageName in fixedPackages
                )
            }

            // Supplement from privileged shell when PackageManager visibility returns very few 3rd-party apps
            val nonPriorityCount = found.values.count { !it.isPriorityMessaging }
            if (nonPriorityCount < 3) {
                val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
                if (status == com.hypervi.app.model.ShizukuStatus.EMBEDDED_ADB_READY ||
                    status == com.hypervi.app.model.ShizukuStatus.READY
                ) {
                    val (_, out) = bridge.execShell("pm list packages -3 --user 0 2>/dev/null || pm list packages -3 2>/dev/null || true")
                    out.replace("\r\n", "\n").replace("\r", "").lineSequence()
                        .map { it.trim() }
                        .filter { it.startsWith("package:") }
                        .map { it.removePrefix("package:").trim() }
                        .filter { it.isNotEmpty() && it != context.packageName && it !in found }
                        .forEach { pkg ->
                            val label = runCatching {
                                @Suppress("DEPRECATION")
                                val appInfo = pm.getApplicationInfo(pkg, 0)
                                pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
                            }.getOrNull() ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
                            found[pkg] = NotifFixAppItem(
                                packageName = pkg,
                                appLabel = label,
                                isPriorityMessaging = false,
                                isFixedInSession = pkg in fixedPackages
                            )
                        }
                }
            }

            found.values.sortedWith(
                compareByDescending<NotifFixAppItem> { it.isPriorityMessaging }
                    .thenBy { it.appLabel.lowercase() }
            )
        }

    suspend fun fixNotificationsForPackage(packageName: String): NotifFixReport = withContext(Dispatchers.IO) {
        val commands = buildFixCommandsForPackage(packageName)
        val outputs = mutableListOf<Pair<String, String>>()
        // Batch all per-app AppOps/Doze/standby commands into 1 shell call for ~10x faster execution
        val script = buildString {
            append("ok=0; ")
            for (cmd in commands) {
                append("out=\$($cmd 2>&1); rc=\$?; ")
                append("if [ \$rc -eq 0 ] && ! echo \"\$out\" | grep -Eqi '${ShellOutputGuard.SHELL_FAILURE_GREP_REGEX}'; then ok=\$((ok + 1)); fi; ")
            }
            append("echo \"OK_COUNT=\$ok\"")
        }
        val (code, out) = bridge.execShell(script)
        val okCount = Regex("OK_COUNT=(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        outputs.add("batch notif-fix ($packageName)" to "exit=$code | $okCount/${commands.size}")

        val milletOk = addPackagesToMilletWhitelist(listOf(packageName, "com.google.android.gms", "com.google.android.gsf"))
        outputs.add(
            "settings put system MILLET_NO_RESTRICT_APP (+$packageName)" to
                if (milletOk) "exit=0 | đã thêm vào danh sách không hạn chế ẩn HyperOS" else "không ghi được MILLET_NO_RESTRICT_APP"
        )

        NotifFixReport(
            packageName = packageName,
            successCommands = okCount + if (milletOk) 1 else 0,
            totalCommands = commands.size + 1,
            milletUpdated = milletOk,
            outputs = outputs
        )
    }

    suspend fun disableNighttimeSleepRestriction(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cmd = "settings put secure sec_pc_config_scenario_policies_open 0 2>&1"
        val (code, out) = bridge.execShell(cmd)
        if (ShellOutputGuard.isCommandSucceeded(code, out)) {
            Pair(true, "Đã tắt Chế độ ngủ đêm chặn thông báo (sec_pc_config_scenario_policies_open=0)")
        } else {
            val fallback = out.ifBlank { "Không thể thay đổi cài đặt ngủ đêm (cần ADB tích hợp / Shizuku)" }
            Pair(false, ShellOutputGuard.explainFailureOrFallback(out, fallback))
        }
    }

    fun openXiaomiAppBatterySettings(packageName: String): Boolean {
        val xiaomiIntent = Intent().apply {
            component = ComponentName(
                "com.miui.securitycenter",
                "com.miui.powercenter.legacypowerrank.PowerDetailActivity"
            )
            putExtra("package_name", packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedXiaomi = runCatching {
            context.startActivity(xiaomiIntent)
            true
        }.getOrDefault(false)
        if (openedXiaomi) return true

        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(fallback)
            true
        }.getOrDefault(false)
    }

    fun openFcmDiagnostics(): Boolean {
        val directIntent = Intent().apply {
            component = ComponentName(
                "com.google.android.gms",
                "com.google.android.gms.gcm.GcmDiagnostics"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedDirect = runCatching {
            context.startActivity(directIntent)
            true
        }.getOrDefault(false)
        if (openedDirect) return true

        val dialFallback = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode("*#*#426#*#*"))).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(dialFallback)
            true
        }.getOrDefault(false)
    }

    private suspend fun addPackagesToMilletWhitelist(packagesToAdd: List<String>): Boolean {
        val (getCode, currentRaw) = bridge.execShell("settings get system MILLET_NO_RESTRICT_APP")
        if (getCode != 0) return false
        val existing = currentRaw
            .takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val merged = LinkedHashSet<String>().apply {
            addAll(existing)
            addAll(packagesToAdd)
        }
        val joined = merged.joinToString(",")
        val (putCode, putOut) = bridge.execShell(
            "settings put system MILLET_NO_RESTRICT_APP ${EmbeddedAdbManager.shellQuote(joined)} 2>&1"
        )
        return ShellOutputGuard.isCommandSucceeded(putCode, putOut)
    }
}
