package br.org.vnaacessivel.ui

import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class ToolsActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var diagnosticText: TextView
    private var pendingContent: String = ""
    private var pendingLabel: String = ""

    private val createJson = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        writeUri(uri)
    }
    private val createCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        writeUri(uri)
    }
    private val createTxt = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        writeUri(uri)
    }
    private val createS1p = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        writeUri(uri)
    }
    private val openJson = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        readUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tools)
        setupToolbar("Ferramentas")

        statusText = findViewById(R.id.statusText)
        diagnosticText = findViewById(R.id.diagnosticText)

        findViewById<Button>(R.id.buttonSaveJson).setOnClickListener {
            runAction("Salvar medição") {
                pendingContent = vnaApp().controller.measurementJson()
                pendingLabel = "Medição salva"
                createJson.launch(defaultName("json"))
            }
        }
        findViewById<Button>(R.id.buttonOpenJson).setOnClickListener {
            openJson.launch(arrayOf("*/*"))
        }
        findViewById<Button>(R.id.buttonExportCsv).setOnClickListener {
            runAction("Exportar CSV") {
                pendingContent = vnaApp().controller.exportCsvText()
                pendingLabel = "CSV exportado"
                createCsv.launch(defaultName("csv"))
            }
        }
        findViewById<Button>(R.id.buttonExportTxt).setOnClickListener {
            runAction("Exportar TXT") {
                pendingContent = vnaApp().controller.exportTxtText()
                pendingLabel = "TXT exportado"
                createTxt.launch(defaultName("txt"))
            }
        }
        findViewById<Button>(R.id.buttonExportS1p).setOnClickListener {
            runAction("Exportar Touchstone") {
                pendingContent = vnaApp().controller.exportTouchstoneText()
                pendingLabel = "Touchstone exportado"
                createS1p.launch(defaultName("s1p"))
            }
        }
        findViewById<Button>(R.id.buttonSdCard).setOnClickListener {
            startActivity(android.content.Intent(this, SdCardActivity::class.java))
        }
        findViewById<Button>(R.id.buttonReports).setOnClickListener {
            startActivity(android.content.Intent(this, DiagnosticsActivity::class.java))
        }
        findViewById<Button>(R.id.buttonDiagnostic).setOnClickListener { onDiagnostic() }
        findViewById<Button>(R.id.buttonCheckUpdate).setOnClickListener {
            startActivity(android.content.Intent(this, UpdateActivity::class.java))
        }
    }

    private fun runAction(label: String, block: () -> Unit) {
        try {
            block()
        } catch (exc: Exception) {
            val message = "${exc.message ?: "Erro em $label."}"
            setStatus(message)
            showErrorDialog(message)
        }
    }

    private fun writeUri(uri: Uri?) {
        if (uri == null) {
            setStatus("Operação cancelada.")
            return
        }
        try {
            contentResolver.openOutputStream(uri)?.use { output ->
                output.write(pendingContent.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("Não foi possível abrir o arquivo para escrita.")
            val message = "$pendingLabel em ${uri.lastPathSegment ?: "arquivo escolhido"}."
            setStatus(message)
            vnaApp().addHistory(message, "info")
        } catch (exc: Exception) {
            val message = "Falha ao salvar o arquivo: ${exc.message}"
            setStatus(message)
            showErrorDialog(message)
        }
    }

    private fun readUri(uri: Uri?) {
        if (uri == null) {
            setStatus("Operação cancelada.")
            return
        }
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: throw IllegalStateException("Não foi possível abrir o arquivo.")
            val measurement = vnaApp().controller.loadMeasurementJson(text)
            val message = "Medição carregada: ${measurement.points.size} pontos, " +
                "faixa de ${measurement.config.startHz} a ${measurement.config.stopHz} Hz."
            setStatus(message)
            statusText.announce(message)
        } catch (exc: Exception) {
            val message = "Arquivo de medição inválido: ${exc.message}"
            setStatus(message)
            showErrorDialog(message)
        }
    }

    private fun onDiagnostic() {
        val controller = vnaApp().controller
        if (!controller.isConnected) {
            val message = "Conecte o equipamento para gerar o diagnóstico."
            setStatus(message)
            showErrorDialog(message)
            return
        }
        setStatus("Executando diagnóstico somente leitura...")
        runBackground {
            try {
                val report = controller.diagnosticReport()
                runOnUiThread {
                    diagnosticText.text = report
                    setStatus("Diagnóstico concluído. Nenhum parâmetro persistente foi alterado.")
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    val message = "Falha no diagnóstico: ${exc.message}"
                    setStatus(message)
                    showErrorDialog(message)
                }
            }
        }
    }

    private fun setStatus(message: String) {
        statusText.text = message
        statusText.announce(message)
    }

    private fun defaultName(extension: String): String {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        return "medicao_$stamp.$extension"
    }
}
