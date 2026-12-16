package br.org.vnaacessivel

import br.org.vnaacessivel.updater.UpdateChecker
import br.org.vnaacessivel.updater.UpdateCheckResult
import br.org.vnaacessivel.updater.UpdateManifestParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    private val validJson = """
        {
          "versionCode": 3,
          "versionName": "0.4.0",
          "apkUrl": "https://exemplo.org/vna-acessivel-0.4.0.apk",
          "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
          "releaseNotes": "Correções de estabilidade."
        }
    """.trimIndent()

    @Test
    fun parsesValidManifest() {
        val manifest = UpdateManifestParser.parse(validJson)
        assertEquals(3, manifest.versionCode)
        assertEquals("0.4.0", manifest.versionName)
        assertEquals("https://exemplo.org/vna-acessivel-0.4.0.apk", manifest.apkUrl)
        assertEquals(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            manifest.sha256,
        )
        assertEquals("Correções de estabilidade.", manifest.releaseNotes)
    }

    @Test
    fun newerVersionIsAvailable() {
        val checker = UpdateChecker(
            manifestUrl = "https://exemplo.org/update.json",
            currentVersionCode = 2,
            fetchText = { validJson },
        )
        val result = checker.check()
        assertTrue(result is UpdateCheckResult.Available)
        assertEquals("0.4.0", (result as UpdateCheckResult.Available).manifest.versionName)
    }

    @Test
    fun sameOrOlderVersionIsUpToDate() {
        val current = UpdateChecker("https://exemplo.org/update.json", 3) { validJson }
        assertTrue(current.check() is UpdateCheckResult.UpToDate)
        val newerInstalled = UpdateChecker("https://exemplo.org/update.json", 4) { validJson }
        assertTrue(newerInstalled.check() is UpdateCheckResult.UpToDate)
    }

    @Test
    fun blankUrlIsNotConfigured() {
        val checker = UpdateChecker("", 2) { error("não deveria buscar") }
        assertTrue(checker.check() is UpdateCheckResult.NotConfigured)
        val blank = UpdateChecker("   ", 2) { error("não deveria buscar") }
        assertTrue(blank.check() is UpdateCheckResult.NotConfigured)
    }

    @Test
    fun fetchFailureReturnsError() {
        val checker = UpdateChecker("https://exemplo.org/update.json", 2) {
            throw IllegalStateException("HTTP 404")
        }
        val result = checker.check()
        assertTrue(result is UpdateCheckResult.Error)
        assertTrue((result as UpdateCheckResult.Error).message.contains("HTTP 404"))
    }

    @Test
    fun invalidJsonReturnsError() {
        val checker = UpdateChecker("https://exemplo.org/update.json", 2) { "não é json" }
        val result = checker.check()
        assertTrue(result is UpdateCheckResult.Error)
        assertTrue((result as UpdateCheckResult.Error).message.contains("inválido"))
    }

    @Test
    fun rejectsManifestWithoutRequiredFields() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse("""{"versionName":"1.0","apkUrl":"https://a/b.apk"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse("""{"versionCode":3,"apkUrl":"ftp://a/b.apk"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(
                """{"versionCode":3,"apkUrl":"https://a/b.apk","sha256":"xyz"}"""
            )
        }
    }

    @Test
    fun sha256MatchesKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            UpdateChecker.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }
}
