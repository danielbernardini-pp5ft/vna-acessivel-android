package br.org.vnaacessivel

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.ui.CalibrationActivity
import br.org.vnaacessivel.ui.ConnectionActivity
import br.org.vnaacessivel.ui.HistoryActivity
import br.org.vnaacessivel.ui.MarkersActivity
import br.org.vnaacessivel.ui.MeasurementsActivity
import br.org.vnaacessivel.ui.SettingsActivity
import br.org.vnaacessivel.ui.SweepActivity
import br.org.vnaacessivel.ui.ToolsActivity
import br.org.vnaacessivel.ui.UpdateActivity
import br.org.vnaacessivel.updater.UpdateManager

class MainActivity : AppCompatActivity() {

    private data class Area(
        val buttonId: Int,
        val target: Class<*>?,
    )

    private val areas = listOf(
        Area(R.id.button_connection, ConnectionActivity::class.java),
        Area(R.id.button_sweep, SweepActivity::class.java),
        Area(R.id.button_calibration, CalibrationActivity::class.java),
        Area(R.id.button_measurements, MeasurementsActivity::class.java),
        Area(R.id.button_markers, MarkersActivity::class.java),
        Area(R.id.button_history, HistoryActivity::class.java),
        Area(R.id.button_tools, ToolsActivity::class.java),
        Area(R.id.button_settings, SettingsActivity::class.java),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val footer = findViewById<TextView>(R.id.footer)
        footer.text = getString(R.string.main_footer, BuildConfig.VERSION_NAME)

        for (area in areas) {
            val button = findViewById<Button>(area.buttonId)
            button.contentDescription = null
            button.setOnClickListener {
                startActivity(Intent(this, area.target))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val state = UpdateManager.state(this)
        if (state.isReady && UpdateManager.shouldPrompt(this, state.latestVersionCode)) {
            UpdateManager.markPrompted(this, state.latestVersionCode)
            AlertDialog.Builder(this)
                .setTitle("Atualização disponível")
                .setMessage(
                    "A versão ${state.latestVersionName} já foi baixada e verificada. " +
                        "Deseja instalar agora?"
                )
                .setPositiveButton("Instalar agora") { _, _ ->
                    startActivity(Intent(this, UpdateActivity::class.java))
                }
                .setNegativeButton("Depois", null)
                .show()
        }
    }
}
