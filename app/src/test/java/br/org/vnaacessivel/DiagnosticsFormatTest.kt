package br.org.vnaacessivel

import br.org.vnaacessivel.diagnostics.PrivacyFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsFormatTest {
    @Test
    fun sanitizeRemovesTokensSecretsEmailsAndPersonalPaths() {
        val text = "token=abc123 C:\\Users\\Daniel\\pasta usuario@example.com Bearer abcdefgh1234 ghp_123456789012345678901234567890"
        val cleaned = PrivacyFilter.sanitize(text)
        assertFalse(cleaned.contains("abc123"))
        assertFalse(cleaned.contains("Daniel"))
        assertFalse(cleaned.contains("@example.com"))
        assertFalse(cleaned.contains("abcdefgh1234"))
        assertFalse(cleaned.contains("ghp_"))
        assertTrue(cleaned.contains("[token removido]"))
    }

    @Test
    fun fingerprintIsStableAndSensitiveToContent() {
        val first = PrivacyFilter.fingerprint("scan_error", "device.scan", "falha", "trace")
        val second = PrivacyFilter.fingerprint("scan_error", "device.scan", "falha", "trace")
        val other = PrivacyFilter.fingerprint("scan_error", "device.scan", "outra falha", "trace")
        assertEquals(64, first.length)
        assertEquals(first, second)
        assertFalse(first == other)
    }

    @Test
    fun sanitizeMapKeepsSimpleKeysAndRemovesSecretsInValues() {
        val result = PrivacyFilter.sanitizeMap(mapOf("port" to "USB", "senha" to "senha=segredo123"))
        assertEquals("USB", result.getString("port"))
        assertFalse(result.getString("senha").contains("segredo123"))
    }
}
