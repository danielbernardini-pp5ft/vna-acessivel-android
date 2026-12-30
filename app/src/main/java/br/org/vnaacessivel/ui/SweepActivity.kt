package br.org.vnaacessivel.ui

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.device.OperationCancelledException
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.allProfiles
import br.org.vnaacessivel.domain.formatFrequencyHz
import br.org.vnaacessivel.domain.formatPointWithS21
import br.org.vnaacessivel.domain.formatSwr
import br.org.vnaacessivel.domain.groupDelaySecondsAtPoint
import br.org.vnaacessivel.domain.minSwrPoint
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class SweepActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var resultText: TextView
    private lateinit var limitsText: TextView
    private lateinit var profileSpinner: Spinner
    private lateinit var startField: EditText
    private lateinit var stopField: EditText
    private lateinit var pointsField: EditText
    private lateinit var buttonStart: Button
    private lateinit var buttonCancel: Button
    private lateinit var buttonResults: Button

    private val profiles = allProfiles()
    private var scanning = false
    private var cancelEvent: AtomicBoolean? = null
    private var suppressProfileChange = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sweep)
        setupToolbar("Varredura")

        statusText = findViewById(R.id.statusText)
        resultText = findViewById(R.id.resultText)
        limitsText = findViewById(R.id.limitsText)
        profileSpinner = findViewById(R.id.profileSpinner)
        startField = findViewById(R.id.startField)
        stopField = findViewById(R.id.stopField)
        pointsField = findViewById(R.id.pointsField)
        buttonStart = findViewById(R.id.buttonStart)
        buttonCancel = findViewById(R.id.buttonCancel)
        buttonResults = findViewById(R.id.buttonResults)

        val names = mutableListOf("Personalizado")
        names.addAll(profiles.map { it.name })
        profileSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            names,
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val measurement = vnaApp().controller.measurement
        if (measurement != null) {
            startField.setText(formatMhzValue(measurement.config.startHz))
            stopField.setText(formatMhzValue(measurement.config.stopHz))
            pointsField.setText(measurement.config.points.toString())
        } else {
            startField.setText("76")
            stopField.setText("108")
            pointsField.setText("101")
        }

        profileSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressProfileChange || position <= 0) return
                val profile = profiles[position - 1]
                startField.setText(formatMhzValue(profile.startHz))
                stopField.setText(formatMhzValue(profile.stopHz))
                statusText.text = "Perfil selecionado: ${profile.name}."
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        buttonStart.setOnClickListener { onStartClicked() }
        buttonCancel.setOnClickListener { onCancelClicked() }
        buttonResults.setOnClickListener {
            startActivity(android.content.Intent(this, MeasurementsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        val controller = vnaApp().controller
        val caps = controller.capabilities
        if (caps == null) {
            limitsText.text = "Limites do equipamento ainda não consultados."
        } else {
            val builder = StringBuilder()
            if (caps.minFrequencyHz != null && caps.maxFrequencyHz != null) {
                builder.append(
                    "Faixa do equipamento: " +
                        String.format(Locale.US, "%.6f", caps.minFrequencyHz / 1e6) + " a " +
                        String.format(Locale.US, "%.6f", caps.maxFrequencyHz / 1e6) + " MHz; "
                )
            } else {
                builder.append("Faixa do equipamento não identificada; ")
            }
            if (caps.maxPoints != null) {
                builder.append("pontos de ${caps.minPoints} a ${caps.maxPoints}.")
            } else {
                builder.append("pontos a partir de ${caps.minPoints}; máximo não confirmado.")
            }
            if (!caps.validated) builder.append(" Limites não validados com hardware real.")
            limitsText.text = builder.toString()
        }
        buttonStart.isEnabled = controller.isConnected && !scanning
        buttonCancel.isEnabled = scanning
    }

    private fun onStartClicked() {
        if (scanning) return
        val controller = vnaApp().controller
        if (!controller.isConnected) {
            val message = "Conecte o equipamento antes de iniciar a varredura."
            statusText.text = message
            showErrorDialog(message)
            return
        }
        val config = try {
            buildConfig()
        } catch (exc: Exception) {
            statusText.text = exc.message ?: "Parâmetros inválidos."
            showErrorDialog(exc.message ?: "Parâmetros inválidos.")
            return
        }
        scanning = true
        val cancel = AtomicBoolean(false)
        cancelEvent = cancel
        buttonStart.isEnabled = false
        buttonCancel.isEnabled = true
        resultText.text = ""
        val initialMessage = "Varrendo de " +
            String.format(Locale.US, "%.6f", config.startHz / 1e6) + " MHz a " +
            String.format(Locale.US, "%.6f", config.stopHz / 1e6) + " MHz com ${config.points} pontos..."
        statusText.text = initialMessage
        statusText.announce(initialMessage)
        runBackground {
            try {
                val measurement = controller.scan(
                    config,
                    progress = { message -> runOnUiThread { statusText.text = message } },
                    cancel = cancel,
                )
                runOnUiThread {
                    scanning = false
                    cancelEvent = null
                    buttonStart.isEnabled = true
                    buttonCancel.isEnabled = false
                    val best = minSwrPoint(measurement.points)
                    val decimals = vnaApp().controller.settings.decimalPlaces
                    val message = buildString {
                        append("Varredura concluída com ${measurement.points.size} pontos.")
                        if (best != null) {
                            append(
                                " Menor ROE ${formatSwr(best.second)} em " +
                                    String.format(Locale.US, "%.6f", best.first.frequencyHz / 1e6) +
                                    " MHz."
                            )
                        }
                        append(" Abra Medições para consultar todos os pontos.")
                    }
                    statusText.text = message
                    statusText.announce(message)
                    val bestIndex = if (best != null) {
                        measurement.points.indexOf(best.first)
                    } else {
                        -1
                    }
                    val values = if (best != null && bestIndex >= 0) {
                        val groupDelay = if (best.first.s21 != null) {
                            groupDelaySecondsAtPoint(measurement.points, bestIndex)
                        } else {
                            null
                        }
                        " Ponto de menor ROE: " +
                            formatPointWithS21(best.first, measurement.z0, decimals, groupDelay) + "."
                    } else {
                        ""
                    }
                    resultText.text = "Faixa: ${formatFrequencyHz(measurement.config.startHz)} a " +
                        formatFrequencyHz(measurement.config.stopHz) +
                        "; pontos: ${measurement.points.size}.$values"
                }
            } catch (exc: OperationCancelledException) {
                runOnUiThread {
                    scanning = false
                    cancelEvent = null
                    buttonStart.isEnabled = true
                    buttonCancel.isEnabled = false
                    val message = "Varredura cancelada. Nenhum resultado parcial foi aproveitado."
                    statusText.text = message
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    scanning = false
                    cancelEvent = null
                    buttonStart.isEnabled = vnaApp().controller.isConnected
                    buttonCancel.isEnabled = false
                    if (!vnaApp().controller.isConnected) {
                        statusText.text = "Equipamento desconectado durante a varredura. " +
                            "Nenhum resultado parcial foi aceito."
                    } else {
                        statusText.text = "A varredura falhou."
                        showErrorDialog(exc.message ?: "Falha na varredura.")
                    }
                }
            }
        }
    }

    private fun onCancelClicked() {
        val cancel = cancelEvent
        if (cancel != null && !cancel.get()) {
            cancel.set(true)
            cancelEvent = null
            scanning = false
            buttonCancel.isEnabled = false
            buttonStart.isEnabled = vnaApp().controller.isConnected
            statusText.text = "Cancelamento solicitado. Nenhum resultado parcial será aproveitado."
        }
    }

    private fun buildConfig(): SweepConfig {
        val startHz = parseMhz(startField.text.toString(), "a frequência inicial")
        val stopHz = parseMhz(stopField.text.toString(), "a frequência final")
        val points = pointsField.text.toString().trim().toIntOrNull()
            ?: throw IllegalArgumentException("Quantidade de pontos inválida. Informe um número inteiro.")
        return SweepConfig(startHz, stopHz, points)
    }
}
