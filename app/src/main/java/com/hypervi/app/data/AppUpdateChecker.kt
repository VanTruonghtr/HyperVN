package com.hypervi.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases (or a compatible JSON endpoint) for newer HyperVN builds.
 */
object AppUpdateChecker {

    const val DEFAULT_RELEASES_API = "https://api.github.com/repos/VanTruonghtr/HyperVN/releases/latest"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000

    data class AppUpdateResult(
        val currentVersion: String,
        val latestVersion: String? = null,
        val hasUpdate: Boolean = false,
        val releaseUrl: String? = null,
        val releaseNotes: String? = null,
        val statusMessage: String
    )

    suspend fun checkLatestRelease(
        currentVersion: String,
        apiUrl: String = DEFAULT_RELEASES_API
    ): AppUpdateResult = withContext(Dispatchers.IO) {
        val conn = runCatching {
            (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "HyperVN/$currentVersion")
            }
        }.getOrElse { err ->
            return@withContext AppUpdateResult(
                currentVersion = currentVersion,
                statusMessage = "Không tạo được kết nối kiểm tra cập nhật (${err.message ?: "lỗi mạng"})"
            )
        }

        try {
            val code = conn.responseCode
            if (code == 404) {
                return@withContext AppUpdateResult(
                    currentVersion = currentVersion,
                    latestVersion = currentVersion,
                    hasUpdate = false,
                    statusMessage = "Đang dùng bản mới nhất HyperVN v$currentVersion (chưa có bản phát hành công khai mới hơn)"
                )
            }
            if (code !in 200..299) {
                return@withContext AppUpdateResult(
                    currentVersion = currentVersion,
                    statusMessage = "Chưa kiểm tra được phiên bản mới (HTTP $code)"
                )
            }

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseReleaseJson(body, currentVersion)
        } catch (err: Exception) {
            AppUpdateResult(
                currentVersion = currentVersion,
                statusMessage = "Không kết nối được máy chủ cập nhật (${err.message ?: "ngoại tuyến"})"
            )
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Parses a GitHub Releases API JSON payload and prefers the direct signed `.apk`
     * asset download URL over the HTML release page for 1-tap OTA updates.
     */
    fun parseReleaseJson(body: String, currentVersion: String): AppUpdateResult {
        val json = JSONObject(body)
        val rawTag = json.optString("tag_name", "").trim()
        val htmlUrl = json.optString("html_url", "").trim().ifBlank { null }
        val notes = json.optString("body", "").trim().ifBlank { null }

        if (rawTag.isBlank()) {
            return AppUpdateResult(
                currentVersion = currentVersion,
                statusMessage = "Phản hồi cập nhật không chứa số phiên bản"
            )
        }

        var apkDownloadUrl: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim()
                val dlUrl = asset.optString("browser_download_url", "").trim()
                if (name.endsWith(".apk", ignoreCase = true) && dlUrl.isNotBlank()) {
                    apkDownloadUrl = dlUrl
                    break
                }
            }
        }

        val normalizedLatest = rawTag.removePrefix("v").removePrefix("V")
        val newer = isNewerVersion(normalizedLatest, currentVersion)
        return AppUpdateResult(
            currentVersion = currentVersion,
            latestVersion = normalizedLatest,
            hasUpdate = newer,
            releaseUrl = apkDownloadUrl ?: htmlUrl,
            releaseNotes = notes,
            statusMessage = if (newer) {
                "Đã có bản HyperVN v$normalizedLatest (hiện tại v$currentVersion)"
            } else {
                "Bạn đang dùng phiên bản mới nhất (v$currentVersion)"
            }
        )
    }

    /**
     * Compares dot-separated semantic versions (ignoring optional "v" prefix and suffixes like "-beta").
     */
    fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
        val remoteParts = parseNumericParts(remoteVersion)
        val currentParts = parseNumericParts(currentVersion)
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseNumericParts(raw: String): List<Int> {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .split('.')
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    }
}
