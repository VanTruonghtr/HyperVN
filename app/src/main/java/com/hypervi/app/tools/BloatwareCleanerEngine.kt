package com.hypervi.app.tools

import android.content.Context
import android.content.pm.PackageManager
import com.hypervi.app.model.BloatAction
import com.hypervi.app.model.BloatCategory
import com.hypervi.app.model.BloatRiskLevel
import com.hypervi.app.model.BloatwareItem
import com.hypervi.app.model.ShizukuStatus
import com.hypervi.app.shizuku.FileAccessBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * Deep scanner and safe remover for Xiaomi HyperOS China ROM bloatware, background junk services,
 * telemetry daemons, and auto-installer packages. Uses 1 batched shell snapshot to detect enabled,
 * disabled, and live running background services, plus a heuristic deep-scan layer guarded by a
 * hard PROTECTED_CORE_PACKAGES allowlist so critical OS/Google/HyperVN packages are never touched.
 */
class BloatwareCleanerEngine(
    private val context: Context,
    private val bridge: FileAccessBridge
) {
    private val prefs = context.getSharedPreferences("hypervi_bloat_history", Context.MODE_PRIVATE)
    private val removedKey = "removed_packages"

    data class BatchCleanupResult(
        val succeeded: List<String>,
        val failed: List<Pair<String, String>>
    )

    private data class DevicePackageSnapshot(
        val installed: Set<String>,
        val disabled: Set<String>,
        val runningServices: Set<String>
    )

    suspend fun loadCatalogAndScan(): List<BloatwareItem> = withContext(Dispatchers.IO) {
        val raw = context.assets.open("tools/xiaomi_bloatware.json").use {
            it.readBytes().toString(StandardCharsets.UTF_8)
        }
        val root = JSONObject(raw)
        val arr = root.optJSONArray("items") ?: return@withContext emptyList()

        val snapshot = queryDevicePackageSnapshot()
        val removedMap = getRemovedHistoryMap()
        val knownCatalogPkgs = HashSet<String>()
        val list = mutableListOf<BloatwareItem>()

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val pkg = obj.getString("pkg").trim()
            if (pkg.isEmpty() || pkg in PROTECTED_CORE_PACKAGES) continue
            knownCatalogPkgs.add(pkg)

            val label = obj.getString("label")
            val category = when (obj.optString("category")) {
                "xiaomi_bloat" -> BloatCategory.XIAOMI_BLOAT
                "junk_services" -> BloatCategory.JUNK_SERVICES
                "installer_services", "store_hide" -> BloatCategory.INSTALLER_SERVICES
                else -> BloatCategory.CHINA_APPS
            }
            val action = if (obj.optString("action") == "disable") BloatAction.DISABLE else BloatAction.UNINSTALL
            val riskLevel = if (obj.optString("risk").equals("moderate", ignoreCase = true)) {
                BloatRiskLevel.MODERATE
            } else {
                BloatRiskLevel.SAFE
            }
            val reason = obj.optString("reason", "")

            val isInstalled = pkg in snapshot.installed
            val isDisabled = pkg in snapshot.disabled
            val isRunning = pkg in snapshot.runningServices

            // Only show disabled-by-action items if still active or tracked in history
            val wasRemovedByUs = pkg in removedMap && (!isInstalled || isDisabled)

            list.add(
                BloatwareItem(
                    packageName = pkg,
                    label = label,
                    category = category,
                    action = action,
                    riskLevel = riskLevel,
                    reason = reason,
                    installed = isInstalled && !isDisabled,
                    disabledOnDevice = isDisabled,
                    runningInBackground = isRunning,
                    detectedByDeepScan = false,
                    removedByHyperVi = wasRemovedByUs
                )
            )
        }

        // Deep heuristic scan for unknown China bloat, ad SDKs, telemetry, and auto-installers
        val activeInstalled = snapshot.installed - snapshot.disabled
        val heuristicHits = detectHeuristicBloatPackages(
            installedPackages = activeInstalled,
            knownCatalogPackages = knownCatalogPkgs,
            runningServices = snapshot.runningServices,
            selfPackageName = context.packageName,
            labelResolver = { pkg ->
                runCatching {
                    @Suppress("DEPRECATION")
                    val appInfo = context.packageManager.getApplicationInfo(pkg, 0)
                    context.packageManager.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() && it != pkg }
                }.getOrNull()
            }
        )
        list.addAll(heuristicHits)

        list.sortedWith(
            compareByDescending<BloatwareItem> { it.installed }
                .thenByDescending { it.runningInBackground }
                .thenByDescending { it.removedByHyperVi }
                .thenBy { it.riskLevel.ordinal }
                .thenBy { it.category.ordinal }
                .thenBy { it.label.lowercase() }
        )
    }

    suspend fun removePackages(items: List<BloatwareItem>): BatchCleanupResult = withContext(Dispatchers.IO) {
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<Pair<String, String>>()
        val history = getRemovedHistoryRaw().toMutableSet()
        val eligible = mutableListOf<BloatwareItem>()

        for (item in items) {
            if (item.packageName in PROTECTED_CORE_PACKAGES) {
                failed.add(item.packageName to "Gói hệ thống được bảo vệ, bỏ qua để an toàn")
            } else {
                eligible.add(item)
            }
        }

        val itemByPkg = eligible.associateBy { it.packageName }
        for (chunk in eligible.chunked(15)) {
            val script = buildBatchRemoveScript(chunk)
            val (code, out) = bridge.execShell(script)
            val (chunkOk, chunkFail) = parseBatchRemoveOutput(out, chunk, code)
            for (pkg in chunkOk) {
                succeeded.add(pkg)
                val act = itemByPkg[pkg]?.action ?: BloatAction.UNINSTALL
                history.removeAll { it == pkg || it.startsWith("$pkg|") }
                history.add("$pkg|${act.name}")
            }
            failed.addAll(chunkFail)
        }
        prefs.edit().putStringSet(removedKey, history).apply()
        BatchCleanupResult(succeeded = succeeded, failed = failed)
    }

    suspend fun restorePackage(item: BloatwareItem): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val recordedAction = getRemovedHistoryMap()[item.packageName] ?: item.action
        val cmd = when (recordedAction) {
            BloatAction.UNINSTALL -> "cmd package install-existing ${item.packageName}"
            BloatAction.DISABLE -> "pm enable --user 0 ${item.packageName}"
        }
        val (code, out) = bridge.execShell(cmd)
        val ok = code == 0 && !out.contains("error", ignoreCase = true)
        if (ok) {
            val history = getRemovedHistoryRaw()
                .filterNot { it == item.packageName || it.startsWith("${item.packageName}|") }
                .toSet()
            prefs.edit().putStringSet(removedKey, history).apply()
        }
        Pair(ok, out.ifBlank { if (ok) "Đã khôi phục ${item.label}" else "exit=$code" })
    }

    private suspend fun queryDevicePackageSnapshot(): DevicePackageSnapshot {
        val status = bridge.ensurePrivilegedReady(allowLocalFallback = false)
        if (status == ShizukuStatus.EMBEDDED_ADB_READY || status == ShizukuStatus.READY) {
            val script = """
                echo "__ALL__"
                pm list packages --user 0 2>/dev/null || pm list packages 2>/dev/null || true
                echo "__DISABLED__"
                pm list packages -d --user 0 2>/dev/null || pm list packages -d 2>/dev/null || true
                echo "__RUNNING__"
                dumpsys activity services 2>/dev/null | grep -o 'ServiceRecord{[^}]*' | head -n 500 || true
                true
            """.trimIndent()
            val (_, out) = bridge.execShell(script)
            if (out.contains("__ALL__")) {
                val (all, disabled, running) = parseDevicePackageSnapshotOutput(out)
                if (all.isNotEmpty()) {
                    return DevicePackageSnapshot(
                        installed = all,
                        disabled = disabled,
                        runningServices = running
                    )
                }
            }
        }
        val installed = HashSet<String>()
        val disabled = HashSet<String>()
        runCatching {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val activeList = pm.getInstalledPackages(0)
            for (pkgInfo in activeList) {
                installed.add(pkgInfo.packageName)
                if (pkgInfo.applicationInfo?.enabled == false) {
                    disabled.add(pkgInfo.packageName)
                }
            }
            @Suppress("DEPRECATION")
            val uninstalledList = pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            for (pkgInfo in uninstalledList) {
                if (installed.add(pkgInfo.packageName) && pkgInfo.applicationInfo?.enabled == false) {
                    disabled.add(pkgInfo.packageName)
                }
            }
        }
        return DevicePackageSnapshot(installed = installed, disabled = disabled, runningServices = emptySet())
    }

    private fun getRemovedHistoryRaw(): Set<String> {
        return prefs.getStringSet(removedKey, emptySet()).orEmpty()
    }

    private fun getRemovedHistoryMap(): Map<String, BloatAction> {
        val map = LinkedHashMap<String, BloatAction>()
        for (entry in getRemovedHistoryRaw()) {
            val parts = entry.split('|')
            val pkg = parts[0].trim()
            if (pkg.isEmpty()) continue
            val act = if (parts.size >= 2 && parts[1] == BloatAction.DISABLE.name) {
                BloatAction.DISABLE
            } else {
                BloatAction.UNINSTALL
            }
            map[pkg] = act
        }
        return map
    }

    companion object {
        // Hard safety allowlist: critical HyperOS, Xiaomi 17 Pro Max (rear display / HyperAI / IMS),
        // Android core, WebView, PermissionController, Google, and HyperVN packages can NEVER be removed
        val PROTECTED_CORE_PACKAGES: Set<String> = setOf(
            "android",
            "com.android.settings",
            "com.android.systemui",
            "miui.systemui.plugin",
            "com.miui.home",
            "com.miui.securitycenter",
            "com.lbe.security.miui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.miui.powerkeeper",
            "com.xiaomi.joyose",
            "com.android.thememanager",
            "com.miui.packageinstaller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.vending",
            "com.google.android.webview",
            "com.android.webview",
            "com.xiaomi.account",
            "com.xiaomi.finddevice",
            "com.xiaomi.xmsf",
            "com.xiaomi.simactivate.service",
            "com.miui.cloudservice",
            "com.miui.cloudbackup",
            "com.miui.notification",
            "com.miui.aod",
            "com.android.updater",
            "com.miui.rom",
            "com.miui.core",
            "miui.system",
            "com.xiaomi.subscreencenter",
            "com.miui.subscreen",
            "com.xiaomi.misubscreenui",
            "com.miui.aicr",
            "com.xiaomi.aicr",
            "com.xiaomi.hyperai",
            "com.milink.service",
            "com.xiaomi.mirror",
            "com.qualcomm.qti.ims",
            "org.codeaurora.ims",
            "com.android.nfc",
            "com.android.se",
            "com.android.bluetooth",
            "com.xiaomi.bluetooth",
            "com.android.camera",
            "com.miui.gallery",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.contacts",
            "com.android.mms",
            "com.htr.hypervn"
        )

        private val SERVICE_RECORD_REGEX = Regex("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/")

        private data class HeuristicRule(
            val pattern: Regex,
            val category: BloatCategory,
            val reason: String
        )

        private val HEURISTIC_RULES: List<HeuristicRule> = listOf(
            HeuristicRule(
                Regex("(?i)(adsolution|\\.msa\\.|analytics|telemetry|mstatservice|optinoverlay|bugreport|debug\\..*logger|appcloud|digitalturbine|ironsrc|aura\\.oobe)"),
                BloatCategory.JUNK_SERVICES,
                "Phát hiện quét sâu · Dịch vụ quảng cáo / gửi log nền"
            ),
            HeuristicRule(
                Regex("(?i)(appmanager|appinstaller|thirdappassistant|dmregservice|auto_?update)"),
                BloatCategory.INSTALLER_SERVICES,
                "Phát hiện quét sâu · Gói tự đẩy hoặc tự cập nhật app"
            ),
            HeuristicRule(
                Regex("(?i)(miui\\.hybrid|voiceassist|gamecenter|minigame|tinygame|fashiongallery)"),
                BloatCategory.XIAOMI_BLOAT,
                "Phát hiện quét sâu · Thành phần phụ / quảng cáo Xiaomi"
            ),
            HeuristicRule(
                Regex("(?i)^(com\\.(baidu|sogou|iflytek|taobao|pinduoduo|kuaishou|qiyi|youku|ximalaya|meituan|dianping|weibo|zhihu|unionpay|jingdong)\\.)"),
                BloatCategory.CHINA_APPS,
                "Phát hiện quét sâu · Ứng dụng hoặc SDK nội địa Trung Quốc"
            )
        )

        fun buildBatchRemoveScript(items: List<BloatwareItem>): String {
            return buildString {
                for (item in items) {
                    if (item.packageName in PROTECTED_CORE_PACKAGES) continue
                    val cmd = when (item.action) {
                        BloatAction.UNINSTALL -> "pm uninstall -k --user 0 ${item.packageName}"
                        BloatAction.DISABLE -> "pm disable-user --user 0 ${item.packageName}"
                    }
                    append("out=\$($cmd 2>&1); rc=\$?; ")
                    append("if [ \$rc -eq 0 ] && ! echo \"\$out\" | grep -Eqi '${ShellOutputGuard.SHELL_FAILURE_GREP_REGEX}'; then ")
                    append("echo \"__OK__|${item.packageName}\"; ")
                    append("else echo \"__FAIL__|${item.packageName}|\$(echo \"\$out\" | tr '\\n' ' ')\"; fi; ")
                }
            }.trim()
        }

        fun parseBatchRemoveOutput(
            output: String,
            items: List<BloatwareItem>,
            exitCode: Int = 0
        ): Pair<List<String>, List<Pair<String, String>>> {
            val succeeded = mutableListOf<String>()
            val failed = mutableListOf<Pair<String, String>>()
            val seen = HashSet<String>()

            output.lineSequence().forEach { line ->
                val t = line.trim()
                when {
                    t.startsWith("__OK__|") -> {
                        val pkg = t.removePrefix("__OK__|").trim()
                        if (pkg.isNotEmpty() && seen.add(pkg)) {
                            succeeded.add(pkg)
                        }
                    }
                    t.startsWith("__FAIL__|") -> {
                        val rest = t.removePrefix("__FAIL__|")
                        val pipe = rest.indexOf('|')
                        val pkg = if (pipe >= 0) rest.substring(0, pipe).trim() else rest.trim()
                        val msg = if (pipe >= 0) rest.substring(pipe + 1).trim() else ""
                        if (pkg.isNotEmpty() && seen.add(pkg)) {
                            failed.add(pkg to msg.ifBlank { "exit=$exitCode" })
                        }
                    }
                }
            }

            for (item in items) {
                if (item.packageName !in seen && item.packageName !in PROTECTED_CORE_PACKAGES) {
                    failed.add(item.packageName to "exit=$exitCode")
                }
            }
            return succeeded to failed
        }

        fun parseRunningServicePackages(dumpsysOutput: String): Set<String> {
            val result = HashSet<String>()
            SERVICE_RECORD_REGEX.findAll(dumpsysOutput).forEach { match ->
                val pkg = match.groupValues[1].trim()
                if (pkg.isNotEmpty() && pkg.contains('.')) {
                    result.add(pkg)
                }
            }
            return result
        }

        fun parseDevicePackageSnapshotOutput(out: String): Triple<Set<String>, Set<String>, Set<String>> {
            val normalized = out.replace("\r\n", "\n").replace("\r", "")
            val all = HashSet<String>()
            val disabled = HashSet<String>()
            val runningRaw = StringBuilder()
            var section = 0
            normalized.lineSequence().forEach { line ->
                val t = line.trim()
                when (t) {
                    "__ALL__" -> section = 1
                    "__DISABLED__" -> section = 2
                    "__RUNNING__" -> section = 3
                    else -> when (section) {
                        1 -> if (t.startsWith("package:")) {
                            t.removePrefix("package:").trim().takeIf { it.isNotEmpty() }?.let { all.add(it) }
                        }
                        2 -> if (t.startsWith("package:")) {
                            t.removePrefix("package:").trim().takeIf { it.isNotEmpty() }?.let { disabled.add(it) }
                        }
                        3 -> runningRaw.appendLine(t)
                    }
                }
            }
            return Triple(all, disabled, parseRunningServicePackages(runningRaw.toString()))
        }

        private val SAFE_USER_APP_PREFIXES = listOf(
            "com.zing.",
            "com.facebook.orca",
            "com.facebook.katana",
            "org.telegram.",
            "com.whatsapp",
            "com.tencent.mm"
        )

        fun detectHeuristicBloatPackages(
            installedPackages: Set<String>,
            knownCatalogPackages: Set<String>,
            runningServices: Set<String>,
            selfPackageName: String = "com.htr.hypervn",
            labelResolver: (String) -> String? = { null }
        ): List<BloatwareItem> {
            val hits = mutableListOf<BloatwareItem>()
            for (pkg in installedPackages) {
                if (pkg in knownCatalogPackages ||
                    pkg in PROTECTED_CORE_PACKAGES ||
                    pkg == selfPackageName ||
                    pkg.startsWith("com.android.") ||
                    pkg.startsWith("com.google.android.") ||
                    pkg.startsWith("android.") ||
                    SAFE_USER_APP_PREFIXES.any { pkg.startsWith(it) }
                ) {
                    continue
                }
                val rule = HEURISTIC_RULES.firstOrNull { it.pattern.containsMatchIn(pkg) } ?: continue
                val resolvedLabel = labelResolver(pkg)
                val displayLabel = if (!resolvedLabel.isNullOrBlank()) {
                    "$resolvedLabel (quét sâu)"
                } else {
                    "${pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }} (quét sâu)"
                }
                hits.add(
                    BloatwareItem(
                        packageName = pkg,
                        label = displayLabel,
                        category = rule.category,
                        action = BloatAction.DISABLE,
                        riskLevel = BloatRiskLevel.MODERATE,
                        reason = rule.reason,
                        installed = true,
                        disabledOnDevice = false,
                        runningInBackground = pkg in runningServices,
                        detectedByDeepScan = true,
                        removedByHyperVi = false
                    )
                )
            }
            return hits
        }
    }
}
