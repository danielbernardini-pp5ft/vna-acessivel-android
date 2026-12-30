package br.org.vnaacessivel.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import br.org.vnaacessivel.R
import br.org.vnaacessivel.updater.InstallResult
import br.org.vnaacessivel.updater.UpdateManager
import java.util.concurrent.Executors

class UpdateActivity : AppCompatActivity() {

    private lateinit var versionText: TextView
    private lateinit var statusText: TextView
    private lateinit var notesText: TextView
    private lateinit var buttonCheckUpdate: Button
    private lateinit var buttonInstallUpdate: Button
    private val executor = Executors.newSingleThreadExecutor()
    private var busy = false

    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_update)
        setupToolbar("Atualização do aplicativo")

        versionText = findViewById(R.id.versionText)
        statusText = findViewById(R.id.statusText)
        notesText = findViewById(R.id.notesText)
        buttonCheckUpdate = findViewById(R.id.buttonCheckUpdate)
        buttonInstallUpdate = findViewById(R.id.buttonInstallUpdate)

        buttonCheckUpdate.setOnClickListener { checkNow() }
        buttonInstallUpdate.setOnClickListener { installNow() }

        if (Build.VERSION.SDK_INT >= 33 &&
            UpdateManager.manifestUrl().isNotBlank() &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private fun refresh() {
        val state = UpdateManager.state(this)
        versionText.text = UpdateManager.currentVersionLabel()
        notesText.text = state.notes
        notesText.visibility = if (state.notes.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        buttonCheckUpdate.isEnabled = !busy
        buttonInstallUpdate.isEnabled = !busy && state.isReady
        if (!busy) {
            val message = state.message.ifEmpty {
                "Verifique se existe uma versão nova do aplicativo."
            }
            statusText.text = message
        }
    }

    private fun checkNow() {
        if (busy) return
        busy = true
        buttonCheckUpdate.isEnabled = false
        buttonInstallUpdate.isEnabled = false
        setStatus("Verificando atualizações...")
        executor.execute {
            var failure: String? = null
            val state = try {
                UpdateManager.checkAndDownloadBlocking(applicationContext)
            } catch (exc: Exception) {
                failure = exc.message ?: exc.javaClass.simpleName
                null
            }
            runOnUiThread {
                busy = false
                refresh()
                if (state == null) {
                    val message = "Não foi possível verificar atualizações" +
                        if (failure != null) ": $failure." else "."
                    vnaApp().controller.reportError("update_error", "ui.update", message)
                    setStatus(message)
                } else {
                    statusText.text = state.message
                    statusText.announce(state.message)
                }
            }
        }
    }

    private fun installNow() {
        when (UpdateManager.install(this)) {
            InstallResult.STARTED ->
                setStatus("Instalador aberto. Confirme a instalação na tela do sistema.")
            InstallResult.NEEDS_UNKNOWN_SOURCES_PERMISSION ->
                setStatus(
                    "Permita instalar aplicativos desconhecidos para o VNA Acessível " +
                        "e toque em Instalar atualização novamente."
                )
            InstallResult.NO_APK ->
                setStatus("Nenhuma atualização baixada. Toque em Verificar atualizações agora.")
        }
    }

    private fun setStatus(message: String) {
        statusText.text = message
        statusText.announce(message)
    }
}
