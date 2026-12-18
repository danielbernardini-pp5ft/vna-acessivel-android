package br.org.vnaacessivel.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.data.CalibrationSlotCodec
import br.org.vnaacessivel.data.CalibrationSlotRecord
import br.org.vnaacessivel.data.CalibrationSlotStore
import br.org.vnaacessivel.domain.SweepConfig
import java.time.Instant

class CalibrationActivity : AppCompatActivity() {

    private lateinit var equipmentText: TextView
    private lateinit var calStatusText: TextView
    private lateinit var logText: TextView
    private lateinit var calStartField: EditText
    private lateinit var calStopField: EditText
    private lateinit var calPointsField: EditText
    private lateinit var slotField: EditText
    private lateinit var calNameField: EditText
    private lateinit var slotRegistryText: TextView
    private lateinit var buttonAssistant: Button
    private val actionButtons = mutableListOf<Button>()
    private val inputFields = mutableListOf<EditText>()
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calibration)
        setupToolbar("Calibração")

        equipmentText = findViewById(R.id.equipmentText)
        calStatusText = findViewById(R.id.calStatusText)
        logText = findViewById(R.id.logText)
        calStartField = findViewById(R.id.calStartField)
        calStopField = findViewById(R.id.calStopField)
        calPointsField = findViewById(R.id.calPointsField)
        slotField = findViewById(R.id.slotField)
        calNameField = findViewById(R.id.calNameField)
        slotRegistryText = findViewById(R.id.slotRegistryText)
        buttonAssistant = findViewById(R.id.buttonAssistant)

        val buttons = listOf(
            R.id.buttonAssistant,
            R.id.buttonApplyRange,
            R.id.buttonReset,
            R.id.buttonOpen,
            R.id.buttonShort,
            R.id.buttonLoad,
            R.id.buttonThru,
            R.id.buttonIsoln,
            R.id.buttonDone,
            R.id.buttonCalOn,
            R.id.buttonCalOff,
            R.id.buttonSave,
            R.id.buttonRecall,
        )
        actionButtons.addAll(buttons.map { findViewById<Button>(it) })
        inputFields.addAll(listOf(calStartField, calStopField, calPointsField, slotField, calNameField))

        val measurement = vnaApp().controller.measurement
        if (measurement != null) {
            calStartField.setText(formatMhzValue(measurement.config.startHz))
            calStopField.setText(formatMhzValue(measurement.config.stopHz))
            calPointsField.setText(measurement.config.points.toString())
        } else {
            calStartField.setText("76")
            calStopField.setText("108")
            calPointsField.setText("101")
        }

        buttonAssistant.setOnClickListener { openAssistant() }
        findViewById<Button>(R.id.buttonApplyRange).setOnClickListener { onApplyRange() }
        findViewById<Button>(R.id.buttonReset).setOnClickListener {
            confirm(
                "Calibração - Redefinir",
                "Esta ação apagará qualquer calibração existente no equipamento.\n" +
                    "Pressione Confirmar para confirmar a redefinição.",
            ) { runCommand("RESET") { app().controller.calReset() } }
        }
        findViewById<Button>(R.id.buttonOpen).setOnClickListener {
            confirm(
                "Calibração - OPEN",
                "Conecte o padrão OPEN na Porta 1.\n" +
                    "O conector OPEN é o conector sem pino central.\n" +
                    "Pressione Confirmar para coletar o padrão OPEN.",
            ) { runCommand("OPEN") { app().controller.calOpen() } }
        }
        findViewById<Button>(R.id.buttonShort).setOnClickListener {
            confirm(
                "Calibração - SHORT",
                "Conecte o padrão SHORT na Porta 1.\n" +
                    "O conector SHORT é o conector com pino central curto-circuitado.\n" +
                    "Pressione Confirmar para coletar o padrão SHORT.",
            ) { runCommand("SHORT") { app().controller.calShort() } }
        }
        findViewById<Button>(R.id.buttonLoad).setOnClickListener {
            confirm(
                "Calibração - LOAD",
                "Conecte a carga LOAD de 50 ohms na Porta 1.\n" +
                    "Pressione Confirmar para coletar o padrão LOAD.",
            ) { runCommand("LOAD") { app().controller.calLoad() } }
        }
        findViewById<Button>(R.id.buttonThru).setOnClickListener {
            confirm(
                "Calibração - THRU",
                "Conecte um cabo coaxial entre a Porta 1 e a Porta 2.\n" +
                    "Pressione Confirmar para coletar o padrão THRU.",
            ) { runCommand("THRU") { app().controller.calThru() } }
        }
        findViewById<Button>(R.id.buttonIsoln).setOnClickListener {
            confirm(
                "Calibração - ISOLN",
                "Conecte a carga LOAD de 50 ohms na Porta 2 e deixe a Porta 1 aberta.\n" +
                    "Pressione Confirmar para coletar o padrão ISOLN.",
            ) { runCommand("ISOLN") { app().controller.calIsolation() } }
        }
        findViewById<Button>(R.id.buttonDone).setOnClickListener {
            confirm(
                "Calibração - Finalizar",
                "Isso calculará os termos de erro e habilitará a correção de calibração.\n" +
                    "Pressione Confirmar para finalizar a calibração (DONE).",
            ) { runCommand("DONE") { app().controller.calDone() } }
        }
        findViewById<Button>(R.id.buttonCalOn).setOnClickListener {
            runCommand("CAL ON") { app().controller.calOn() }
        }
        findViewById<Button>(R.id.buttonCalOff).setOnClickListener {
            runCommand("CAL OFF") { app().controller.calOff() }
        }
        findViewById<Button>(R.id.buttonSave).setOnClickListener {
            val slot = parseSlot() ?: return@setOnClickListener
            val name = calNameField.text.toString().trim().ifEmpty { defaultCalibrationName() }
            val fallbackConfig = parseCalibrationConfigFallback()
            confirm(
                "Calibração - Salvar",
                "Isto salvará a calibração atual na memória $slot do equipamento.\n" +
                    "Nome no registro local: $name\n" +
                    "Pressione Confirmar para confirmar.",
            ) {
                var recorded = false
                runCommand("SAVE $slot", onSuccess = {
                    refreshSlotRegistry()
                    if (recorded) {
                        log("Registro local atualizado: slot $slot - $name.")
                    } else {
                        log("Calibração salva, mas não foi possível obter a faixa para o registro local.")
                    }
                }) {
                    val response = app().controller.saveCalibration(slot)
                    val config = app().controller.readCurrentSweepConfig() ?: fallbackConfig
                    if (config != null) {
                        CalibrationSlotStore.record(
                            applicationContext,
                            CalibrationSlotRecord(
                                slot = slot,
                                name = name,
                                startHz = config.startHz,
                                stopHz = config.stopHz,
                                points = config.points,
                                savedAt = Instant.now().toString(),
                            ),
                        )
                        recorded = true
                    }
                    response
                }
            }
        }
        findViewById<Button>(R.id.buttonRecall).setOnClickListener {
            val slot = parseSlot() ?: return@setOnClickListener
            confirm(
                "Calibração - Recuperar",
                "Isto recuperará a calibração salva na memória $slot do equipamento.\n" +
                    "Pressione Confirmar para confirmar.",
            ) { runCommand("RECALL $slot") { app().controller.loadCalibration(slot) } }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        refreshSlotRegistry()
    }

    private fun app() = vnaApp()

    private fun refreshUi() {
        val controller = app().controller
        val connected = controller.isConnected
        val info = controller.deviceInfo
        if (connected && info != null) {
            equipmentText.text = "Equipamento: ${info.model}; firmware ${info.firmware}; " +
                "porta ${controller.connectedPort}; conectado."
        } else {
            equipmentText.text = "Equipamento: desconectado."
        }
        val enabled = connected && !busy
        actionButtons.forEach { it.isEnabled = enabled }
        inputFields.forEach { it.isEnabled = enabled }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        refreshUi()
    }

    private fun defaultCalibrationName(): String {
        val start = calStartField.text.toString().trim()
        val stop = calStopField.text.toString().trim()
        return if (start.isNotEmpty() && stop.isNotEmpty()) {
            "Calibração $start–$stop MHz"
        } else {
            "Calibração sem nome"
        }
    }

    private fun parseCalibrationConfigFallback(): SweepConfig? = try {
        SweepConfig(
            startHz = parseMhz(calStartField.text.toString(), "a frequência inicial"),
            stopHz = parseMhz(calStopField.text.toString(), "a frequência final"),
            points = calPointsField.text.toString().trim().toInt(),
        )
    } catch (_: Exception) {
        null
    }

    private fun refreshSlotRegistry() {
        val records = CalibrationSlotStore.load(this).associateBy { it.slot }
        val lines = (0..4).map { slot ->
            val record = records[slot]
            if (record == null) {
                "Slot $slot: sem registro local."
            } else {
                "Slot $slot: ${record.name}; faixa de ${formatMhzValue(record.startHz)} a " +
                    "${formatMhzValue(record.stopHz)} MHz; ${record.points} pontos; " +
                    "salvo em ${CalibrationSlotCodec.formatSavedAt(record.savedAt)}."
            }
        }
        slotRegistryText.text = lines.joinToString("\n")
    }

    private fun log(message: String) {
        logText.append("$message\n")
        logText.announce(message)
    }

    private fun confirm(title: String, message: String, onConfirm: () -> Unit) {
        if (!app().controller.isConnected) {
            val text = "Conecte o equipamento antes de iniciar a calibração."
            log("ERRO: $text")
            showErrorDialog(text)
            return
        }
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Confirmar") { _, _ -> onConfirm() }
            .setNegativeButton("Cancelar") { _, _ -> log("Operação cancelada pelo usuário.") }
            .show()
    }

    private fun openAssistant() {
        if (!app().controller.isConnected) {
            val text = "Conecte o equipamento antes de abrir o assistente de calibração."
            log("ERRO: $text")
            showErrorDialog(text)
            return
        }
        if (busy) return
        startActivity(
            Intent(this, CalibrationAssistantActivity::class.java).apply {
                putExtra(CalibrationAssistantActivity.EXTRA_START, calStartField.text.toString())
                putExtra(CalibrationAssistantActivity.EXTRA_STOP, calStopField.text.toString())
                putExtra(CalibrationAssistantActivity.EXTRA_POINTS, calPointsField.text.toString())
                putExtra(CalibrationAssistantActivity.EXTRA_SLOT, slotField.text.toString())
                putExtra(CalibrationAssistantActivity.EXTRA_NAME, calNameField.text.toString())
            }
        )
    }

    private fun onApplyRange() {
        if (!app().controller.isConnected) {
            val text = "Conecte o equipamento antes de configurar a faixa."
            log("ERRO: $text")
            showErrorDialog(text)
            return
        }
        if (busy) return
        val startHz: Long
        val stopHz: Long
        val points: Int
        try {
            startHz = parseMhz(calStartField.text.toString(), "a frequência inicial")
            stopHz = parseMhz(calStopField.text.toString(), "a frequência final")
            points = calPointsField.text.toString().trim().toIntOrNull()
                ?: throw IllegalArgumentException("Quantidade de pontos inválida.")
        } catch (exc: Exception) {
            log("ERRO: ${exc.message}")
            showErrorDialog(exc.message ?: "Parâmetros inválidos.")
            return
        }
        setBusy(true)
        log("Aplicando faixa de frequência...")
        runBackground {
            try {
                val response = app().controller.applySweepConfig(startHz, stopHz, points)
                val message = "Faixa aplicada no equipamento: " +
                    String.format(java.util.Locale.US, "%.6f", startHz / 1e6) + " MHz a " +
                    String.format(java.util.Locale.US, "%.6f", stopHz / 1e6) + " MHz com " +
                    "$points pontos." + if (response.isNotEmpty()) " Resposta: $response" else ""
                runOnUiThread {
                    setBusy(false)
                    log(message)
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    setBusy(false)
                    log("ERRO ao aplicar faixa: ${exc.message}")
                    showErrorDialog(exc.message ?: "Erro ao aplicar faixa.")
                }
            }
        }
    }

    private fun parseSlot(): Int? {
        val slot = slotField.text.toString().trim().toIntOrNull()
        if (slot == null || slot !in 0..4) {
            val message = "Informe um slot de memória válido (0 a 4)."
            log("ERRO: $message")
            showErrorDialog(message)
            return null
        }
        return slot
    }

    private fun runCommand(label: String, onSuccess: (() -> Unit)? = null, command: () -> String) {
        if (busy) return
        setBusy(true)
        log("Executando $label...")
        runBackground {
            try {
                val response = command()
                val status = if (label in listOf("OPEN", "SHORT", "LOAD", "THRU", "ISOLN")) {
                    try {
                        app().controller.readCalStatus()
                    } catch (exc: Exception) {
                        "não foi possível consultar: ${exc.message}"
                    }
                } else {
                    null
                }
                runOnUiThread {
                    setBusy(false)
                    log("$label: $response")
                    if (status != null) {
                        calStatusText.text = "Estado bruto reportado pelo firmware: $status"
                    }
                    app().addHistory("Calibração $label: $response", "info")
                    onSuccess?.invoke()
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    setBusy(false)
                    log("ERRO em $label: ${exc.message}")
                    showErrorDialog(exc.message ?: "Erro na calibração.")
                    app().addHistory("Erro em $label: ${exc.message}", "erro")
                }
            }
        }
    }
}
