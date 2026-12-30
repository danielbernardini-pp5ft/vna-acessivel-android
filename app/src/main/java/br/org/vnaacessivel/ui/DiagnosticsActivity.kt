package br.org.vnaacessivel.ui

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.BuildConfig
import br.org.vnaacessivel.R
import br.org.vnaacessivel.data.SettingsStore
import br.org.vnaacessivel.diagnostics.StoredDiagnosticReport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticsActivity : AppCompatActivity() {

    private lateinit var summaryText: TextView
    private lateinit var statusText: TextView
    private lateinit var reportSpinner: Spinner
    private lateinit var previewText: TextView
    private lateinit var sendButton: Button

    private var reports: List<StoredDiagnosticReport> = emptyList()
    private var refreshingSpinner = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)
        setupToolbar("Diagnóstico e relatórios")

        summaryText = findViewById(R.id.summaryText)
        statusText = findViewById(R.id.statusText)
        reportSpinner = findViewById(R.id.reportSpinner)
        previewText = findViewById(R.id.previewText)
        sendButton = findViewById(R.id.buttonSendPending)

        sendButton.setOnClickListener { sendPending() }
        findViewById<Button>(R.id.buttonManualReport).setOnClickListener { createManualReport() }
        findViewById<Button>(R.id.buttonClearSent).setOnClickListener { clearSent() }
        findViewById<Button>(R.id.buttonClearAll).setOnClickListener { clearAll() }
        reportSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!refreshingSpinner) {
                    reports.getOrNull(position)?.let { showPreview(it) }
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {
            }
        }
        refreshState()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun diagnostics() = vnaApp().diagnostics

    private fun refreshState() {
        val manager = diagnostics()
        reports = manager.listReports()
        val pending = reports.count { it.state.optString("status") == "PENDING" }
        val sent = reports.count { it.state.optString("status") == "SENT" }
        val failed = reports.count { it.state.optString("status") == "FAILED" }
        val sendEnabled = SettingsStore.load(this).sendDiagnostics
        val endpoint = BuildConfig.DIAGNOSTICS_ENDPOINT.ifBlank { "não configurado neste build" }
        summaryText.text = buildString {
            append("Serviço de diagnóstico: $endpoint\n")
            append("Envio automático de relatórios: ")
            append(if (sendEnabled) "ligado" else "desligado")
            append("\nIdentificador da instalação: ${manager.installId}\n")
            append("Relatórios locais: ${reports.size} no total; $pending aguardando envio; ")
            append("$sent enviado(s); $failed com falha.\n")
            append("Os relatórios são enviados ao GitHub e viram issues para análise. ")
            append("Tokens, senhas, e-mails e caminhos pessoais são removidos antes do envio.")
        }
        val labels = reports.map { item ->
            val report = item.report
            val state = item.state
            val stamp = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("pt", "BR"))
                .format(Date(report.optLong("created_at_ms", 0)))
            val status = when (state.optString("status")) {
                "SENT" -> "Enviado" + (if (!state.isNull("issue_number")) " (issue ${state.optInt("issue_number")})" else "")
                "FAILED" -> "Falha no envio"
                else -> "Aguardando envio"
            }
            val error = state.optString("last_error")
            val suffix = if (error.isNotEmpty()) " — $error" else ""
            "$stamp — ${report.optString("category")} — $status$suffix"
        }
        refreshingSpinner = true
        reportSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            labels.ifEmpty { listOf("Nenhum relatório guardado neste celular.") },
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        refreshingSpinner = false
        if (reports.isNotEmpty()) reportSpinner.setSelection(0, false)
        reportSpinner.isEnabled = reports.isNotEmpty()
        if (reports.isNotEmpty()) showPreview(reports[0]) else previewText.text = "Nenhum relatório guardado neste celular."
    }

    private fun showPreview(item: StoredDiagnosticReport) {
        previewText.text = diagnostics().reportText(item.report)
    }

    private fun sendPending() {
        sendButton.isEnabled = false
        statusText.text = "Enviando relatórios pendentes..."
        Thread({
            val result = try {
                diagnostics().uploadPending(forceAll = true)
            } catch (exc: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sendButton.isEnabled = true
                val message = result?.message ?: "Falha ao enviar relatórios."
                statusText.text = message
                statusText.announce(message)
                refreshState()
                statusText.text = message
            }
        }, "vna-diagnostics-send").start()
    }

    private fun createManualReport() {
        val manager = diagnostics()
        val report = manager.createReport(
            category = "manual_report",
            module = "manual",
            description = "Relatório manual gerado pelo usuário.",
            simulatedFlag = manager.simulated,
        )
        refreshState()
        previewText.text = manager.reportText(report)
        if (!SettingsStore.load(this).sendDiagnostics) {
            val message = "Relatório manual guardado. O envio automático está desligado nas configurações."
            statusText.text = message
            statusText.announce(message)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Enviar relatório manual")
            .setMessage("Relatório manual criado e mostrado abaixo. Deseja enviar agora?")
            .setPositiveButton("Enviar agora") { _, _ -> sendPending() }
            .setNegativeButton("Não", null)
            .show()
    }

    private fun clearSent() {
        val count = diagnostics().clearSentReports()
        val message = "$count relatório(s) já enviado(s) removido(s)."
        statusText.text = message
        statusText.announce(message)
        refreshState()
        statusText.text = message
    }

    private fun clearAll() {
        if (reports.isEmpty()) {
            statusText.text = "Nenhum relatório guardado para apagar."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Apagar todos os relatórios")
            .setMessage(
                "Apagar todos os ${reports.size} relatório(s) guardados neste celular? " +
                    "Relatórios já enviados continuam no GitHub. Esta ação não pode ser desfeita."
            )
            .setPositiveButton("Apagar") { _, _ ->
                val count = diagnostics().clearAllReports()
                val message = "$count relatório(s) local(is) apagado(s)."
                refreshState()
                statusText.text = message
                statusText.announce(message)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
