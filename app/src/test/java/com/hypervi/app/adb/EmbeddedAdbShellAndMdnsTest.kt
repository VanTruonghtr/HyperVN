package com.hypervi.app.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedAdbShellAndMdnsTest {

    @Test
    fun parseFramedShellOutput_cleanExecSh_multiLineAndUtf8() {
        val nonce = "987654321"
        val raw = "\n__HV_BEGIN_${nonce}__\ndòng 1 tiếng Việt\ndòng 2 中文\n__HV_RC_${nonce}__:0\n"
        val parsed = EmbeddedAdbManager.parseFramedShellOutput(raw, nonce)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.first)
        assertEquals("dòng 1 tiếng Việt\ndòng 2 中文", parsed.second)
    }

    @Test
    fun parseFramedShellOutput_noisyPtyEchoAndCrLf() {
        val nonce = "123456789"
        val raw = buildString {
            append("shennong:/ $ stty -echo 2>/dev/null\r\n")
            append("__hv_cmd=\$(cat <<'__HV_EOF_${nonce}__'\r\n")
            append("echo hello\r\n")
            append("__HV_EOF_${nonce}__\r\n)\r\n")
            append("printf '\\n%s\\n' '__HV_BEGIN_${nonce}__'\r\n")
            append("printf '\\n%s:%d\\n' '__HV_RC_${nonce}__' \$?\r\n")
            append("\r\n__HV_BEGIN_${nonce}__\r\n")
            append("hello\r\nworld\r\n")
            append("\r\n__HV_RC_${nonce}__:127\r\n")
        }
        val parsed = EmbeddedAdbManager.parseFramedShellOutput(raw, nonce)
        assertNotNull(parsed)
        assertEquals(127, parsed!!.first)
        assertEquals("hello\nworld", parsed.second)
    }

    @Test
    fun parseFramedShellOutput_emptyOutput_nonzeroExit() {
        val nonce = "55555"
        val raw = "\n__HV_BEGIN_${nonce}__\n\n__HV_RC_${nonce}__:1\n"
        val parsed = EmbeddedAdbManager.parseFramedShellOutput(raw, nonce)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.first)
        assertEquals("", parsed.second)
    }

    @Test
    fun findCompletedSentinelOffset_ignoresEchoedPrintfTemplate() {
        val nonce = "44444444"
        val templateOnly = "printf '\\n%s:%d\\n' '__HV_RC_${nonce}__' \$?\r\n"
        assertNull(EmbeddedAdbManager.findCompletedSentinelOffset(templateOnly, nonce))

        val completed = templateOnly + "\r\n__HV_RC_${nonce}__:0\r\n"
        val found = EmbeddedAdbManager.findCompletedSentinelOffset(completed, nonce)
        assertNotNull(found)
        assertEquals(0, found!!.second)
    }

    @Test
    fun buildFramedShellScript_usesHeredocAndSingleQuotedTags() {
        val script = EmbeddedAdbManager.buildFramedShellScript("pm list packages\necho done", "99", isPty = true)
        assertTrue(script.startsWith("stty -echo"))
        assertTrue(script.contains("<<'__HV_EOF_99__'"))
        assertTrue(script.contains("pm list packages\necho done"))
        assertTrue(script.contains("__HV_BEGIN_99__"))
        assertTrue(script.contains("__HV_RC_99__"))
        assertTrue(script.trimEnd().endsWith("exit"))
    }

    @Test
    fun selectMatchingLocalHost_handlesIpv6ScopeAndRejectsForeignDevice() {
        val localIps = setOf("127.0.0.1", "::1", "fe80::1234", "192.168.1.42")

        // Multi-address mDNS with link-local IPv6 + IPv4
        val multi = LocalAdbMdnsDiscovery.selectMatchingLocalHost(
            candidateAddresses = listOf("fe80::1234%wlan0", "192.168.1.42"),
            normalizedLocalIps = localIps,
            activeIpv4 = "192.168.1.42"
        )
        assertEquals("192.168.1.42", multi)

        // Foreign phone on the same Wi-Fi must be rejected
        val foreign = LocalAdbMdnsDiscovery.selectMatchingLocalHost(
            candidateAddresses = listOf("192.168.1.99"),
            normalizedLocalIps = localIps,
            activeIpv4 = "192.168.1.42"
        )
        assertNull(foreign)

        // IPv6-only local match falls back to activeIpv4 or 127.0.0.1
        val ipv6OnlyNoActive = LocalAdbMdnsDiscovery.selectMatchingLocalHost(
            candidateAddresses = listOf("fe80::1234%wlan0"),
            normalizedLocalIps = localIps,
            activeIpv4 = null
        )
        assertEquals("127.0.0.1", ipv6OnlyNoActive)
    }

    @Test
    fun buildLocalHostCandidates_putsLoopbackFirstAndDropsForeignIp() {
        val candidates = EmbeddedAdbManager.buildLocalHostCandidates(
            preferredHost = "192.168.1.99", // foreign / stale IP
            activeIpv4 = "192.168.1.42",
            localIpv4s = setOf("127.0.0.1", "192.168.1.42")
        )
        assertEquals(listOf("127.0.0.1", "192.168.1.42"), candidates)
    }

    @Test
    fun shouldRetryDroppedSocket_doesNotDisconnectHealthyStreamOnNormalEof() {
        assertFalse(EmbeddedAdbManager.shouldRetryDroppedSocket("Stream closed.", stillConnected = true))
        assertTrue(EmbeddedAdbManager.shouldRetryDroppedSocket("Stream closed.", stillConnected = false))
        assertTrue(EmbeddedAdbManager.shouldRetryDroppedSocket("Broken pipe", stillConnected = true))
        assertFalse(EmbeddedAdbManager.shouldRetryDroppedSocket("Lệnh ADB quá thời gian chờ (20s)", stillConnected = false))
    }

    @Test
    fun parseNotificationPairingInput_supportsCodeOnlyAndCodeWithPort() {
        assertEquals("482910" to null, AdbPairingNotificationReceiver.parseNotificationPairingInput("482910"))
        assertEquals("482910" to 38412, AdbPairingNotificationReceiver.parseNotificationPairingInput("482910 38412"))
        assertEquals("482910" to 38412, AdbPairingNotificationReceiver.parseNotificationPairingInput("38412:482910"))
        assertEquals("" to null, AdbPairingNotificationReceiver.parseNotificationPairingInput("1234"))
    }

    @Test
    fun decodeBase64Payload_ignoresStderrNoiseAndDecodesUtf8Json() {
        val sample = "{\"title\":\"Chủ đề Việt hóa\"}"
        val encoded = java.util.Base64.getEncoder().encodeToString(sample.toByteArray(Charsets.UTF_8))
        val wrapped = encoded.chunked(12).joinToString("\r\n")
        val noisy = "WARNING: linker: unsupported flags\r\n$wrapped\r\nsh: echo done\r\n"

        assertEquals(sample, String(EmbeddedAdbManager.decodeBase64Payload(encoded)!!, Charsets.UTF_8))
        assertEquals(sample, String(EmbeddedAdbManager.decodeBase64Payload(wrapped)!!, Charsets.UTF_8))
        assertEquals(sample, String(EmbeddedAdbManager.decodeBase64Payload(noisy)!!, Charsets.UTF_8))
        assertNull(EmbeddedAdbManager.decodeBase64Payload("not valid base64 !!!"))
        assertNull(EmbeddedAdbManager.decodeBase64Payload("   "))
    }
}
