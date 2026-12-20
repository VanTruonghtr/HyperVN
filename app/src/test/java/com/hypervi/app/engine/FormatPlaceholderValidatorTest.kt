package com.hypervi.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatPlaceholderValidatorTest {

    @Test
    fun matchesIdenticalPositionalPlaceholders() {
        val china = "%1\$s 有 %2\$d 个文件"
        val vietnamese = "%1\$s có %2\$d tệp"
        assertTrue(FormatPlaceholderValidator.isCompatible(china, vietnamese))
    }

    @Test
    fun rejectsMismatchedPlaceholderCountOrTypes() {
        val china = "%1\$s 有 %2\$d 个文件"
        val badCount = "%s tệp"
        val badType = "%1\$d có %2\$s tệp"
        assertFalse(FormatPlaceholderValidator.isCompatible(china, badCount))
        assertFalse(FormatPlaceholderValidator.isCompatible(china, badType))
    }

    @Test
    fun ignoresEscapedPercentSigns() {
        val china = "电量 %1\$d%%"
        val vietnamese = "Pin còn %1\$d%%"
        assertTrue(FormatPlaceholderValidator.isCompatible(china, vietnamese))
        assertTrue(FormatPlaceholderValidator.isValidStandalone(vietnamese))
    }

    @Test
    fun rejectsInvalidStandaloneStrings() {
        assertFalse(FormatPlaceholderValidator.isValidStandalone("Pin còn 50% sai"))
        assertFalse(FormatPlaceholderValidator.isValidStandalone("Dùng %s và %d không đánh số"))
        assertTrue(FormatPlaceholderValidator.isValidStandalone("Đang sạc nhanh %1\$s"))
        assertTrue(FormatPlaceholderValidator.isValidStandalone("Hiển thị & độ sáng"))
    }

    @Test
    fun escapesAndroidQuotesWithoutDoubleEscaping() {
        val raw = "Mở 'Cài đặt' và \"Chủ đề\"\nDòng 2"
        val escaped = FormatPlaceholderValidator.escapeForAndroidStringValue(raw)
        assertEquals("Mở \\'Cài đặt\\' và \\\"Chủ đề\\\"\\nDòng 2", escaped)
        // Running again must not double-escape already escaped quotes
        assertEquals(escaped, FormatPlaceholderValidator.escapeForAndroidStringValue(escaped))
    }
}
