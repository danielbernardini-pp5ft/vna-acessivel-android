package br.org.vnaacessivel.updater

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String?,
    val releaseNotes: String,
)

sealed class UpdateCheckResult {
    data object NotConfigured : UpdateCheckResult()
    data class UpToDate(val manifest: UpdateManifest?) : UpdateCheckResult()
    data class Available(val manifest: UpdateManifest) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

object UpdateManifestParser {

    fun parse(json: String): UpdateManifest {
        val root = try {
            JSONObject(json)
        } catch (exc: Exception) {
            throw IllegalArgumentException("JSON inválido: ${exc.message}")
        }
        val versionCode = root.optInt("versionCode", -1)
        require(versionCode > 0) { "Campo versionCode ausente ou inválido." }
        val versionName = root.optString("versionName").trim().ifEmpty { versionCode.toString() }
        val apkUrl = root.optString("apkUrl").trim()
        require(apkUrl.startsWith("https://") || apkUrl.startsWith("http://")) {
            "Campo apkUrl ausente ou inválido."
        }
        val sha256 = root.optString("sha256").trim().lowercase().takeIf { it.isNotEmpty() }
        if (sha256 != null) {
            require(Regex("^[0-9a-f]{64}$").matches(sha256)) {
                "Campo sha256 deve ter 64 caracteres hexadecimais."
            }
        }
        val releaseNotes = root.optString("releaseNotes").trim()
        return UpdateManifest(
            versionCode = versionCode,
            versionName = versionName,
            apkUrl = apkUrl,
            sha256 = sha256,
            releaseNotes = releaseNotes,
        )
    }
}

class UpdateChecker(
    private val manifestUrl: String,
    private val currentVersionCode: Int,
    private val fetchText: (String) -> String = ::httpGetText,
) {

    fun check(): UpdateCheckResult {
        if (manifestUrl.isBlank()) return UpdateCheckResult.NotConfigured
        val raw = try {
            fetchText(manifestUrl)
        } catch (exc: Exception) {
            return UpdateCheckResult.Error(
                "Não foi possível consultar atualizações: ${exc.message ?: "falha de rede"}"
            )
        }
        val manifest = try {
            UpdateManifestParser.parse(raw)
        } catch (exc: Exception) {
            return UpdateCheckResult.Error(
                "Arquivo de atualização inválido: ${exc.message ?: "formato desconhecido"}"
            )
        }
        return if (manifest.versionCode > currentVersionCode) {
            UpdateCheckResult.Available(manifest)
        } else {
            UpdateCheckResult.UpToDate(manifest)
        }
    }

    companion object {
        fun httpGetText(url: String): String {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 8_000
                connection.readTimeout = 10_000
                connection.requestMethod = "GET"
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", "VnaAcessivel-Updater")
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }

        fun sha256Hex(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") {
                "%02x".format(it.toInt() and 0xFF)
            }
    }
}
