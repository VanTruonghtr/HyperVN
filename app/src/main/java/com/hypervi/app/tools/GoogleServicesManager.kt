package com.hypervi.app.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import com.hypervi.app.adb.EmbeddedAdbManager
import com.hypervi.app.model.GoogleComponentStatus
import com.hypervi.app.shizuku.FileAccessBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Checks and activates Xiaomi HyperOS built-in Google Basic Services (GMS / GSF / Play Store),
 * whitelists GMS against Doze & HyperOS Millet Freezer, and installs local .apk, .apks, or .xapk
 * packages directly through UID 2000 shell streaming without Base64 RAM bloat.
 */
class GoogleServicesManager(
    private val context: Context,
    private val bridge: FileAccessBridge
) {
    companion object {
        private val TRACKED_COMPONENTS = listOf(
            Triple(
                "com.google.android.gms",
                "Google Play Services (GMS)",
                "Nền tảng đăng nhập Google và thông báo đẩy FCM"
            ) to "https://www.apkmirror.com/apk/google-inc/google-play-services/",
            Triple(
                "com.google.android.gsf",
                "Google Services Framework (GSF)",
                "Khung đồng bộ tài khoản Google hệ thống"
            ) to "https://www.apkmirror.com/apk/google-inc/google-services-framework/",
            Triple(
                "com.android.vending",
                "Google Play Store (CH Play)",
                "Kho ứng dụng chính thức của Google"
            ) to "https://www.apkmirror.com/apk/google-inc/google-play-store/",
            Triple(
                "com.google.android.partnersetup",
                "Google Partner Setup",
                "Gói cấu hình dịch vụ Google tích hợp ROM"
            ) to "https://www.apkmirror.com/apk/google-inc/google-partner-setup/",
            Triple(
                "com.google.android.configupdater",
                "Google Config Updater",
                "Cập nhật cấu hình bảo mật và chứng chỉ Google"
            ) to "https://www.apkmirror.com/apk/google-inc/google-config-updater/",
            Triple(
                "com.google.android.syncadapters.contacts",
                "Đồng bộ Danh bạ Google",
                "Đồng bộ danh bạ từ tài khoản Google về máy"
            ) to "https://www.apkmirror.com/apk/google-inc/google-contacts-sync/",
            Triple(
                "com.google.android.inputmethod.latin",
                "Bàn phím Gboard Tiếng Việt",
                "Gõ tiếng Việt Telex/VNI thay bàn phím Trung Quốc"
            ) to "https://www.apkmirror.com/apk/google-inc/gboard/",
            Triple(
                "com.android.chrome",
                "Google Chrome",
                "Trình duyệt sạch thay Mi Browser nội địa"
            ) to "https://www.apkmirror.com/apk/google-inc/chrome/"
        )

        val ENABLE_GMS_COMMANDS = listOf(
            "settings put secure google_core_control 1",
            "pm enable --user 0 com.google.android.gms",
            "pm enable --user 0 com.google.android.gsf",
            "pm enable --user 0 com.google.android.partnersetup",
            "pm enable --user 0 com.google.android.configupdater",
            "pm enable --user 0 com.android.vending",
            "dumpsys deviceidle whitelist +com.google.android.gms",
            "dumpsys deviceidle whitelist +com.google.android.gsf",
            "cmd appops set com.google.android.gms WAKE_LOCK allow",
            "cmd appops set com.google.android.gms RUN_ANY_IN_BACKGROUND allow",
            "cmd appops set com.google.android.gsf RUN_ANY_IN_BACKGROUND allow",
            "am set-standby-bucket com.google.android.gms active"
        )
    }

    data class ActivationReport(
        val successCount: Int,
        val totalCommands: Int,
        val commandOutputs: List<Pair<String, String>>
    )

    suspend fun inspectGoogleStack(): List<GoogleComponentStatus> = withContext(Dispatchers.IO) {
        val enabledSet = queryPackages(onlyEnabled = true)
        val allSet = queryPackages(onlyEnabled = false)

        TRACKED_COMPONENTS.map { (meta, url) ->
            val (pkg, name, desc) = meta
            val installed = pkg in allSet || isInstalledViaPm(pkg)
            val enabled = pkg in enabledSet || isEnabledViaPm(pkg)
            GoogleComponentStatus(
                packageName = pkg,
                displayName = name,
                roleDescription = desc,
                installed = installed,
                enabled = installed && enabled,
                officialDownloadUrl = url
            )
        }
    }

    suspend fun isGoogleCoreControlEnabled(): Boolean? = withContext(Dispatchers.IO) {
        val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
        if (status != com.hypervi.app.model.ShizukuStatus.EMBEDDED_ADB_READY &&
            status != com.hypervi.app.model.ShizukuStatus.READY
        ) return@withContext null
        val (code, out) = bridge.execShell("settings get secure google_core_control 2>/dev/null")
        if (code != 0) return@withContext null
        when (out.trim()) {
            "1" -> true
            "0" -> false
            else -> null
        }
    }

    suspend fun enableBasicGoogleServices(): ActivationReport = withContext(Dispatchers.IO) {
        val outputs = mutableListOf<Pair<String, String>>()
        var okCount = 0
        for (cmd in ENABLE_GMS_COMMANDS) {
            val (code, out) = bridge.execShell(cmd)
            if (ShellOutputGuard.isCommandSucceeded(code, out)) okCount++
            outputs.add(cmd to if (out.isBlank()) "exit=$code" else "exit=$code | $out")
        }
        ActivationReport(
            successCount = okCount,
            totalCommands = ENABLE_GMS_COMMANDS.size,
            commandOutputs = outputs
        )
    }

    /**
     * Installs a single .apk OR split APK bundle (.apks / .xapk) using direct shell streaming
     * from app-private external storage (readable by UID 2000 shell) — zero Base64 OOM overhead.
     */
    suspend fun installApkFromUri(uri: Uri): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!bridge.hasPrivilegedShell()) {
            return@withContext Pair(false, "Cần kết nối ADB tích hợp hoặc Shizuku để cài đặt APK / APKS / XAPK")
        }

        val displayName = resolveDisplayName(uri)?.lowercase().orEmpty()
        val stagingDir = File(context.getExternalFilesDir(null) ?: context.cacheDir, "apk_staging").apply {
            deleteRecursively()
            mkdirs()
        }
        val stagedSource = File(stagingDir, displayName.ifBlank { "package.apk" })

        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                stagedSource.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
            } ?: return@withContext Pair(false, "Không đọc được tệp đã chọn")

            val isSplitBundle = displayName.endsWith(".apks") ||
                displayName.endsWith(".xapk") ||
                displayName.endsWith(".apkm") ||
                containsNestedApks(stagedSource)

            if (isSplitBundle) {
                installSplitBundle(stagedSource, stagingDir)
            } else {
                installSingleApkFast(stagedSource)
            }
        } catch (err: Throwable) {
            Pair(false, err.message ?: "Lỗi cài đặt gói ứng dụng")
        } finally {
            runCatching { stagingDir.deleteRecursively() }
        }
    }

    private suspend fun installSingleApkFast(stagedApk: File): Pair<Boolean, String> {
        val remoteTmp = "/data/local/tmp/hypervn_install.apk"
        val srcQuoted = EmbeddedAdbManager.shellQuote(stagedApk.absolutePath)
        val dstQuoted = EmbeddedAdbManager.shellQuote(remoteTmp)

        // Direct shell copy from app external storage (zero Base64 / RAM copy)
        val (cpCode, _) = bridge.execShell("cp -f $srcQuoted $dstQuoted && chmod 644 $dstQuoted")
        if (cpCode != 0) {
            // Fallback for cacheDir-only environments
            val ok = bridge.writeFileAtomic(remoteTmp, stagedApk.readBytes())
            if (!ok) return Pair(false, "Không thể sao chép APK vào /data/local/tmp")
        }

        val (code, out) = bridge.execShell("pm install -r -g $dstQuoted; rc=\$?; rm -f $dstQuoted; exit \$rc")
        val ok = code == 0 && out.contains("Success", ignoreCase = true)
        val msg = when {
            ok -> out.ifBlank { "Đã cài đặt APK thành công" }
            out.contains("INSTALL_FAILED_USER_RESTRICTED", ignoreCase = true) ->
                "Xiaomi chặn cài APK qua ADB khi máy không lắp SIM hoặc chưa bật 'Cài đặt qua USB'. Hãy cài trực tiếp tệp APK trong Trình quản lý tập tin."
            else -> out.ifBlank { "exit=$code" }
        }
        return Pair(ok, msg)
    }

    private suspend fun installSplitBundle(bundleZip: File, stagingDir: File): Pair<Boolean, String> {
        val splitsDir = File(stagingDir, "splits").apply { mkdirs() }
        val extractedApks = mutableListOf<File>()

        ZipInputStream(bundleZip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            var idx = 0
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true) && !entry.name.contains("..")) {
                    val safeName = "split_${idx++}_${File(entry.name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                    val outFile = File(splitsDir, safeName)
                    outFile.outputStream().buffered().use { fos -> zis.copyTo(fos, bufferSize = 64 * 1024) }
                    if (outFile.length() > 0L) {
                        extractedApks.add(outFile)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (extractedApks.isEmpty()) {
            return Pair(false, "Không tìm thấy tệp .apk nào bên trong gói .apks / .xapk")
        }

        val totalBytes = extractedApks.sumOf { it.length() }
        val (createCode, createOut) = bridge.execShell("pm install-create -r -g -S $totalBytes")
        val sessionId = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.getOrNull(1)
        if (createCode != 0 || sessionId == null) {
            return Pair(false, "Không tạo được phiên cài split APK: $createOut")
        }

        for ((index, splitFile) in extractedApks.withIndex()) {
            val splitSize = splitFile.length()
            val qPath = EmbeddedAdbManager.shellQuote(splitFile.absolutePath)
            val splitName = "split_$index.apk"
            val (wCode, wOut) = bridge.execShell(
                "pm install-write -S $splitSize $sessionId $splitName $qPath"
            )
            if (wCode != 0) {
                bridge.execShell("pm install-abandon $sessionId")
                return Pair(false, "Lỗi nạp $splitName vào phiên cài: $wOut")
            }
        }

        val (commitCode, commitOut) = bridge.execShell("pm install-commit $sessionId")
        val ok = commitCode == 0 && commitOut.contains("Success", ignoreCase = true)
        val msg = when {
            ok -> "Đã cài đặt thành công gói Split APK (${extractedApks.size} phần)"
            commitOut.contains("INSTALL_FAILED_USER_RESTRICTED", ignoreCase = true) ->
                "Xiaomi chặn cài APK qua ADB khi máy không lắp SIM hoặc chưa bật 'Cài đặt qua USB'. Hãy cài trực tiếp trong Trình quản lý tập tin."
            else -> commitOut.ifBlank { "Lỗi hoàn tất cài Split APK (exit=$commitCode)" }
        }
        return Pair(ok, msg)
    }

    private fun containsNestedApks(file: File): Boolean {
        return runCatching {
            ZipInputStream(file.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                var checked = 0
                while (entry != null && checked < 25) {
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        return@runCatching true
                    }
                    checked++
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment
        }.getOrNull()
    }

    fun openSystemAccountsSettings(): Boolean {
        return runCatching {
            val intent = Intent(Settings.ACTION_SYNC_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openExternalUrl(url: String): Boolean {
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private suspend fun queryPackages(onlyEnabled: Boolean): Set<String> {
        val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
        if (status != com.hypervi.app.model.ShizukuStatus.EMBEDDED_ADB_READY &&
            status != com.hypervi.app.model.ShizukuStatus.READY
        ) return emptySet()
        val flag = if (onlyEnabled) "-e" else "-u"
        val (_, out) = bridge.execShell("pm list packages $flag --user 0 2>/dev/null || pm list packages $flag 2>/dev/null || true")
        if (!out.contains("package:")) return emptySet()
        return out.replace("\r\n", "\n").replace("\r", "").lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private fun isInstalledViaPm(pkg: String): Boolean {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(pkg, 0)
            true
        }.getOrDefault(false)
    }

    private fun isEnabledViaPm(pkg: String): Boolean {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(pkg, 0).enabled
        }.getOrDefault(false)
    }
}
