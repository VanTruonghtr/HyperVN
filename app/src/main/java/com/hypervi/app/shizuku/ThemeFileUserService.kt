package com.hypervi.app.shizuku

import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Runs inside the Shizuku UserService process (UID 2000 shell) so HyperVi can read and write
 * /storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/
 * directly via Java File API without spawning slow sub-shells for every byte.
 */
@Keep
class ThemeFileUserService : IThemeFileService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exists(path: String): Boolean {
        return File(path).exists()
    }

    override fun isDirectory(path: String): Boolean {
        return File(path).isDirectory
    }

    override fun listFiles(dirPath: String): Array<String> {
        val dir = File(dirPath)
        val children = dir.listFiles() ?: return emptyArray()
        return children.map { it.absolutePath }.sorted().toTypedArray()
    }

    override fun readFile(path: String): ByteArray? {
        val file = File(path)
        if (!file.isFile || !file.canRead()) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    override fun writeFileAtomic(destPath: String, data: ByteArray?): Boolean {
        if (data == null) return false
        return runCatching {
            val dest = File(destPath)
            dest.parentFile?.let { parent ->
                parent.mkdirs()
                parent.setReadable(true, false)
                parent.setExecutable(true, false)
            }
            val tmp = File(dest.parentFile, "${dest.name}.hypervi-tmp")
            tmp.writeBytes(data)
            tmp.setReadable(true, false)
            if (dest.exists() && !dest.delete()) {
                // Fallback overwrite directly if delete refused
                dest.writeBytes(data)
                dest.setReadable(true, false)
                tmp.delete()
                return@runCatching true
            }
            if (!tmp.renameTo(dest)) {
                dest.writeBytes(data)
                tmp.delete()
            }
            dest.setReadable(true, false)
            true
        }.getOrDefault(false)
    }

    override fun copyFile(srcPath: String, destPath: String): Boolean {
        return runCatching {
            val src = File(srcPath)
            if (!src.isFile) return@runCatching false
            val dest = File(destPath)
            dest.parentFile?.let { parent ->
                parent.mkdirs()
                parent.setReadable(true, false)
                parent.setExecutable(true, false)
            }
            src.copyTo(dest, overwrite = true)
            dest.setReadable(true, false)
            true
        }.getOrDefault(false)
    }

    override fun mkdirs(dirPath: String): Boolean {
        val dir = File(dirPath)
        return dir.exists() || dir.mkdirs()
    }

    override fun fileSize(path: String): Long {
        val file = File(path)
        return if (file.isFile) file.length() else 0L
    }

    override fun execShell(command: String): String {
        return runCatching {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val code = process.waitFor()
            "EXIT=$code\n$output".trim()
        }.getOrElse { err ->
            "EXIT=-1\n${err.message ?: "Lỗi thực thi shell"}"
        }
    }
}
