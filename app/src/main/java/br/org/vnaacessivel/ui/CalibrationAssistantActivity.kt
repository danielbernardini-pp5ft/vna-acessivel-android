package br.org.vnaacessivel.ui

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.application.AppController
import br.org.vnaacessivel.application.CalibrationAssistant
import br.org.vnaacessivel.application.CalibrationAssistantType
import br.org.vnaacessivel.application.CalibrationStepKind
import br.org.vnaacessivel.data.CalibrationSlotRecord
import br.org.vnaacessivel.data.CalibrationSlotStore
import br.org.vnaacessivel.device.DeviceException
import br.org.vnaacessivel.domain.SweepConfig
import com.google.android.material.appbar.MaterialToolbar
import java.time.Instant
import java.util.Locale

class CalibrationAssistantActivity : AppCompatActivity() {

    private lateinit var assistantScroll: ScrollView
    private lateinit var assistantEquipmentText: TextView
    private lateinit var setupGroup: View
    private lateinit var activeGroup: View
    private lateinit var typeRadioGroup: RadioGroup
    private lateinit var radioOsl: RadioButton
    private lateinit var radioTwoPort: RadioButton
    private lateinit var startField: EditText
    private lateinit var stopField: EditText
    private lateinit var pointsField: EditText
    private lateinit var slotField: EditText
    private lateinit var nameField: EditText
    private lateinit var buttonStartAssistant: Button
    private lateinit var stepProgressText: TextView
    private lateinit var stepTitleText: TextView
    private lateinit var stepInstructionText: TextView
    private lateinit var stepStatusText: TextView
    private lateinit var buttonAdvance: Button
    private lateinit var buttonCancelAssistant: Button

    private var started = false
    private var finished = false
    private var busy = false
    private var type: CalibrationAssistantType? = null
    private var config: SweepConfig? = null
    private var slot = 0
    private var calName = ""
    private var stepIndex = 0
    private var steps: List<CalibrationStepKind> = emptyList()
    private var statusMessage = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calibration_assistant)
        setupToolbar("Assistente de calibração")
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
            onCancelClicked()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                onCancelClicked()
            }
        })

        assistantScroll = findViewById(R.id.assistantScroll)
        assistantEquipmentText = findViewById(R.id.assistantEquipmentText)
        setupGroup = findViewById(R.id.setupGroup)
        activeGroup = findViewById(R.id.activeGroup)
        typeRadioGroup = findViewById(R.id.typeRadioGroup)
        radioOsl = findViewById(R.id.radioOsl)
        radioTwoPort = findViewById(R.id.radioTwoPort)
        startField = findViewById(R.id.startField)
        stopField = findViewById(R.id.stopField)
        pointsField = findViewById(R.id.pointsField)
        slotField = findViewById(R.id.slotField)
        nameField = findViewById(R.id.nameField)
        buttonStartAssistant = findViewById(R.id.buttonStartAssistant)
        stepProgressText = findViewById(R.id.stepProgressText)
        stepTitleText = findViewById(R.id.stepTitleText)
        stepInstructionText = findViewById(R.id.stepInstructionText)
        stepStatusText = findViewById(R.id.stepStatusText)
        buttonAdvance = findViewById(R.id.buttonAdvance)
        buttonCancelAssistant = findViewById(R.id.buttonCancelAssistant)

        val saved = savedInstanceState
        val measurement = vnaApp().controller.measurement
        val measurementConfig = measurement?.config
        startField.setText(
            saved?.getString(KEY_START)
                ?: intent.getStringExtra(EXTRA_START)
                ?: measurementConfig?.let { formatMhzValue(it.startHz) }
                ?: "76"
        )
        stopField.setText(
            saved?.getString(KEY_STOP)
                ?: intent.getStringExtra(EXTRA_STOP)
                ?: measurementConfig?.let { formatMhzValue(it.stopHz) }
                ?: "108"
        )
        pointsField.setText(
            saved?.getString(KEY_POINTS)
                ?: intent.getStringExtra(EXTRA_POINTS)
                ?: measurementConfig?.points?.toString()
                ?: vnaApp().controller.capabilities
                    ?.takeIf { it.maxPoints != null && it.maxPoints == it.minPoints }
                    ?.maxPoints?.toString()
                ?: "401"
        )
        slotField.setText(
            saved?.getString(KEY_SLOT)
                ?: intent.getStringExtra(EXTRA_SLOT)
                ?: "0"
        )
        nameField.setText(
            saved?.getString(KEY_NAME)
                ?: intent.getStringExtra(EXTRA_NAME)
                ?: ""
        )

        if (saved != null && saved.getBoolean(KEY_STARTED, false)) {
            val restoredType = saved.getString(KEY_TYPE)?.let {
                runCatching { CalibrationAssistantType.valueOf(it) }.getOrNull()
            }
            val restoredConfig = try {
                SweepConfig(
                    saved.getLong(KEY_START_HZ),
                    saved.getLong(KEY_STOP_HZ),
                    saved.getInt(KEY_POINTS_VALUE),
                )
            } catch (_: Exception) {
                null
            }
            if (restoredType != null && restoredConfig != null) {
                type = restoredType
                config = restoredConfig
                slot = saved.getInt(KEY_SLOT_VALUE, 0)
                calName = saved.getString(KEY_CAL_NAME, "")
                stepIndex = saved.getInt(KEY_STEP_INDEX, 0)
                steps = CalibrationAssistant.steps(restoredType)
                stepIndex = stepIndex.coerceIn(0, (steps.size - 1).coerceAtLeast(0))
                finished = saved.getBoolean(KEY_FINISHED, false)
                statusMessage = saved.getString(KEY_STATUS_MESSAGE, "")
                started = true
                if (restoredType == CalibrationAssistantType.FULL_2PORT) {
                    radioTwoPort.isChecked = true
                } else {
                    radioOsl.isChecked = true
                }
            }
        }

        buttonStartAssistant.setOnClickListener { onStartAssistant() }
        buttonAdvance.setOnClickListener {
            if (busy) return@setOnClickListener
            if (finished) {
                finish()
            } else {
                onAdvance()
            }
        }
        buttonCancelAssistant.setOnClickListener { onCancelClicked() }

        refreshScreen(false)
    }

    override fun onResume() {
        super.onResume()
        if (!busy) refreshScreen(false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_STARTED, started)
        outState.putBoolean(KEY_FINISHED, finished)
        outState.putString(KEY_START, startField.text.toString())
        outState.putString(KEY_STOP, stopField.text.toString())
        outState.putString(KEY_POINTS, pointsField.text.toString())
        outState.putString(KEY_SLOT, slotField.text.toString())
        outState.putString(KEY_NAME, nameField.text.toString())
        type?.let { outState.putString(KEY_TYPE, it.name) }
        config?.let {
            outState.putLong(KEY_START_HZ, it.startHz)
            outState.putLong(KEY_STOP_HZ, it.stopHz)
            outState.putInt(KEY_POINTS_VALUE, it.points)
        }
        outState.putInt(KEY_SLOT_VALUE, slot)
        outState.putString(KEY_CAL_NAME, calName)
        outState.putInt(KEY_STEP_INDEX, stepIndex)
        outState.putString(KEY_STATUS_MESSAGE, statusMessage)
    }

    private fun app() = vnaApp()

    private fun refreshEquipment() {
        val controller = app().controller
        val info = controller.deviceInfo
        assistantEquipmentText.text = if (controller.isConnected && info != null) {
            "Equipamento: ${info.model}; firmware ${info.firmware}; " +
                "porta ${controller.connectedPort}; conectado."
        } else {
            "Equipamento: desconectado."
        }
    }

    private fun applyEnabledState() {
        val connected = app().controller.isConnected
        if (!started) {
            val enabled = connected && !busy
            typeRadioGroup.isEnabled = enabled
            radioOsl.isEnabled = enabled
            radioTwoPort.isEnabled = enabled
            startField.isEnabled = enabled
            stopField.isEnabled = enabled
            pointsField.isEnabled = enabled
            slotField.isEnabled = enabled
            nameField.isEnabled = enabled
            buttonStartAssistant.isEnabled = enabled
        } else {
            buttonAdvance.isEnabled = if (finished) !busy else connected && !busy
            buttonCancelAssistant.isEnabled = !busy
        }
    }

    private fun refreshScreen(announce: Boolean) {
        refreshEquipment()
        if (!started) {
            setupGroup.visibility = View.VISIBLE
            activeGroup.visibility = View.GONE
            applyEnabledState()
            return
        }
        setupGroup.visibility = View.GONE
        activeGroup.visibility = View.VISIBLE
        applyEnabledState()
        val currentType = type
        val currentConfig = config
        if (currentType == null || currentConfig == null) {
            started = false
            refreshScreen(announce)
            return
        }
        if (finished) {
            stepProgressText.text = "Concluído"
            stepTitleText.text = "Calibração concluída"
            val verificationSuffix = if (statusMessage.isNotBlank()) "\n$statusMessage" else ""
            stepInstructionText.text =
                "A calibração ${currentType.label} de ${formatMhzValue(currentConfig.startHz)} " +
                    "a ${formatMhzValue(currentConfig.stopHz)} MHz, com ${currentConfig.points} " +
                    "pontos, foi salva no slot $slot com o nome \"$calName\".$verificationSuffix\n" +
                    "Use Salvar ou Recuperar calibração na tela Calibração para usar este slot."
            stepStatusText.text = ""
            buttonAdvance.text = "Voltar à tela de calibração"
            buttonCancelAssistant.visibility = View.GONE
            if (announce) {
                stepInstructionText.announce(
                    "Calibração concluída e salva no slot $slot com o nome $calName."
                )
            }
            return
        }
        val kind = steps.getOrNull(stepIndex) ?: CalibrationStepKind.SAVE
        val description = CalibrationAssistant.describe(
            kind, currentType, currentConfig, slot, calName
        )
        stepProgressText.text = "Etapa ${stepIndex + 1} de ${steps.size}"
        stepTitleText.text = description.title
        stepInstructionText.text = description.instruction
        stepStatusText.text = statusMessage
        buttonAdvance.text = description.actionLabel
        buttonCancelAssistant.visibility = View.VISIBLE
        assistantScroll.post { assistantScroll.fullScroll(View.FOCUS_UP) }
        if (announce) {
            stepInstructionText.announce(
                "Etapa ${stepIndex + 1} de ${steps.size}. " +
                    "${description.title}. ${description.instruction}"
            )
        }
    }

    private fun setBusy(value: Boolean, message: String = "") {
        busy = value
        if (value && message.isNotBlank()) {
            stepStatusText.text = message
        }
        applyEnabledState()
    }

    private fun defaultName(calType: CalibrationAssistantType, cfg: SweepConfig): String {
        val prefix = if (calType == CalibrationAssistantType.OSL) "OSL" else "OSL+THRU+ISOLN"
        return "$prefix ${formatMhzValue(cfg.startHz)}–${formatMhzValue(cfg.stopHz)} MHz"
    }

    private fun onStartAssistant() {
        if (busy) return
        val controller = app().controller
        if (!controller.isConnected) {
            showErrorDialog("Conecte o equipamento antes de iniciar o assistente.")
            return
        }
        try {
            val selectedType = if (radioTwoPort.isChecked) {
                CalibrationAssistantType.FULL_2PORT
            } else {
                CalibrationAssistantType.OSL
            }
            val startHz = parseMhz(startField.text.toString(), "a frequência inicial")
            val stopHz = parseMhz(stopField.text.toString(), "a frequência final")
            val points = pointsField.text.toString().trim().toIntOrNull()
                ?: throw IllegalArgumentException("Quantidade de pontos inválida.")
            val cfg = SweepConfig(startHz, stopHz, points)
            val selectedSlot = slotField.text.toString().trim().toIntOrNull()
            if (selectedSlot == null || selectedSlot !in 0..4) {
                throw IllegalArgumentException("Informe um slot de memória válido (0 a 4).")
            }
            controller.validateSweepConfig(startHz, stopHz, points)
            val rawName = nameField.text.toString().trim()
            val selectedName = rawName.ifEmpty { defaultName(selectedType, cfg) }
            type = selectedType
            config = cfg
            slot = selectedSlot
            calName = selectedName
            steps = CalibrationAssistant.steps(selectedType)
            stepIndex = 0
            finished = false
            started = true
            statusMessage = ""
            refreshScreen(true)
        } catch (exc: Exception) {
            showErrorDialog(exc.message ?: "Configuração inválida.")
        }
    }

    private fun onAdvance() {
        if (busy) return
        val controller = app().controller
        if (!controller.isConnected) {
            showErrorDialog("Conecte o equipamento para continuar a calibração.")
            refreshScreen(false)
            return
        }
        val kind = steps.getOrNull(stepIndex) ?: return
        when (kind) {
            CalibrationStepKind.PREPARE -> confirm(
                "Aplicar faixa e redefinir",
                "Isto apaga a calibração atual do NanoVNA e aplica a faixa de " +
                    "${formatMhzValue(config!!.startHz)} a " +
                    "${formatMhzValue(config!!.stopHz)} MHz com ${config!!.points} pontos.\n" +
                    "Pressione Confirmar para continuar.",
            ) { executePrepare() }
            CalibrationStepKind.OPEN -> executeCollect(kind) { it.calOpen() }
            CalibrationStepKind.SHORT -> executeCollect(kind) { it.calShort() }
            CalibrationStepKind.LOAD -> executeCollect(kind) { it.calLoad() }
            CalibrationStepKind.THRU -> executeCollect(kind) { it.calThru() }
            CalibrationStepKind.ISOLN -> executeCollect(kind) { it.calIsolation() }
            CalibrationStepKind.DONE -> executeDone()
            CalibrationStepKind.VERIFY -> executeVerify()
            CalibrationStepKind.SAVE -> confirm(
                "Salvar calibração",
                "Salvar a calibração no slot $slot com o nome \"$calName\"?\n" +
                    "Isto substitui o que houver nesse slot.",
            ) { executeSave() }
        }
    }

    private fun confirm(title: String, message: String, onConfirm: () -> Unit) {
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Confirmar") { _, _ -> onConfirm() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun executePrepare() {
        val selectedType = type ?: return
        val cfg = config ?: return
        setBusy(true, "Aplicando faixa e redefinindo a calibração...")
        runBackground {
            try {
                val controller = app().controller
                controller.applySweepConfig(cfg.startHz, cfg.stopHz, cfg.points)
                val readback = controller.readCurrentSweepConfig()
                    ?: throw DeviceException(
                        "Não foi possível confirmar a faixa aplicada no equipamento."
                    )
                if (readback.startHz != cfg.startHz || readback.stopHz != cfg.stopHz ||
                    readback.points != cfg.points
                ) {
                    throw DeviceException(
                        "A faixa aplicada não confere com a solicitada. Solicitada: " +
                            "${formatMhzValue(cfg.startHz)} a ${formatMhzValue(cfg.stopHz)} MHz, " +
                            "${cfg.points} pontos. Equipamento: ${formatMhzValue(readback.startHz)} a " +
                            "${formatMhzValue(readback.stopHz)} MHz, ${readback.points} pontos."
                    )
                }
                controller.calReset()
                val status = controller.readCalStatus()
                CalibrationAssistant.validateStatus(
                    CalibrationStepKind.PREPARE, selectedType, status
                )?.let { throw DeviceException(it) }
                onStepSuccess(
                    CalibrationStepKind.PREPARE,
                    "Faixa aplicada com ${cfg.points} pontos e calibração anterior apagada.",
                )
            } catch (exc: Exception) {
                onStepError(CalibrationStepKind.PREPARE, exc)
            }
        }
    }

    private fun executeCollect(step: CalibrationStepKind, command: (AppController) -> String) {
        val selectedType = type ?: return
        setBusy(true, "Coletando ${step.label}...")
        runBackground {
            try {
                val controller = app().controller
                val response = command(controller)
                val status = controller.readCalStatus()
                CalibrationAssistant.validateStatus(step, selectedType, status)
                    ?.let { throw DeviceException(it) }
                val tail = if (response.isNotBlank()) " Resposta: ${response.trim()}" else ""
                onStepSuccess(step, "${step.label} coletado e confirmado no NanoVNA.$tail")
            } catch (exc: Exception) {
                onStepError(step, exc)
            }
        }
    }

    private fun executeDone() {
        val selectedType = type ?: return
        setBusy(true, "Finalizando a calibração...")
        runBackground {
            try {
                val controller = app().controller
                val response = controller.calDone()
                val status = controller.readCalStatus()
                CalibrationAssistant.validateStatus(CalibrationStepKind.DONE, selectedType, status)
                    ?.let { throw DeviceException(it) }
                val tail = if (response.isNotBlank()) " Resposta: ${response.trim()}" else ""
                onStepSuccess(
                    CalibrationStepKind.DONE,
                    "Calibração finalizada e ativada no NanoVNA.$tail",
                )
            } catch (exc: Exception) {
                onStepError(CalibrationStepKind.DONE, exc)
            }
        }
    }

    private fun executeVerify() {
        val cfg = config ?: return
        val controller = app().controller
        if (controller.lastConnectionMode == "SIMULADOR") {
            onStepSuccess(
                CalibrationStepKind.VERIFY,
                "Modo simulado: a conferência física com LOAD não foi feita. " +
                    "Isto não é validação de hardware real.",
            )
            return
        }
        setBusy(true, "Fazendo varredura de conferência com LOAD na Porta 1...")
        runBackground {
            try {
                val worst = controller.verifyCalibrationWithLoad(cfg)
                    ?: throw DeviceException("A varredura de conferência não retornou pontos.")
                val swrText = String.format(Locale.US, "%.2f:1", worst.swr)
                val limitText = String.format(Locale.US, "%.2f:1", CalibrationAssistant.MAX_LOAD_SWR)
                val freqText = formatMhzValue(worst.frequencyHz)
                if (!worst.swr.isFinite() || worst.swr > CalibrationAssistant.MAX_LOAD_SWR) {
                    throw DeviceException(
                        "Conferência reprovada: ROE máxima $swrText em $freqText MHz. " +
                            "O limite é $limitText. Verifique a carga LOAD de 50 Ω na Porta 1 " +
                            "e toque em Verificar calibração novamente."
                    )
                }
                onStepSuccess(
                    CalibrationStepKind.VERIFY,
                    "Conferência aprovada: ROE máxima $swrText em $freqText MHz " +
                        "(limite $limitText).",
                )
            } catch (exc: Exception) {
                onStepError(CalibrationStepKind.VERIFY, exc)
            }
        }
    }

    private fun executeSave() {
        val cfg = config ?: return
        val selectedSlot = slot
        val selectedName = calName
        setBusy(true, "Salvando calibração no slot $selectedSlot...")
        runBackground {
            try {
                val controller = app().controller
                val response = controller.saveCalibration(selectedSlot)
                CalibrationSlotStore.record(
                    applicationContext,
                    CalibrationSlotRecord(
                        slot = selectedSlot,
                        name = selectedName,
                        startHz = cfg.startHz,
                        stopHz = cfg.stopHz,
                        points = cfg.points,
                        savedAt = Instant.now().toString(),
                    ),
                )
                val tail = if (response.isNotBlank()) " Resposta: ${response.trim()}" else ""
                onStepSuccess(
                    CalibrationStepKind.SAVE,
                    "Calibração salva no slot $selectedSlot com o nome \"$selectedName\".$tail",
                )
            } catch (exc: Exception) {
                onStepError(CalibrationStepKind.SAVE, exc)
            }
        }
    }

    private fun onStepSuccess(step: CalibrationStepKind, message: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            busy = false
            statusMessage = message
            app().addHistory("Assistente de calibração: $message", "info")
            if (step == steps.lastOrNull()) {
                finished = true
            } else {
                stepIndex = (stepIndex + 1).coerceAtMost((steps.size - 1).coerceAtLeast(0))
            }
            refreshScreen(true)
        }
    }

    private fun onStepError(step: CalibrationStepKind, exc: Exception) {
        val message = exc.message ?: "Erro durante o passo ${step.label}."
        app().controller.reportError(
            category = "calibration_error",
            module = "calibration.assistant",
            description = "Erro no passo ${step.label}: $message",
            stackTrace = exc.stackTraceToString(),
        )
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            busy = false
            statusMessage = "Erro: $message"
            app().addHistory(
                "Assistente de calibração: erro em ${step.label}: $message",
                "erro",
            )
            refreshScreen(false)
            showErrorDialog(message)
        }
    }

    private fun onCancelClicked() {
        if (busy) return
        if (!started || finished) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Cancelar assistente")
            .setMessage(
                "A calibração atual no NanoVNA não será apagada. " +
                    "Se você já coletou alguns padrões, ela pode ficar incompleta.\n" +
                    "Pressione Sair para fechar o assistente."
            )
            .setPositiveButton("Sair") { _, _ ->
                app().addHistory("Assistente de calibração cancelado pelo usuário.", "aviso")
                finish()
            }
            .setNegativeButton("Continuar no assistente", null)
            .show()
    }

    companion object {
        const val EXTRA_START = "cal_start"
        const val EXTRA_STOP = "cal_stop"
        const val EXTRA_POINTS = "cal_points"
        const val EXTRA_SLOT = "cal_slot"
        const val EXTRA_NAME = "cal_name"

        private const val KEY_STARTED = "assistant_started"
        private const val KEY_FINISHED = "assistant_finished"
        private const val KEY_START = "field_start"
        private const val KEY_STOP = "field_stop"
        private const val KEY_POINTS = "field_points"
        private const val KEY_SLOT = "field_slot"
        private const val KEY_NAME = "field_name"
        private const val KEY_TYPE = "assistant_type"
        private const val KEY_START_HZ = "assistant_start_hz"
        private const val KEY_STOP_HZ = "assistant_stop_hz"
        private const val KEY_POINTS_VALUE = "assistant_points"
        private const val KEY_SLOT_VALUE = "assistant_slot"
        private const val KEY_CAL_NAME = "assistant_name"
        private const val KEY_STEP_INDEX = "assistant_step"
        private const val KEY_STATUS_MESSAGE = "assistant_status"
    }
}
