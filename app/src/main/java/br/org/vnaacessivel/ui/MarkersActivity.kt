package br.org.vnaacessivel.ui

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.domain.Marker
import br.org.vnaacessivel.domain.formatMarker

class MarkersActivity : AppCompatActivity() {

    private lateinit var emptyText: TextView
    private lateinit var markersContainer: LinearLayout
    private lateinit var detailText: TextView
    private lateinit var markerFreqField: EditText
    private lateinit var markerNameField: EditText
    private lateinit var interpolateCheck: CheckBox
    private var selectedMarkerId: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_markers)
        setupToolbar("Marcadores")

        emptyText = findViewById(R.id.emptyText)
        markersContainer = findViewById(R.id.markersContainer)
        detailText = findViewById(R.id.detailText)
        markerFreqField = findViewById(R.id.markerFreqField)
        markerNameField = findViewById(R.id.markerNameField)
        interpolateCheck = findViewById(R.id.interpolateCheck)

        findViewById<Button>(R.id.buttonCreateMarker).setOnClickListener { onCreateMarker() }
        findViewById<Button>(R.id.buttonRenameMarker).setOnClickListener { onRenameMarker() }
        findViewById<Button>(R.id.buttonRemoveMarker).setOnClickListener { onRemoveMarker() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val app = vnaApp()
        val measurement = app.controller.measurement
        val markers = app.controller.markers
        markersContainer.removeAllViews()
        if (measurement == null) {
            emptyText.text = "Nenhuma medição. Faça primeiro uma varredura na área Varredura."
            emptyText.visibility = View.VISIBLE
            selectedMarkerId = null
            return
        }
        if (markers.isEmpty()) {
            emptyText.text = "Nenhum marcador. Informe a frequência e crie um marcador."
            emptyText.visibility = View.VISIBLE
        } else {
            emptyText.visibility = View.GONE
        }
        val density = resources.displayMetrics.density
        val padding = (8 * density).toInt()
        val minHeight = (48 * density).toInt()
        val decimals = app.controller.settings.decimalPlaces
        for (marker in markers) {
            val text = formatMarker(marker, measurement, decimals, includeS21 = true)
            val row = TextView(this)
            row.text = text
            row.textSize = 16f
            row.minHeight = minHeight
            row.setPadding(padding, padding, padding, padding)
            row.isFocusable = true
            row.isClickable = true
            row.setOnClickListener { selectMarker(marker, text) }
            markersContainer.addView(row)
        }
        val selected = markers.firstOrNull { it.id == selectedMarkerId }
        if (selected == null) {
            selectedMarkerId = null
            detailText.text = ""
        } else {
            detailText.text = formatMarker(selected, measurement, decimals, includeS21 = true)
        }
    }

    private fun selectMarker(marker: Marker, text: String) {
        selectedMarkerId = marker.id
        markerNameField.setText(marker.name)
        detailText.text = text
        detailText.announce(text)
    }

    private fun onCreateMarker() {
        val app = vnaApp()
        val controller = app.controller
        if (controller.measurement == null) {
            val message = "Não há medição para criar marcador."
            detailText.text = message
            showErrorDialog(message)
            return
        }
        try {
            val frequencyHz = parseMhz(markerFreqField.text.toString(), "a frequência do marcador")
            val marker = controller.createMarker(
                frequencyHz,
                interpolate = interpolateCheck.isChecked,
            )
            selectedMarkerId = marker.id
            refresh()
            val measurement = controller.measurement!!
            val text = formatMarker(marker, measurement, controller.settings.decimalPlaces, includeS21 = true)
            detailText.text = text
            detailText.announce(text)
        } catch (exc: Exception) {
            val message = exc.message ?: "Não foi possível criar o marcador."
            detailText.text = message
            showErrorDialog(message)
        }
    }

    private fun onRenameMarker() {
        val app = vnaApp()
        val controller = app.controller
        val markerId = selectedMarkerId
        if (markerId == null) {
            val message = "Selecione um marcador na lista antes de renomear."
            detailText.text = message
            detailText.announce(message)
            return
        }
        val name = markerNameField.text.toString().trim()
        if (name.isEmpty()) {
            val message = "O nome do marcador não pode ficar vazio."
            detailText.text = message
            showErrorDialog(message)
            return
        }
        try {
            controller.renameMarker(markerId, name)
        } catch (exc: Exception) {
            showErrorDialog(exc.message ?: "Erro ao renomear marcador.")
            return
        }
        refresh()
        detailText.announce("Marcador renomeado para $name.")
        detailText.text = detailText.text.toString() + " Marcador renomeado para $name."
    }

    private fun onRemoveMarker() {
        val app = vnaApp()
        val controller = app.controller
        val markerId = selectedMarkerId
        if (markerId == null) {
            val message = "Selecione um marcador na lista antes de remover."
            detailText.text = message
            detailText.announce(message)
            return
        }
        controller.removeMarker(markerId)
        selectedMarkerId = null
        refresh()
        val message = "Marcador removido."
        detailText.text = message
        detailText.announce(message)
    }
}
