package br.org.vnaacessivel.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R

class SettingsActivity : AppCompatActivity() {

    private lateinit var decimalsField: EditText
    private lateinit var z0Field: EditText
    private lateinit var announceSpinner: Spinner
    private lateinit var sendDiagnosticsCheck: CheckBox
    private lateinit var statusText: TextView
    private val levels = listOf("normal", "curto", "nenhum")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        setupToolbar("Configurações")

        decimalsField = findViewById(R.id.decimalsField)
        z0Field = findViewById(R.id.z0Field)
        announceSpinner = findViewById(R.id.announceSpinner)
        sendDiagnosticsCheck = findViewById(R.id.checkSendDiagnostics)
        statusText = findViewById(R.id.statusText)

        announceSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            levels,
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        findViewById<Button>(R.id.buttonSaveSettings).setOnClickListener { onSave() }
    }

    override fun onResume() {
        super.onResume()
        val settings = vnaApp().controller.settings
        decimalsField.setText(settings.decimalPlaces.toString())
        z0Field.setText(if (settings.z0 % 1.0 == 0.0) settings.z0.toLong().toString() else settings.z0.toString())
        val index = levels.indexOf(settings.announceLevel)
        announceSpinner.setSelection(if (index >= 0) index else 0)
        sendDiagnosticsCheck.isChecked = settings.sendDiagnostics
    }

    private fun onSave() {
        val decimals = decimalsField.text.toString().trim().toIntOrNull()
        if (decimals == null || decimals !in 0..9) {
            val message = "Casas decimais inválidas. Use um número entre 0 e 9."
            statusText.text = message
            showErrorDialog(message, report = false)
            return
        }
        val z0 = z0Field.text.toString().trim().replace(",", ".").toDoubleOrNull()
        if (z0 == null || !z0.isFinite() || z0 <= 0) {
            val message = "Z0 inválido. Use um número positivo, por exemplo 50."
            statusText.text = message
            showErrorDialog(message, report = false)
            return
        }
        val settings = vnaApp().controller.settings
        val wasSendingDiagnostics = settings.sendDiagnostics
        settings.decimalPlaces = decimals
        settings.z0 = z0
        settings.announceLevel = levels[announceSpinner.selectedItemPosition.coerceIn(0, levels.size - 1)]
        settings.sendDiagnostics = sendDiagnosticsCheck.isChecked
        try {
            vnaApp().controller.saveSettings()
        } catch (exc: Exception) {
            val message = exc.message ?: "Não foi possível salvar as configurações."
            statusText.text = message
            showErrorDialog(message)
            return
        }
        if (settings.sendDiagnostics && !wasSendingDiagnostics) {
            vnaApp().diagnostics.requestUpload()
        }
        val reportsText = if (settings.sendDiagnostics) "ligados" else "desligados"
        val message = "Configurações aplicadas: $decimals casas decimais, Z0 ${settings.z0} ohms, relatórios automáticos $reportsText."
        statusText.text = message
        statusText.announce(message)
    }
}
