package com.hypervi.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads external Vietnamese localization packs (.xml / .zip) over HTTPS
 * with a strict size limit and optional SHA-256 verification.
 */
object OtaPackUpdater {

    const val DEFAULT_OTA_PACK_URL =
        "https://github.com/VanTruonghtr/HyperVN/releases/latest/download/hypervn-vi-pack.zip"
    private const val MAX_PACK_BYTES = 15 * 1024 * 1024 // 15 MB safety cap
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000

    data class DownloadedPack(
        val bytes: ByteArray,
        val fileName: String,
        val sha256: String
    )

    suspend fun downloadPack(
        url: String,
        expectedSha256: String? = null
    ): Result<DownloadedPack> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = url.trim()
            require(trimmed.startsWith("https://", ignoreCase = true)) {
                "Chỉ hỗ trợ tải gói ngôn ngữ từ đường dẫn HTTPS an toàn"
            }

            val conn = (URL(trimmed).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept", "application/zip, application/xml, text/xml, */*")
                setRequestProperty("User-Agent", "HyperVN-OTA/2.2")
            }

            val bytes = try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Máy chủ trả về mã lỗi HTTP $code")
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                conn.inputStream.use { input ->
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_PACK_BYTES) {
                            throw IllegalStateException("Tệp gói ngôn ngữ vượt quá giới hạn 15 MB")
                        }
                        out.write(buf, 0, read)
                    }
                }
                out.toByteArray()
            } finally {
                conn.disconnect()
            }

            require(bytes.isNotEmpty()) { "Tệp tải về rỗng" }

            val actualHash = sha256Hex(bytes)
            if (!expectedSha256.isNullOrBlank()) {
                require(verifySha256(bytes, expectedSha256)) {
                    "Mã kiểm tra SHA-256 không khớp (nhận ${actualHash.take(12)}...)"
                }
            }

            val inferredName = trimmed.substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('/')
                .ifBlank { "ota_pack.zip" }

            DownloadedPack(
                bytes = bytes,
                fileName = inferredName,
                sha256 = actualHash
            )
        }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifySha256(bytes: ByteArray, expectedHex: String?): Boolean {
        val cleanExpected = expectedHex?.trim()?.lowercase().orEmpty()
        if (cleanExpected.isEmpty()) return true
        return sha256Hex(bytes) == cleanExpected
    }
}
