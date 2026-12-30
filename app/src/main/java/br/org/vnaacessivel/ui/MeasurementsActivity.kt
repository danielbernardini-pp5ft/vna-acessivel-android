package br.org.vnaacessivel.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.application.AnalysisResult
import br.org.vnaacessivel.application.analyze
import br.org.vnaacessivel.application.formatAnalysis
import br.org.vnaacessivel.domain.formatMeasurementSummary
import br.org.vnaacessivel.domain.formatPointWithS21
import br.org.vnaacessivel.domain.groupDelaySecondsAtPoint
import br.org.vnaacessivel.domain.minSwrPoint

class MeasurementsActivity : AppCompatActivity() {

    private lateinit var emptyText: TextView
    private lateinit var summaryText: TextView
    private lateinit var analysisText: TextView
    private lateinit var detailText: TextView
    private lateinit var pointCountText: TextView
    private lateinit var targetField: EditText
    private lateinit var limitField: EditText
    private lateinit var pointsContainer: LinearLayout
    private lateinit var buttonPrev: Button
    private lateinit var buttonNext: Button
    private var selectedIndex = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_measurements)
        setupToolbar("Medições")

        emptyText = findViewById(R.id.emptyText)
        summaryText = findViewById(R.id.summaryText)
        analysisText = findViewById(R.id.analysisText)
        detailText = findViewById(R.id.detailText)
        pointCountText = findViewById(R.id.pointCountText)
        targetField = findViewById(R.id.targetField)
        limitField = findViewById(R.id.limitField)
        pointsContainer = findViewById(R.id.pointsContainer)
        buttonPrev = findViewById(R.id.buttonPrev)
        buttonNext = findViewById(R.id.buttonNext)

        findViewById<Button>(R.id.buttonAnalyze).setOnClickListener { onAnalyze() }
        buttonPrev.setOnClickListener { moveSelection(-1) }
        buttonNext.setOnClickListener { moveSelection(1) }
        findViewById<Button>(R.id.buttonCopyPoint).setOnClickListener {
            copyToClipboard(detailText.text.toString(), "Ponto selecionado copiado para a área de transferência.")
        }
        findViewById<Button>(R.id.buttonCopySummary).setOnClickListener {
            copyToClipboard(summaryText.text.toString(), "Resumo copiado para a área de transferência.")
        }
    }

    override fun onResume() {
        super.onResume()
        populate()
    }

    private fun populate() {
        val app = vnaApp()
        val measurement = app.controller.measurement
        pointsContainer.removeAllViews()
        selectedIndex = -1
        detailText.text = ""
        analysisText.text = ""
        buttonPrev.isEnabled = false
        buttonNext.isEnabled = false
        if (measurement == null) {
            emptyText.visibility = View.VISIBLE
            summaryText.text = ""
            pointCountText.text = "Pontos medidos"
            return
        }
        emptyText.visibility = View.GONE
        val decimals = app.controller.settings.decimalPlaces
        summaryText.text = formatMeasurementSummary(measurement, decimals, includeS21 = true)
        pointCountText.text = "Pontos medidos: ${measurement.points.size}"
        try {
            analysisText.text = formatAnalysis(analyze(measurement), decimals, includeAdvanced = true)
        } catch (_: Exception) {
            analysisText.text = ""
        }
        val density = resources.displayMetrics.density
        val padding = (8 * density).toInt()
        val minHeight = (48 * density).toInt()
        measurement.points.forEachIndexed { index, point ->
            val groupDelay = if (point.s21 != null) {
                groupDelaySecondsAtPoint(measurement.points, index)
            } else {
                null
            }
            val rowText = "Ponto ${index + 1} de ${measurement.points.size}. " +
                "Frequência: ${java.util.Locale.US.let { _ ->
                    String.format(java.util.Locale.US, "%.6f", point.frequencyHz / 1e6)
                }} MHz. " +
                formatPointWithS21(point, measurement.z0, decimals, groupDelay)
            val row = TextView(this)
            row.text = rowText
            row.textSize = 16f
            row.minHeight = minHeight
            row.setPadding(padding, padding, padding, padding)
            row.isFocusable = true
            row.isClickable = true
            row.setOnClickListener { selectIndex(index, announceText = true) }
            pointsContainer.addView(row)
        }
        buttonPrev.isEnabled = measurement.points.isNotEmpty()
        buttonNext.isEnabled = measurement.points.isNotEmpty()
        val best = minSwrPoint(measurement.points)
        val initialIndex = if (best != null) {
            measurement.points.indexOf(best.first).coerceAtLeast(0)
        } else {
            0
        }
        selectIndex(initialIndex, announceText = false)
    }

    private fun selectIndex(index: Int, announceText: Boolean) {
        val measurement = vnaApp().controller.measurement ?: return
        if (index < 0 || index >= measurement.points.size) return
        selectedIndex = index
        val point = measurement.points[index]
        val decimals = vnaApp().controller.settings.decimalPlaces
        val groupDelay = if (point.s21 != null) {
            groupDelaySecondsAtPoint(measurement.points, index)
        } else {
            null
        }
        val text = "Ponto ${index + 1} de ${measurement.points.size}: " +
            formatPointWithS21(point, measurement.z0, decimals, groupDelay)
        detailText.text = text
        if (announceText) detailText.announce(text)
    }

    private fun moveSelection(delta: Int) {
        val measurement = vnaApp().controller.measurement ?: return
        if (measurement.points.isEmpty()) return
        val next = (selectedIndex + delta).coerceIn(0, measurement.points.size - 1)
        selectIndex(next, announceText = true)
    }

    private fun onAnalyze() {
        val app = vnaApp()
        val controller = app.controller
        if (controller.measurement == null) {
            val message = "Não há medição para analisar."
            detailText.text = message
            showErrorDialog(message)
            return
        }
        try {
            val targetText = targetField.text.toString().trim()
            val targetHz = if (targetText.isEmpty()) null else parseMhz(targetText, "a frequência-alvo")
            val limit = limitField.text.toString().trim().replace(",", ".").toDoubleOrNull()
                ?: throw IllegalArgumentException("Limite de ROE inválido.")
            if (!limit.isFinite() || limit <= 1.0) {
                throw IllegalArgumentException("O limite de ROE deve ser maior que 1:1.")
            }
            val result: AnalysisResult = analyze(controller.measurement!!, targetHz, limit)
            analysisText.text = formatAnalysis(
                result,
                controller.settings.decimalPlaces,
                includeAdvanced = true,
            )
        } catch (exc: Exception) {
            val message = exc.message ?: "Erro na análise."
            analysisText.text = message
            showErrorDialog(message)
        }
    }

    private fun copyToClipboard(text: String, message: String) {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("VNA Acessível", text))
        vnaApp().addHistory(message, "info")
        detailText.announce(message)
    }
}
