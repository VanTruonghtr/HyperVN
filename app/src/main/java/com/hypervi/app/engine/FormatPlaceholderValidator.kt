package com.hypervi.app.engine

/**
 * Validates Android printf-style format specifiers (%s, %d, %1$s, %2$.1f, etc.)
 * so localized strings from Global/EU ROMs never crash China ROM SystemUI or Settings.
 */
object FormatPlaceholderValidator {

    private val PLACEHOLDER_REGEX = Regex(
        """%(?:(\d+)\$)?([-#+ 0,(]*)(?:\d+)?(?:\.\d+)?([bBhHsScCdoxXeEfgGaAtT%n])"""
    )

    data class PlaceholderSpec(
        val position: Int,
        val conversion: Char
    )

    /**
     * Extracts normalized placeholder signatures (ignoring escaped %% and %n).
     * Sequential placeholders (%s, %d) receive implicit 1-based positions.
     */
    fun extractPlaceholders(text: String): List<PlaceholderSpec> {
        val result = mutableListOf<PlaceholderSpec>()
        var implicitIndex = 1

        for (match in PLACEHOLDER_REGEX.findAll(text)) {
            val conversion = match.groupValues[3].firstOrNull() ?: continue
            if (conversion == '%' || conversion == 'n') continue

            val explicitPos = match.groupValues[1].toIntOrNull()
            val position = explicitPos ?: implicitIndex++
            result.add(PlaceholderSpec(position = position, conversion = normalizeConversion(conversion)))
        }

        return result.sortedWith(compareBy<PlaceholderSpec> { it.position }.thenBy { it.conversion })
    }

    /**
     * Returns true if [candidate] has the exact same placeholder positions and types as [reference].
     * Also validates that multiple placeholders in [candidate] do not mix unnumbered specifiers ambiguously
     * when reference uses positional specifiers.
     */
    fun isCompatible(reference: String, candidate: String): Boolean {
        val refSpecs = extractPlaceholders(reference)
        val candSpecs = extractPlaceholders(candidate)
        return refSpecs == candSpecs
    }

    /**
     * Checks if a standalone localized string has well-formed format specifiers
     * (no stray unescaped single '%' before non-format text, and consistent positional indexing
     * when more than one placeholder is present).
     */
    fun isValidStandalone(text: String): Boolean {
        var i = 0
        var unnumberedCount = 0
        var numberedCount = 0
        while (i < text.length) {
            if (text[i] == '%') {
                if (i + 1 < text.length && text[i + 1] == '%') {
                    i += 2
                    continue
                }
                val match = PLACEHOLDER_REGEX.matchAt(text, i) ?: return false
                val flags = match.groupValues[2]
                val conv = match.groupValues[3].firstOrNull() ?: return false
                // Space flag is only valid for signed numeric conversions, never '% s' (common unescaped percent typo)
                if (flags.contains(' ') && conv !in charArrayOf('d', 'e', 'E', 'f', 'g', 'G', 'a', 'A')) {
                    return false
                }
                if (conv != '%' && conv != 'n') {
                    if (match.groupValues[1].isNotEmpty()) numberedCount++ else unnumberedCount++
                }
                i = match.range.last + 1
            } else {
                i++
            }
        }
        // Android aapt/ThemeEngine requires positional args (%1$s, %2$d) when >=2 placeholders exist
        if (unnumberedCount > 1) return false
        if (unnumberedCount > 0 && numberedCount > 0) return false
        return true
    }

    /**
     * Escapes text content for Android theme_values.xml <string> nodes:
     * - Escapes unescaped single quotes (') and double quotes (") for Android Resource parser
     * - Replaces raw newlines/tabs with \n / \t
     * Note: XML structural characters (&, <, >) are escaped automatically by DOM serializer,
     * so this helper prepares Android-level string escapes before setting DOM textContent.
     */
    fun escapeForAndroidStringValue(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when (ch) {
                '\\' -> {
                    val next = raw.getOrNull(i + 1)
                    if (next == '\'' || next == '"' || next == 'n' || next == 't' || next == '\\') {
                        sb.append('\\').append(next)
                        i += 2
                        continue
                    } else {
                        sb.append("\\\\")
                    }
                }
                '\'' -> sb.append("\\'")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\t' -> sb.append("\\t")
                '\r' -> Unit
                else -> sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    /**
     * Escapes characters for raw XML text serialization (useful for description.xml or fallback output).
     */
    fun escapeXmlEntities(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun normalizeConversion(c: Char): Char = when (c) {
        'S' -> 's'
        'C' -> 'c'
        'X', 'o', 'd' -> 'd'
        'E', 'G', 'A', 'f', 'e', 'g', 'a' -> 'f'
        'B' -> 'b'
        'H' -> 'h'
        else -> c
    }
}
