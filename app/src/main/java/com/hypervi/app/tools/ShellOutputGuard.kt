package com.hypervi.app.tools

/**
 * Guards against false-positive shell exit codes on Xiaomi HyperOS / Android 14–17.
 * System binaries like `/system/bin/settings`, `/system/bin/cmd`, and `/system/bin/pm` frequently
 * return exit code 0 while printing `SecurityException`, `Permission denial`, or `Failure [...]`
 * when Xiaomi's secondary Developer Options toggle "Gỡ lỗi USB (Cài đặt bảo mật)"
 * (`persist.security.adbinput`) is disabled.
 */
object ShellOutputGuard {

    private val FAILURE_PATTERNS = listOf(
        "securityexception",
        "permission denial",
        "exception occurred while executing",
        "java.lang.securityexception",
        "java.lang.illegalargumentexception",
        "java.lang.UnsupportedOperationException".lowercase(),
        "failure [",
        "cmd: failure",
        "error: permission",
        "not allowed to",
        "neither user 2000 nor current process has"
    )

    private val XIAOMI_SECURITY_TOGGLE_HINTS = listOf(
        "securityexception",
        "permission denial",
        "neither user 2000 nor current process has",
        "grantruntimepermission",
        "adbinput",
        "injecting input",
        "install_failed_user_restricted"
    )

    const val XIAOMI_USB_SECURITY_HINT_VI =
        "Xiaomi đang chặn lệnh hệ thống. Hãy vào Tùy chọn nhà phát triển → bật thêm 'Gỡ lỗi USB (Cài đặt bảo mật)' rồi thử lại."

    /**
     * Shell grep pattern used inside batched `sh -c` loops so sub-commands that exit 0
     * while printing a Java SecurityException to stderr/stdout are not counted as succeeded.
     */
    const val SHELL_FAILURE_GREP_REGEX =
        "SecurityException|Permission denial|Exception occurred|Failure \\[|neither user 2000"

    fun isCommandSucceeded(exitCode: Int, output: String): Boolean {
        if (exitCode != 0) return false
        if (output.isBlank()) return true
        val lower = output.lowercase()
        return FAILURE_PATTERNS.none { lower.contains(it) }
    }

    fun isXiaomiSecurityToggleBlocked(output: String): Boolean {
        if (output.isBlank()) return false
        val lower = output.lowercase()
        return XIAOMI_SECURITY_TOGGLE_HINTS.any { lower.contains(it) }
    }

    fun explainFailureOrFallback(output: String, fallbackMessage: String): String {
        return if (isXiaomiSecurityToggleBlocked(output)) {
            XIAOMI_USB_SECURITY_HINT_VI
        } else {
            fallbackMessage
        }
    }
}
