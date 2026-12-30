package br.org.vnaacessivel.diagnostics

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import br.org.vnaacessivel.BuildConfig
import br.org.vnaacessivel.data.SettingsStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.UUID

object DiagnosticsCategories {
    val ALL = setOf(
        "crash",
        "usb_connect",
        "usb_permission",
        "usb_open",
        "serial_open",
        "serial_error",
        "device_not_recognized",
        "protocol_timeout",
        "protocol_response",
        "scan_error",
        "calibration_error",
        "calculation_error",
        "update_error",
        "export_error",
        "diagnostics_upload",
        "history_error",
        "manual_report",
        "app_error",
    )
}

object PrivacyFilter {
    private val ghToken = Regex("\\bgh[pousr]_[A-Za-z0-9_]{20,}\\b")
    private val patToken = Regex("\\bgithub_pat_[A-Za-z0-9_]{20,}\\b")
    private val bearer = Regex("\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}", RegexOption.IGNORE_CASE)
    private val secret = Regex(
        "\\b((?:password|passwd|senha|secret|token|api[_-]?key|authorization)\\s*[:=]\\s*)\\S+",
        RegexOption.IGNORE_CASE,
    )
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val windowsPath = Regex("\\b[A-Za-z]:\\\\Users\\\\[^\\\\\\s\"'`]+", RegexOption.IGNORE_CASE)
    private val unixPath = Regex("/(?:home|Users)/[^/\\s\"'`]+")
    private val control = Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

    fun sanitize(value: String?, maxLength: Int = 1000): String {
        if (value == null) return ""
        var text = value.replace("\u0000", "").replace(control, "")
        text = ghToken.replace(text, "[token removido]")
        text = patToken.replace(text, "[token removido]")
        text = bearer.replace(text, "Bearer [removido]")
        text = secret.replace(text, "$1[removido]")
        text = email.replace(text, "[email removido]")
        text = windowsPath.replace(text, "[caminho removido]")
        text = unixPath.replace(text, "[caminho removido]")
        if (text.length > maxLength) text = text.take(maxLength) + "…"
        return text
    }

    fun sanitizeMap(values: Map<String, String>, maxEntries: Int = 16): JSONObject {
        val result = JSONObject()
        for ((key, value) in values.entries.take(maxEntries)) {
            val cleanKey = key.replace(Regex("[^A-Za-z0-9_.-]"), "").take(40)
            if (cleanKey.isEmpty()) continue
            result.put(cleanKey, sanitize(value, 240).replace("\r", " ").replace("\n", " ").trim())
        }
        return result
    }

    fun fingerprint(category: String, module: String, description: String, stackTrace: String): String {
        val material = "$category\n$module\n$description\n$stackTrace"
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

data class StoredDiagnosticReport(
    val report: JSONObject,
    val state: JSONObject,
    val file: File,
)

data class DiagnosticUploadSummary(
    val sent: Int,
    val failed: Int,
    val message: String,
)

class DiagnosticsManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("vna_diagnostics", Context.MODE_PRIVATE)
    private val reportsDir = File(appContext.filesDir, "diagnostics/reports").apply { mkdirs() }
    private val eventsDir = File(appContext.filesDir, "diagnostics/events").apply { mkdirs() }
    private val events = ArrayDeque<JSONObject>()
    private val protocolExchanges = ArrayDeque<JSONObject>()
    private val recentAutoErrors = ArrayDeque<Pair<Long, String>>()
    private val uploader = DiagnosticsUploader()

    @Volatile
    var usbSnapshot: Map<String, String> = emptyMap()

    @Volatile
    var simulated: Boolean = false

    val installId: String = prefs.getString("install_id", null)?.takeIf {
        Regex("[A-Za-z0-9_-]{6,100}").matches(it)
    } ?: ("install-" + UUID.randomUUID().toString().replace("-", "").take(20)).also {
        prefs.edit().putString("install_id", it).apply()
    }

    @Synchronized
    fun event(type: String, module: String, message: String, detail: Map<String, String> = emptyMap()) {
        val entry = JSONObject()
            .put("ts", System.currentTimeMillis())
            .put("type", PrivacyFilter.sanitize(type, 60))
            .put("module", PrivacyFilter.sanitize(module, 80))
            .put("message", PrivacyFilter.sanitize(message, 800))
            .put("detail", PrivacyFilter.sanitizeMap(detail))
        events.addLast(entry)
        while (events.size > 120) events.removeFirst()
        try {
            val session = File(eventsDir, "session-${System.currentTimeMillis() / 86_400_000}.jsonl")
            session.appendText(entry.toString() + "\n", Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun protocol(command: String, response: String, durationMs: Long, note: String = "") {
        val entry = JSONObject()
            .put("command", PrivacyFilter.sanitize(command, 300).replace("\n", " ").trim())
            .put("response", PrivacyFilter.sanitize(response, 2000))
            .put("duration_ms", durationMs.coerceAtLeast(0))
            .put("note", PrivacyFilter.sanitize(note, 120).replace("\n", " ").trim())
        protocolExchanges.addLast(entry)
        while (protocolExchanges.size > 60) protocolExchanges.removeFirst()
        event(
            "protocol",
            "device.protocol",
            "Comando: $command; resposta: ${response.take(200)}",
            mapOf("duration_ms" to durationMs.toString()),
        )
    }

    @Synchronized
    fun recentEvents(count: Int = 20): List<JSONObject> = events.toList().takeLast(count)

    @Synchronized
    fun recentProtocol(count: Int = 10): List<JSONObject> = protocolExchanges.toList().takeLast(count)

    @Synchronized
    fun createReport(
        category: String,
        module: String,
        description: String,
        stackTrace: String = "",
        simulatedFlag: Boolean = simulated,
    ): JSONObject {
        val safeCategory = if (category in DiagnosticsCategories.ALL) category else "app_error"
        val cleanDescription = PrivacyFilter.sanitize(description, 2000).trim()
        val cleanTrace = PrivacyFilter.sanitize(stackTrace, 12000)
        val safeModule = PrivacyFilter.sanitize(module, 100).replace("\n", " ").trim().ifEmpty { "desconhecido" }
        val now = System.currentTimeMillis()
        val report = JSONObject()
            .put("schema", "vna_acessivel.diagnostic_report")
            .put("schema_version", 1)
            .put("report_id", UUID.randomUUID().toString())
            .put("created_at_ms", now)
            .put("category", safeCategory)
            .put("platform", "android")
            .put("module", safeModule)
            .put("description", cleanDescription)
            .put("simulated", simulatedFlag)
            .put("fingerprint", PrivacyFilter.fingerprint(safeCategory, safeModule, cleanDescription, cleanTrace))
            .put("app", JSONObject()
                .put("version_name", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("build_date", ""))
            .put("device", JSONObject()
                .put("manufacturer", Build.MANUFACTURER ?: "")
                .put("model", Build.MODEL ?: "desconhecido")
                .put("os", "Android ${Build.VERSION.RELEASE}")
                .put("os_version", Build.VERSION.RELEASE ?: "")
                .put("sdk_int", Build.VERSION.SDK_INT)
                .put("abis", Build.SUPPORTED_ABIS?.joinToString(", ") ?: "")
                .put("usb_host", if (appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) "sim" else "não informado"))
            .put("usb", PrivacyFilter.sanitizeMap(usbSnapshot))
            .put("protocol", JSONArray(recentProtocol(10)))
            .put("steps", JSONArray(recentEvents(20)))
            .put("stack_trace", cleanTrace)
            .put("install_id", installId)
        writeReport(report, newState())
        pruneOldReports()
        return report
    }

    fun submitError(
        category: String,
        module: String,
        description: String,
        stackTrace: String = "",
        simulatedFlag: Boolean = simulated,
        autoUpload: Boolean = SettingsStore.load(appContext).sendDiagnostics,
    ): JSONObject {
        val normalized = description.trim().lowercase().replace(Regex("\\s+"), " ")
        if (normalized.isNotEmpty()) {
            synchronized(recentAutoErrors) {
                val now = System.currentTimeMillis()
                while (recentAutoErrors.isNotEmpty() && now - recentAutoErrors.first().first > 30_000L) {
                    recentAutoErrors.removeFirst()
                }
                val duplicate = recentAutoErrors.any { (_, previous) ->
                    normalized.length >= 8 && previous.length >= 8 &&
                        (normalized.contains(previous) || previous.contains(normalized))
                }
                if (duplicate) {
                    if (autoUpload) requestUpload()
                    return JSONObject()
                }
                recentAutoErrors.addLast(now to normalized)
            }
        }
        val report = createReport(category, module, description, stackTrace, simulatedFlag)
        if (autoUpload) requestUpload()
        return report
    }

    fun requestUpload(forceAll: Boolean = false) {
        if (!SettingsStore.load(appContext).sendDiagnostics) return
        DiagnosticsScheduler.scheduleImmediate(appContext)
        Thread({
            try {
                uploadPending(forceAll = forceAll)
            } catch (_: Exception) {
            }
        }, "vna-diagnostics-upload").start()
    }

    private fun newState(): JSONObject = JSONObject()
        .put("status", "PENDING")
        .put("attempts", 0)
        .put("last_attempt_ms", 0)
        .put("next_attempt_ms", 0)
        .put("issue_number", JSONObject.NULL)
        .put("issue_url", "")
        .put("last_error", "")

    private fun reportFile(reportId: String): File = File(reportsDir, "$reportId.json")

    private fun writeReport(report: JSONObject, state: JSONObject) {
        val data = JSONObject().put("report", report).put("state", state)
        reportFile(report.getString("report_id")).writeText(data.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun listReports(): List<StoredDiagnosticReport> {
        val items = mutableListOf<StoredDiagnosticReport>()
        val files = reportsDir.listFiles { file -> file.isFile && file.name.endsWith(".json") } ?: emptyArray()
        for (file in files) {
            try {
                val data = JSONObject(file.readText(Charsets.UTF_8))
                val report = data.optJSONObject("report") ?: continue
                val state = data.optJSONObject("state") ?: newState()
                items.add(StoredDiagnosticReport(report, state, file))
            } catch (_: Exception) {
            }
        }
        return items.sortedByDescending { it.report.optLong("created_at_ms", 0) }
    }

    private fun pruneOldReports() {
        val all = listReports()
        if (all.size <= MAX_REPORTS) return
        val sent = all.filter { it.state.optString("status") == "SENT" }.sortedBy { it.report.optLong("created_at_ms", 0) }
        sent.take(all.size - MAX_REPORTS).forEach { it.file.delete() }
        val remaining = listReports()
        if (remaining.size > MAX_REPORTS) {
            remaining.drop(MAX_REPORTS).forEach { it.file.delete() }
        }
    }

    fun uploadPending(forceAll: Boolean = false): DiagnosticUploadSummary {
        synchronized(this) {
            var sent = 0
            var failed = 0
            val now = System.currentTimeMillis()
            val items = listReports().sortedBy { it.report.optLong("created_at_ms", 0) }
            for (item in items) {
                val report = item.report
                val state = item.state
                if (state.optString("status") != "PENDING") continue
                if (!forceAll && state.optLong("next_attempt_ms", 0) > now) continue
                val outcome = uploader.send(report)
                val attempts = state.optInt("attempts", 0) + 1
                state.put("attempts", attempts)
                state.put("last_attempt_ms", System.currentTimeMillis())
                when (outcome) {
                    is UploadOutcome.Success -> {
                        state.put("status", "SENT")
                        state.put("issue_number", outcome.issueNumber ?: JSONObject.NULL)
                        state.put("issue_url", outcome.issueUrl)
                        state.put("last_error", "")
                        sent++
                        event(
                            "diagnostics_upload",
                            "diagnostics",
                            "Relatório enviado (issue ${outcome.issueNumber}).",
                            mapOf("report_id" to report.optString("report_id")),
                        )
                    }
                    is UploadOutcome.Permanent -> {
                        state.put("status", "FAILED")
                        state.put("last_error", outcome.message)
                        failed++
                    }
                    is UploadOutcome.Retryable -> {
                        val backoff = minOf(3_600_000L, 60_000L * (1L shl minOf(attempts - 1, 6)))
                        state.put("next_attempt_ms", System.currentTimeMillis() + backoff)
                        state.put("last_error", outcome.message)
                    }
                }
                try {
                    writeReport(report, state)
                } catch (_: Exception) {
                }
            }
            val message = when {
                sent > 0 -> "$sent relatório(s) enviado(s)."
                failed > 0 -> "$failed relatório(s) recusado(s) pelo servidor."
                else -> {
                    val pending = listReports().count { it.state.optString("status") == "PENDING" }
                    if (pending > 0) "$pending relatório(s) aguardando a próxima tentativa." else "Nenhum relatório pendente."
                }
            }
            return DiagnosticUploadSummary(sent, failed, message)
        }
    }

    @Synchronized
    fun deleteReport(reportId: String) {
        try {
            reportFile(reportId).delete()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun clearSentReports(): Int {
        var count = 0
        for (item in listReports()) {
            if (item.state.optString("status") == "SENT") {
                if (item.file.delete()) count++
            }
        }
        return count
    }

    @Synchronized
    fun clearAllReports(): Int {
        var count = 0
        for (item in listReports()) {
            if (item.file.delete()) count++
        }
        return count
    }

    fun reportText(report: JSONObject): String {
        val lines = mutableListOf<String>()
        lines.add("Relatório de diagnóstico do VNA Acessível")
        lines.add("ID: ${report.optString("report_id")}")
        lines.add("Plataforma: Android")
        lines.add("Categoria: ${report.optString("category")}")
        lines.add("Módulo: ${report.optString("module")}")
        lines.add("App: ${report.optJSONObject("app")?.optString("version_name").orEmpty()}")
        lines.add("Execução: ${if (report.optBoolean("simulated")) "simulação" else "equipamento físico"}")
        val device = report.optJSONObject("device")
        if (device != null) {
            lines.add("Aparelho: ${device.optString("manufacturer")} ${device.optString("model")}".trim())
            lines.add("Sistema: ${device.optString("os")} (API ${device.optInt("sdk_int")})")
        }
        lines.add("Instalação: ${report.optString("install_id")}")
        lines.add("")
        lines.add("Descrição:")
        lines.add(report.optString("description"))
        val steps = report.optJSONArray("steps")
        if (steps != null && steps.length() > 0) {
            lines.add("")
            lines.add("Eventos recentes:")
            for (index in maxOf(0, steps.length() - 20) until steps.length()) {
                val step = steps.optJSONObject(index) ?: continue
                lines.add("- [${step.optString("type")}] ${step.optString("module")}: ${step.optString("message")}")
            }
        }
        val protocol = report.optJSONArray("protocol")
        if (protocol != null && protocol.length() > 0) {
            lines.add("")
            lines.add("Últimas trocas de protocolo:")
            for (index in maxOf(0, protocol.length() - 10) until protocol.length()) {
                val entry = protocol.optJSONObject(index) ?: continue
                lines.add("> ${entry.optString("command")} (${entry.optLong("duration_ms")} ms)")
                lines.add("< ${entry.optString("response").replace("\n", "\\n").take(600)}")
            }
        }
        val stack = report.optString("stack_trace")
        if (stack.isNotEmpty()) {
            lines.add("")
            lines.add("Pilha de erro:")
            lines.add(stack.take(4000))
        }
        return lines.joinToString("\n")
    }

    companion object {
        const val MAX_REPORTS = 60
    }
}
