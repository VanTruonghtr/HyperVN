package com.hypervi.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import com.hypervi.app.BuildConfig
import com.hypervi.app.adb.EmbeddedAdbManager
import com.hypervi.app.data.AppPreferencesStore
import com.hypervi.app.model.ShizukuStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File

/**
 * Unified privileged I/O & shell bridge with automatic priority routing:
 * 1) Built-in Wireless ADB (EmbeddedAdbManager — zero external Shizuku app required!)
 * 2) External Shizuku UserService (auto-used if Shizuku is already active)
 * 3) Transparent local fallback for AOSP emulator testing
 */
class FileAccessBridge(private val context: Context) {

    private val embeddedAdbDelegate = lazy { EmbeddedAdbManager.getInstance(context) }
    val embeddedAdb: EmbeddedAdbManager get() = embeddedAdbDelegate.value
    private val reconnectMutex = Mutex()
    @Volatile
    private var lastFailedReconnectMs: Long = 0L

    private fun isEmbeddedAdbActive(): Boolean {
        if (!embeddedAdbDelegate.isInitialized()) return false
        return try {
            embeddedAdbDelegate.value.isConnectedSafe()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Transparently restores a dropped Embedded ADB socket (e.g. after screen lock or app switch
     * on HyperOS 4) before routing shell or theme file operations, with a 2.5s cooldown on failure.
     */
    private suspend fun ensureEmbeddedAdbActiveIfPaired(): Boolean {
        if (isEmbeddedAdbActive()) return true
        // If external Shizuku is already active and granted, let Shizuku handle it
        val shizukuReady = runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (shizukuReady) return false

        val prefs = AppPreferencesStore(context)
        if (!prefs.hasEverPairedAdb()) return false

        val now = System.currentTimeMillis()
        if (now - lastFailedReconnectMs < 2_500L) return false

        return reconnectMutex.withLock {
            if (isEmbeddedAdbActive()) return@withLock true
            val nowLocked = System.currentTimeMillis()
            if (nowLocked - lastFailedReconnectMs < 2_500L) return@withLock false
            val ok = runCatching {
                embeddedAdb.tryAutoReconnect(prefs.getLastAdbConnectPort())
            }.getOrDefault(false)
            if (!ok) {
                lastFailedReconnectMs = System.currentTimeMillis()
            }
            ok
        }
    }

    private fun canUseDirectLocalIo(path: String): Boolean {
        val norm = path.replace('\\', '/')
        if (norm.startsWith("/Android/data/com.android.thememanager") ||
            norm.contains("/Android/data/com.android.thememanager/") ||
            norm.startsWith("/data/system/") ||
            norm.startsWith("/data/user/0/com.android.thememanager") ||
            norm.startsWith("/data/media/0/Android/data/com.android.thememanager")
        ) {
            return false
        }
        return true
    }

    @Volatile
    private var boundService: IThemeFileService? = null

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, ThemeFileUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("theme_io")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private var pendingConnection: CompletableDeferred<IThemeFileService?>? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val iface = if (service != null && service.pingBinder()) {
                IThemeFileService.Stub.asInterface(service)
            } else {
                null
            }
            boundService = iface
            pendingConnection?.complete(iface)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundService = null
        }
    }

    fun isShizukuAppInstalled(): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    "moe.shizuku.privileged.api",
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            }
            true
        }.getOrDefault(false)
    }

    fun queryShizukuStatus(allowLocalFallback: Boolean): ShizukuStatus {
        if (isEmbeddedAdbActive()) {
            return ShizukuStatus.EMBEDDED_ADB_READY
        }
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (binderAlive) {
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            return if (granted) ShizukuStatus.READY else ShizukuStatus.PERMISSION_REQUIRED
        }
        if (allowLocalFallback && hasAnyLocalDataRoot()) {
            return ShizukuStatus.LOCAL_FALLBACK
        }
        return if (isShizukuAppInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
    }

    fun hasPrivilegedShell(): Boolean {
        val st = queryShizukuStatus(allowLocalFallback = false)
        return st == ShizukuStatus.EMBEDDED_ADB_READY || st == ShizukuStatus.READY
    }

    suspend fun ensurePrivilegedReady(allowLocalFallback: Boolean = false): ShizukuStatus {
        ensureEmbeddedAdbActiveIfPaired()
        return queryShizukuStatus(allowLocalFallback)
    }

    data class ThemeRootProbe(
        val root: String,
        val metaExists: Boolean,
        val mrmCount: Int,
        val parentExists: Boolean
    )

    suspend fun probeThemeDataRoots(candidates: List<String>): List<ThemeRootProbe> = withContext(Dispatchers.IO) {
        val status = ensurePrivilegedReady(allowLocalFallback = false)
        val privileged = status == ShizukuStatus.EMBEDDED_ADB_READY || status == ShizukuStatus.READY
        if (privileged) {
            val script = buildString {
                for (c in candidates) {
                    val q = EmbeddedAdbManager.shellQuote(c)
                    val parent = c.substringBefore("/MIUI/theme/.data")
                    val qp = EmbeddedAdbManager.shellQuote(parent)
                    append("m=0; cnt=0; p=0; ")
                    append("if [ -d $q/meta/theme ]; then m=1; cnt=\$(find $q/meta/theme -maxdepth 2 -type f -name '*.mrm' 2>/dev/null | wc -l | tr -d ' '); fi; ")
                    append("if [ -d $qp ]; then p=1; fi; ")
                    append("printf '__PROBE__|%s|%s|%s|%s\\n' $q \"\$m\" \"\$cnt\" \"\$p\"; ")
                }
                append("true")
            }
            val (_, out) = if (isEmbeddedAdbActive()) {
                embeddedAdb.execShell(script, timeoutMs = 15_000L)
            } else {
                execShell(script)
            }
            val probes = parseThemeRootProbes(out)
            if (probes.isNotEmpty()) return@withContext probes
        }

        candidates.mapNotNull { candidate ->
            if (!canUseDirectLocalIo(candidate)) return@mapNotNull null
            val metaDir = File(candidate, "meta/theme")
            val metaExists = metaDir.isDirectory
            val count = if (metaExists && metaDir.canRead()) {
                metaDir.listFiles()?.count { it.isFile && it.name.endsWith(".mrm", ignoreCase = true) } ?: 0
            } else 0
            val parent = candidate.substringBefore("/MIUI/theme/.data")
            ThemeRootProbe(
                root = candidate,
                metaExists = metaExists,
                mrmCount = count,
                parentExists = parent != candidate && File(parent).isDirectory
            )
        }
    }

    fun requestShizukuPermission(requestCode: Int = 1001): Boolean {
        return runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(requestCode)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    suspend fun ensureBoundService(): IThemeFileService? = withContext(Dispatchers.IO) {
        val current = boundService
        if (current != null && runCatching { current.asBinder().pingBinder() }.getOrDefault(false)) {
            return@withContext current
        }
        if (queryShizukuStatus(allowLocalFallback = false) != ShizukuStatus.READY) {
            return@withContext null
        }
        val deferred = CompletableDeferred<IThemeFileService?>()
        pendingConnection = deferred
        runCatching {
            Shizuku.bindUserService(userServiceArgs, connection)
        }.onFailure {
            deferred.complete(null)
        }
        withTimeoutOrNull(4000L) { deferred.await() }
    }

    fun unbind() {
        if (embeddedAdbDelegate.isInitialized()) {
            runCatching { embeddedAdbDelegate.value.stopMdnsDiscovery() }
        }
        runCatching {
            if (boundService != null) {
                Shizuku.unbindUserService(userServiceArgs, connection, true)
                boundService = null
            }
        }
    }

    suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.exists(path)
        val svc = ensureBoundService()
        if (svc != null) {
            runCatching { svc.exists(path) }.getOrDefault(false)
        } else {
            canUseDirectLocalIo(path) && File(path).exists()
        }
    }

    suspend fun isDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.isDirectory(path)
        val svc = ensureBoundService()
        if (svc != null) {
            runCatching { svc.isDirectory(path) }.getOrDefault(false)
        } else {
            canUseDirectLocalIo(path) && File(path).isDirectory
        }
    }

    suspend fun listFiles(dirPath: String): List<String> = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.listFiles(dirPath)
        val svc = ensureBoundService()
        if (svc != null) {
            runCatching { svc.listFiles(dirPath)?.toList().orEmpty() }.getOrDefault(emptyList())
        } else if (canUseDirectLocalIo(dirPath)) {
            File(dirPath).listFiles()?.map { it.absolutePath }?.sorted().orEmpty()
        } else {
            emptyList()
        }
    }

    suspend fun readFile(path: String): ByteArray? = withContext(Dispatchers.IO) {
        if (canUseDirectLocalIo(path)) {
            val file = File(path)
            if (file.isFile && file.canRead()) {
                val direct = runCatching { file.readBytes() }.getOrNull()
                if (direct != null) return@withContext direct
            }
        }
        if (ensureEmbeddedAdbActiveIfPaired()) {
            val fromAdb = embeddedAdb.readFile(path)
            if (fromAdb != null) return@withContext fromAdb
        }
        val svc = ensureBoundService()
        if (svc != null) {
            val fromBinder = runCatching { svc.readFile(path) }.getOrNull()
            if (fromBinder != null) return@withContext fromBinder
            val extDir = context.getExternalFilesDir(null)
            if (extDir != null) {
                extDir.mkdirs()
                val staged = File(extDir, "shizuku_read_${System.nanoTime()}.tmp")
                try {
                    val copied = runCatching { svc.copyFile(path, staged.absolutePath) }.getOrDefault(false)
                    if (copied && staged.isFile && staged.canRead() && staged.length() <= 64L * 1024L * 1024L) {
                        return@withContext staged.readBytes()
                    }
                } catch (_: Throwable) {
                    // Fall through to null
                } finally {
                    runCatching { if (staged.exists()) staged.delete() }
                }
            }
        }
        null
    }

    suspend fun readTextFile(path: String): String? = withContext(Dispatchers.IO) {
        readFile(path)?.toString(Charsets.UTF_8)?.let { return@withContext it }
        if (ensureEmbeddedAdbActiveIfPaired()) {
            embeddedAdb.readTextFile(path)?.let { return@withContext it }
        }
        if (ensureBoundService() != null) {
            val (code, out) = execShell("cat ${EmbeddedAdbManager.shellQuote(path)} 2>/dev/null")
            if (code == 0 && out.isNotEmpty()) return@withContext out
        }
        null
    }

    suspend fun writeFileAtomic(destPath: String, data: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.writeFileAtomic(destPath, data)
        val svc = ensureBoundService()
        if (svc != null) {
            runCatching { svc.writeFileAtomic(destPath, data) }.getOrDefault(false)
        } else if (canUseDirectLocalIo(destPath)) {
            runCatching {
                val dest = File(destPath)
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, "${dest.name}.hypervi-tmp")
                tmp.writeBytes(data)
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    dest.writeBytes(data)
                    tmp.delete()
                }
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }

    suspend fun copyFile(srcPath: String, destPath: String): Boolean = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.copyFile(srcPath, destPath)
        val svc = ensureBoundService()
        if (svc != null) {
            runCatching { svc.copyFile(srcPath, destPath) }.getOrDefault(false)
        } else if (canUseDirectLocalIo(srcPath) && canUseDirectLocalIo(destPath)) {
            runCatching {
                val src = File(srcPath)
                if (!src.isFile) return@runCatching false
                val dest = File(destPath)
                dest.parentFile?.mkdirs()
                src.copyTo(dest, overwrite = true)
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }

    suspend fun deleteFile(path: String): Boolean = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.deleteFile(path)
        val svc = ensureBoundService()
        if (svc != null) {
            val raw = runCatching { svc.execShell("rm -f ${EmbeddedAdbManager.shellQuote(path)}") }.getOrElse { "EXIT=-1" }
            parseShellResult(raw).first == 0
        } else if (canUseDirectLocalIo(path)) {
            runCatching {
                val f = File(path)
                !f.exists() || f.delete()
            }.getOrDefault(false)
        } else {
            false
        }
    }

    suspend fun deleteDirectoryRecursive(dirPath: String): Boolean = withContext(Dispatchers.IO) {
        val norm = dirPath.replace('\\', '/').trimEnd('/')
        if (norm.contains("..") || norm.isEmpty()) return@withContext false
        val extRoot = context.getExternalFilesDir(null)?.absolutePath?.replace('\\', '/')?.trimEnd('/')
        val cacheRoot = context.cacheDir?.absolutePath?.replace('\\', '/')?.trimEnd('/')
        val underAllBackup = norm.startsWith("/storage/emulated/0/MIUI/backup/AllBackup/") &&
            norm.removePrefix("/storage/emulated/0/MIUI/backup/AllBackup/").isNotBlank()
        val underAppExt = extRoot != null && norm.startsWith("$extRoot/")
        val underAppCache = cacheRoot != null && norm.startsWith("$cacheRoot/")
        if (!underAllBackup && !underAppExt && !underAppCache) return@withContext false

        if (canUseDirectLocalIo(norm)) {
            val localOk = runCatching {
                val dir = File(norm)
                !dir.exists() || dir.deleteRecursively()
            }.getOrDefault(false)
            if (localOk) return@withContext true
        }
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.deleteDirectoryRecursive(norm)
        val svc = ensureBoundService()
        if (svc != null) {
            val raw = runCatching { svc.execShell("rm -rf ${EmbeddedAdbManager.shellQuote(norm)}") }.getOrElse { "EXIT=-1" }
            return@withContext parseShellResult(raw).first == 0
        }
        false
    }

    suspend fun tryAutoReconnectEmbeddedAdb(lastPort: Int? = null): Boolean = withContext(Dispatchers.IO) {
        val ok = runCatching {
            embeddedAdb.tryAutoReconnect(lastPort)
        }.getOrDefault(false)
        if (ok) {
            lastFailedReconnectMs = 0L
        }
        ok
    }

    suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.fileSize(path)
        val svc = ensureBoundService()
        if (svc != null) {
            runCatching { svc.fileSize(path) }.getOrDefault(0L)
        } else if (canUseDirectLocalIo(path)) {
            val f = File(path)
            if (f.isFile) f.length() else 0L
        } else {
            0L
        }
    }

    suspend fun fileSizeAndSha1(path: String): Pair<Long, String>? = withContext(Dispatchers.IO) {
        if (canUseDirectLocalIo(path)) {
            val f = File(path)
            if (f.isFile && f.canRead()) {
                val computed = runCatching {
                    val md = java.security.MessageDigest.getInstance("SHA-1")
                    val buf = ByteArray(64 * 1024)
                    f.inputStream().use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            md.update(buf, 0, r)
                        }
                    }
                    f.length() to md.digest().joinToString("") { "%02x".format(it) }
                }.getOrNull()
                if (computed != null) return@withContext computed
            }
        }
        if (ensureEmbeddedAdbActiveIfPaired()) return@withContext embeddedAdb.fileSizeAndSha1(path)
        val svc = ensureBoundService()
        if (svc != null) {
            val q = EmbeddedAdbManager.shellQuote(path)
            val raw = runCatching {
                svc.execShell(
                    "sz=\$(stat -c %s $q 2>/dev/null || wc -c < $q); " +
                        "h=\$(sha1sum $q 2>/dev/null | cut -d' ' -f1); " +
                        "printf '%s|%s\\n' \"\$sz\" \"\$h\""
                )
            }.getOrElse { return@withContext null }
            val (code, out) = parseShellResult(raw)
            if (code != 0) return@withContext null
            val line = out.lineSequence().map { it.trim() }.lastOrNull { it.contains('|') } ?: return@withContext null
            val pipe = line.lastIndexOf('|')
            val size = line.substring(0, pipe).trim().toLongOrNull() ?: return@withContext null
            val sha1 = line.substring(pipe + 1).trim().lowercase()
            if (size < 0L || sha1.length != 40 || !sha1.all { it in '0'..'9' || it in 'a'..'f' }) return@withContext null
            return@withContext size to sha1
        }
        null
    }

    suspend fun pullFileToLocal(srcPath: String, destFile: File): Boolean = withContext(Dispatchers.IO) {
        if (canUseDirectLocalIo(srcPath)) {
            val direct = File(srcPath)
            if (direct.isFile && direct.canRead()) {
                val ok = runCatching {
                    destFile.parentFile?.mkdirs()
                    direct.inputStream().use { input ->
                        destFile.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                    true
                }.getOrDefault(false)
                if (ok) return@withContext true
            }
        }
        if (ensureEmbeddedAdbActiveIfPaired()) {
            return@withContext embeddedAdb.pullFileToLocal(srcPath, destFile)
        }
        val svc = ensureBoundService()
        if (svc != null) {
            val extDir = context.getExternalFilesDir(null) ?: return@withContext false
            extDir.mkdirs()
            val staged = File(extDir, "shizuku_pull_${System.nanoTime()}.tmp")
            return@withContext try {
                val copied = runCatching { svc.copyFile(srcPath, staged.absolutePath) }.getOrDefault(false)
                if (!copied || !staged.isFile) return@withContext false
                destFile.parentFile?.mkdirs()
                if (destFile.exists()) destFile.delete()
                if (staged.parentFile == destFile.parentFile && staged.renameTo(destFile)) {
                    true
                } else {
                    staged.inputStream().use { input ->
                        destFile.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                    true
                }
            } catch (_: Throwable) {
                false
            } finally {
                runCatching { if (staged.exists()) staged.delete() }
            }
        }
        false
    }

    suspend fun pushLocalFileAtomic(srcFile: File, destPath: String): Boolean = withContext(Dispatchers.IO) {
        if (!srcFile.isFile) return@withContext false
        if (canUseDirectLocalIo(destPath)) {
            val ok = runCatching {
                val dest = File(destPath)
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, "${dest.name}.hypervi-tmp")
                srcFile.inputStream().use { input ->
                    tmp.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    srcFile.inputStream().use { input ->
                        dest.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                    tmp.delete()
                }
                true
            }.getOrDefault(false)
            if (ok) return@withContext true
        }
        if (ensureEmbeddedAdbActiveIfPaired()) {
            return@withContext embeddedAdb.pushLocalFileAtomic(srcFile, destPath)
        }
        val svc = ensureBoundService()
        if (svc != null) {
            val parent = File(destPath).parent ?: return@withContext false
            val tmpBin = "$destPath.hypervi-tmp"
            val extDir = context.getExternalFilesDir(null) ?: return@withContext false
            extDir.mkdirs()
            val srcCanonical = runCatching { srcFile.canonicalPath }.getOrDefault(srcFile.absolutePath)
            val extCanonical = runCatching { extDir.canonicalPath }.getOrDefault(extDir.absolutePath)
            val needsStage = !srcCanonical.startsWith(extCanonical)
            val staged = if (needsStage) File(extDir, "shizuku_push_${System.nanoTime()}.tmp") else srcFile
            return@withContext try {
                if (needsStage) {
                    srcFile.inputStream().use { input ->
                        staged.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                }
                staged.setReadable(true, false)
                val qParent = EmbeddedAdbManager.shellQuote(parent)
                val qStaged = EmbeddedAdbManager.shellQuote(staged.absolutePath)
                val qTmp = EmbeddedAdbManager.shellQuote(tmpBin)
                val qDest = EmbeddedAdbManager.shellQuote(destPath)
                val raw = runCatching {
                    svc.execShell(
                        "mkdir -p $qParent && { chmod 775 $qParent 2>/dev/null || true; } " +
                            "&& (cp -f $qStaged $qTmp 2>/dev/null || cat $qStaged > $qTmp 2>/dev/null) " +
                            "&& { chmod 664 $qTmp 2>/dev/null || true; } " +
                            "&& mv -f $qTmp $qDest"
                    )
                }.getOrElse { "EXIT=-1" }
                parseShellResult(raw).first == 0
            } catch (_: Throwable) {
                false
            } finally {
                if (needsStage) {
                    runCatching { staged.delete() }
                }
            }
        }
        false
    }

    suspend fun execShell(command: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        if (ensureEmbeddedAdbActiveIfPaired()) {
            return@withContext embeddedAdb.execShell(command)
        }
        val svc = ensureBoundService()
        if (svc != null) {
            val raw = runCatching { svc.execShell(command) }.getOrElse { "EXIT=-1\n${it.message}" }
            parseShellResult(raw)
        } else {
            Pair(-1, "Cần kết nối ADB tích hợp hoặc Shizuku (UID 2000) để chạy: $command")
        }
    }

    fun getAppMockDataRoot(): File {
        return File(context.getExternalFilesDir(null) ?: context.filesDir, "mock_miui_theme/.data")
    }

    fun hasAllFilesPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    private fun hasAnyLocalDataRoot(): Boolean {
        val candidates = listOf(
            "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data",
            "/sdcard/Android/data/com.android.thememanager/files/MIUI/theme/.data",
            getAppMockDataRoot().absolutePath
        )
        return candidates.any { path ->
            val metaDir = File(path, "meta/theme")
            metaDir.isDirectory && metaDir.canRead()
        }
    }

    data class BatchedMrmFile(
        val path: String,
        val mtimeSec: Long,
        val content: String
    )

    suspend fun batchReadMrmFiles(metaThemeDir: String): List<BatchedMrmFile> = withContext(Dispatchers.IO) {
        val useAdb = ensureEmbeddedAdbActiveIfPaired()
        if (useAdb || hasPrivilegedShell()) {
            val q = EmbeddedAdbManager.shellQuote(metaThemeDir)
            val cmd = "files=\$(find $q -maxdepth 2 -type f -name '*.mrm' 2>/dev/null)\n" +
                "if [ -n \"\$files\" ]; then\n" +
                "  echo \"\$files\" | while IFS= read -r f; do\n" +
                "    [ -f \"\$f\" ] || continue\n" +
                "    mt=\$(stat -c %Y \"\$f\" 2>/dev/null || echo 0)\n" +
                "    printf '\\n$MRM_BATCH_MARKER%s|%s\\n' \"\$f\" \"\$mt\"\n" +
                "    cat \"\$f\" 2>/dev/null\n" +
                "  done\n" +
                "else\n" +
                "  for f in $q/*.mrm; do\n" +
                "    [ -f \"\$f\" ] || continue\n" +
                "    mt=\$(stat -c %Y \"\$f\" 2>/dev/null || echo 0)\n" +
                "    printf '\\n$MRM_BATCH_MARKER%s|%s\\n' \"\$f\" \"\$mt\"\n" +
                "    cat \"\$f\" 2>/dev/null\n" +
                "  done\n" +
                "fi\n" +
                "true"
            val (_, out) = if (useAdb || isEmbeddedAdbActive()) {
                embeddedAdb.execShell(cmd, timeoutMs = 25_000L)
            } else {
                execShell(cmd)
            }
            if (out.contains(MRM_BATCH_MARKER)) {
                return@withContext parseBatchedMrmOutput(out)
            }
            return@withContext emptyList()
        }
        val dir = File(metaThemeDir)
        if (!dir.isDirectory) return@withContext emptyList()
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".mrm", ignoreCase = true) && it.canRead() }
            ?.sortedBy { it.name }
            ?.mapNotNull { file ->
                runCatching {
                    BatchedMrmFile(
                        path = file.absolutePath,
                        mtimeSec = file.lastModified() / 1000L,
                        content = file.readText(Charsets.UTF_8)
                    )
                }.getOrNull()
            }
            .orEmpty()
    }

    suspend fun batchMrcFileSizes(dataRoot: String): Map<String, Long> = withContext(Dispatchers.IO) {
        val useAdb = ensureEmbeddedAdbActiveIfPaired()
        if (useAdb || hasPrivilegedShell()) {
            val q = EmbeddedAdbManager.shellQuote(dataRoot)
            val cmd = "find $q/content -maxdepth 3 -type f -name '*.mrc' -exec stat -c '%n|%s' {} + 2>/dev/null || " +
                "stat -c '%n|%s' $q/content/*/*.mrc 2>/dev/null || true"
            val (_, out) = if (useAdb || isEmbeddedAdbActive()) {
                embeddedAdb.execShell(cmd, timeoutMs = 15_000L)
            } else {
                execShell(cmd)
            }
            if (out.isNotBlank()) {
                return@withContext parseBatchedSizeOutput(out)
            }
            return@withContext emptyMap()
        }
        val contentDir = File(dataRoot, "content")
        if (!contentDir.isDirectory) return@withContext emptyMap()
        val sizes = HashMap<String, Long>()
        contentDir.listFiles()?.filter { it.isDirectory }?.forEach { subDir ->
            subDir.listFiles()?.filter { it.isFile && it.name.endsWith(".mrc", ignoreCase = true) }?.forEach { mrc ->
                sizes[mrc.absolutePath] = mrc.length()
                sizes[mrc.absolutePath.replace('\\', '/')] = mrc.length()
            }
        }
        sizes
    }

    private fun parseShellResult(raw: String): Pair<Int, String> {
        val firstNewline = raw.indexOf('\n')
        val header = if (firstNewline >= 0) raw.substring(0, firstNewline) else raw
        val body = if (firstNewline >= 0) raw.substring(firstNewline + 1) else ""
        val code = header.removePrefix("EXIT=").trim().toIntOrNull() ?: -1
        return Pair(code, body.trim())
    }

    companion object {
        const val MRM_BATCH_MARKER = "__HV_MRM_SEP__"

        fun parseThemeRootProbes(raw: String): List<ThemeRootProbe> {
            val cleaned = raw.replace("\r\n", "\n").replace("\r", "")
            val list = mutableListOf<ThemeRootProbe>()
            cleaned.lineSequence().forEach { line ->
                val t = line.trim()
                if (!t.startsWith("__PROBE__|")) return@forEach
                val parts = t.removePrefix("__PROBE__|").split('|')
                if (parts.size < 4) return@forEach
                val root = parts[0].trim()
                if (root.isEmpty()) return@forEach
                list.add(
                    ThemeRootProbe(
                        root = root,
                        metaExists = parts[1].trim() == "1",
                        mrmCount = parts[2].trim().toIntOrNull() ?: 0,
                        parentExists = parts[3].trim() == "1"
                    )
                )
            }
            return list
        }

        fun parseBatchedMrmOutput(raw: String): List<BatchedMrmFile> {
            val normalized = raw.replace("\r\n", "\n").replace("\r", "")
            val results = mutableListOf<BatchedMrmFile>()
            val chunks = normalized.split(MRM_BATCH_MARKER)
            for (i in 1 until chunks.size) {
                val chunk = chunks[i]
                val nl = chunk.indexOf('\n')
                if (nl < 0) continue
                val header = chunk.substring(0, nl).trim()
                val pipeIdx = header.lastIndexOf('|')
                val path = if (pipeIdx >= 0) header.substring(0, pipeIdx).trim() else header
                val mtime = if (pipeIdx >= 0) header.substring(pipeIdx + 1).trim().toLongOrNull() ?: 0L else 0L
                val content = chunk.substring(nl + 1).trim()
                if (path.isNotEmpty() && content.isNotEmpty()) {
                    results.add(BatchedMrmFile(path = path, mtimeSec = mtime, content = content))
                }
            }
            return results
        }

        fun parseBatchedSizeOutput(raw: String): Map<String, Long> {
            val normalized = raw.replace("\r\n", "\n").replace("\r", "")
            val map = HashMap<String, Long>()
            normalized.lineSequence().forEach { line ->
                val trimmed = line.trim()
                val pipe = trimmed.lastIndexOf('|')
                if (pipe <= 0) return@forEach
                val path = trimmed.substring(0, pipe).trim()
                val size = trimmed.substring(pipe + 1).trim().toLongOrNull() ?: return@forEach
                map[path] = size
            }
            return map
        }
    }
}
