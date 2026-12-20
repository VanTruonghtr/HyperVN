package com.hypervi.app.protect

import com.hypervi.app.shizuku.FileAccessBridge
import com.hypervi.app.tools.ShellOutputGuard

/**
 * Transparently builds and executes Shizuku shell commands to prevent com.android.thememanager
 * from running background DRM integrity/reset checks after a localized theme has been applied.
 * Every command is surfaced to the user in the execution log — nothing runs hidden.
 */
class AntiResetController(private val bridge: FileAccessBridge) {

    companion object {
        const val THEME_MANAGER_PKG = "com.android.thememanager"

        val LOCK_COMMANDS = listOf(
            "cmd appops set $THEME_MANAGER_PKG RUN_IN_BACKGROUND ignore",
            "cmd appops set $THEME_MANAGER_PKG RUN_ANY_IN_BACKGROUND ignore",
            "am set-standby-bucket $THEME_MANAGER_PKG restricted",
            "am force-stop $THEME_MANAGER_PKG"
        )

        val UNLOCK_COMMANDS = listOf(
            "cmd appops set $THEME_MANAGER_PKG RUN_IN_BACKGROUND allow",
            "cmd appops set $THEME_MANAGER_PKG RUN_ANY_IN_BACKGROUND allow",
            "am set-standby-bucket $THEME_MANAGER_PKG active"
        )
    }

    data class ExecutionReport(
        val success: Boolean,
        val executedCommands: List<Pair<String, String>>,
        val summary: String
    )

    suspend fun isThemeManagerRestricted(): Boolean {
        val (code, out) = bridge.execShell("cmd appops get $THEME_MANAGER_PKG RUN_ANY_IN_BACKGROUND 2>/dev/null")
        return code == 0 && out.contains("ignore", ignoreCase = true)
    }

    suspend fun setThemeManagerRestricted(restricted: Boolean): ExecutionReport {
        val commands = if (restricted) LOCK_COMMANDS else UNLOCK_COMMANDS
        val results = mutableListOf<Pair<String, String>>()
        var allSucceeded = true
        var securityBlocked = false

        for (cmd in commands) {
            val (code, output) = bridge.execShell(cmd)
            if (!ShellOutputGuard.isCommandSucceeded(code, output)) {
                allSucceeded = false
                if (ShellOutputGuard.isXiaomiSecurityToggleBlocked(output)) {
                    securityBlocked = true
                }
            }
            val formatted = if (output.isBlank()) "exit=$code" else "exit=$code | $output"
            results.add(cmd to formatted)
        }

        val summary = when {
            allSucceeded && restricted -> "Đã khóa tiến trình nền Theme Store (AppOps + Standby Restricted)"
            allSucceeded && !restricted -> "Đã khôi phục quyền chạy nền mặc định cho Theme Store"
            securityBlocked -> ShellOutputGuard.XIAOMI_USB_SECURITY_HINT_VI
            else -> "Một số lệnh không thực thi được — kiểm tra trạng thái ADB tích hợp hoặc Shizuku"
        }

        return ExecutionReport(
            success = allSucceeded,
            executedCommands = results,
            summary = summary
        )
    }
}
