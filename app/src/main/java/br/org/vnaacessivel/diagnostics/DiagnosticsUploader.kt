package br.org.vnaacessivel.diagnostics

import br.org.vnaacessivel.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed class UploadOutcome {
    data class Success(val issueNumber: Int?, val issueUrl: String) : UploadOutcome()
    data class Retryable(val message: String) : UploadOutcome()
    data class Permanent(val message: String) : UploadOutcome()
}

class DiagnosticsUploader(
    private val endpoint: String = BuildConfig.DIAGNOSTICS_ENDPOINT,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) {
    fun send(report: JSONObject): UploadOutcome {
        val url = endpoint.trim()
        if (url.isEmpty()) return UploadOutcome.Retryable("Serviço de diagnóstico não configurado neste build.")
        val payload = trimPayload(report)
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_PAYLOAD_BYTES) {
            return UploadOutcome.Permanent("Relatório excede o limite de ${MAX_PAYLOAD_BYTES / 1024} KB.")
        }
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.doOutput = true
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", "VNA-Acessivel-Diagnostics/${BuildConfig.VERSION_NAME}")
                connection.outputStream.use { it.write(bytes) }
                val code = connection.responseCode
                val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                when {
                    code in 200..299 -> {
                        val json = try {
                            JSONObject(body)
                        } catch (_: Exception) {
                            JSONObject()
                        }
                        val issueNumber = if (json.has("issue_number") && !json.isNull("issue_number")) {
                            json.optInt("issue_number").takeIf { it > 0 }
                        } else null
                        UploadOutcome.Success(issueNumber, json.optString("issue_url", ""))
                    }
                    code == 408 || code == 429 || code in 500..599 ->
                        UploadOutcome.Retryable("Servidor respondeu HTTP $code.")
                    code in 400..499 ->
                        UploadOutcome.Permanent("Relatório recusado pelo servidor (HTTP $code): ${body.take(200)}")
                    else -> UploadOutcome.Retryable("Resposta inesperada do servidor: HTTP $code.")
                }
            } finally {
                connection.disconnect()
            }
        } catch (exc: IOException) {
            UploadOutcome.Retryable("Sem conexão com o serviço de diagnóstico: ${exc.message ?: "falha de rede"}")
        } catch (exc: Exception) {
            UploadOutcome.Permanent("Erro ao enviar relatório: ${exc.message ?: "erro desconhecido"}")
        }
    }

    private fun trimPayload(report: JSONObject): JSONObject {
        if (report.toString().toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) return report
        val trimmed = JSONObject(report.toString())
        val steps = trimmed.optJSONArray("steps")
        if (steps != null && steps.length() > 20) {
            val recent = org.json.JSONArray()
            for (index in steps.length() - 20 until steps.length()) recent.put(steps.get(index))
            trimmed.put("steps", recent)
        }
        val protocol = trimmed.optJSONArray("protocol")
        if (protocol != null && protocol.length() > 10) {
            val recent = org.json.JSONArray()
            for (index in protocol.length() - 10 until protocol.length()) recent.put(protocol.get(index))
            trimmed.put("protocol", recent)
        }
        trimmed.put("stack_trace", trimmed.optString("stack_trace").take(8000))
        trimmed.put("description", trimmed.optString("description").take(1500))
        return trimmed
    }

    companion object {
        const val MAX_PAYLOAD_BYTES = 64 * 1024
    }
}
