package com.hypervi.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight online Chinese -> Vietnamese translator used as a fallback
 * for any Chinese strings in downloaded HyperOS themes not covered by the
 * bundled offline MAML dictionary. Fails silently offline.
 */
object OnlineZhViTranslator {

    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 8_000
    private const val MAX_BATCH_CHARS = 900
    private val cache = ConcurrentHashMap<String, String>()
    private val placeholderRegex = Regex("%(?:\\d+\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z%]")

    suspend fun translateBatch(sourceStrings: Collection<String>): Map<String, String> =
        withContext(Dispatchers.IO) {
            val unique = sourceStrings
                .map { it.trim() }
                .filter { it.isNotEmpty() && MamlThemeTranslator.containsChinese(it) }
                .distinct()
            if (unique.isEmpty()) return@withContext emptyMap()

            val results = LinkedHashMap<String, String>()
            val missing = mutableListOf<String>()
            for (s in unique) {
                val cached = cache[s]
                if (cached != null) {
                    results[s] = cached
                } else {
                    missing.add(s)
                }
            }
            if (missing.isEmpty()) return@withContext results

            // Split into chunks to stay within URL length limits
            val chunks = mutableListOf<List<String>>()
            var current = mutableListOf<String>()
            var currentLen = 0
            for (item in missing) {
                if (current.isNotEmpty() && currentLen + item.length + 8 > MAX_BATCH_CHARS) {
                    chunks.add(current)
                    current = mutableListOf()
                    currentLen = 0
                }
                current.add(item)
                currentLen += item.length + 8
            }
            if (current.isNotEmpty()) chunks.add(current)

            for (chunk in chunks) {
                val translatedChunk = runCatching { requestChunk(chunk) }.getOrNull() ?: continue
                for ((src, dst) in translatedChunk) {
                    if (dst.isNotBlank() && placeholdersMatch(src, dst)) {
                        cache[src] = dst
                        results[src] = dst
                    }
                }
            }
            results
        }

    private fun requestChunk(items: List<String>): Map<String, String> {
        val separator = "\n[[HV_SPLIT]]\n"
        val joined = items.joinToString(separator)
        val encoded = URLEncoder.encode(joined, "UTF-8")
        val endpoint = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=zh-CN&tl=vi&dt=t&q=$encoded"

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (conn.responseCode !in 200..299) return emptyMap()
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val outer = JSONArray(body)
            val segments = outer.optJSONArray(0) ?: return emptyMap()
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                sb.append(seg.optString(0, ""))
            }
            val splitParts = sb.toString().split(Regex("\\s*\\[\\[HV_SPLIT]]\\s*"))
            if (splitParts.size != items.size) {
                // Fallback line-by-line only if 1 item
                if (items.size == 1 && sb.isNotBlank()) {
                    return mapOf(items[0] to sb.toString().trim())
                }
                return emptyMap()
            }
            items.zip(splitParts.map { it.trim() }).toMap()
        } finally {
            conn.disconnect()
        }
    }

    private fun placeholdersMatch(src: String, dst: String): Boolean {
        val srcTokens = placeholderRegex.findAll(src).map { it.value }.sorted().toList()
        val dstTokens = placeholderRegex.findAll(dst).map { it.value }.sorted().toList()
        return srcTokens == dstTokens
    }
}
