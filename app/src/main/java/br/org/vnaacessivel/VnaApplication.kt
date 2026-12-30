package br.org.vnaacessivel

import android.app.Application
import br.org.vnaacessivel.application.AppController
import br.org.vnaacessivel.data.SettingsStore
import br.org.vnaacessivel.device.UsbCdcTransport
import br.org.vnaacessivel.diagnostics.DiagnosticsManager
import br.org.vnaacessivel.diagnostics.DiagnosticsScheduler
import br.org.vnaacessivel.updater.UpdateManager
import br.org.vnaacessivel.updater.UpdateScheduler
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class HistoryEntry(
    val timestamp: String,
    val category: String,
    val message: String,
)

class VnaApplication : Application() {

    lateinit var controller: AppController
        private set

    lateinit var diagnostics: DiagnosticsManager
        private set

    private val historyList = mutableListOf<HistoryEntry>()
    private val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")

    val history: List<HistoryEntry>
        get() = synchronized(historyList) { historyList.toList() }

    override fun onCreate() {
        super.onCreate()
        val settings = SettingsStore.load(this)
        diagnostics = DiagnosticsManager(this)
        installCrashReporter()
        controller = AppController(
            settings = settings,
            log = { message, category -> addHistory(message, category) },
            settingsSaver = { SettingsStore.save(this, it) },
            diagnostics = diagnostics,
        )
        addHistory("Aplicativo iniciado.", "info")
        diagnostics.event(
            "app_start",
            "app",
            "Aplicativo iniciado.",
            mapOf("version" to BuildConfig.VERSION_NAME, "version_code" to BuildConfig.VERSION_CODE.toString()),
        )
        DiagnosticsScheduler.schedulePeriodic(this)
        if (settings.sendDiagnostics) {
            diagnostics.requestUpload()
        }
        UpdateScheduler.schedule(this)
        if (UpdateManager.manifestUrl().isNotBlank()) {
            Thread({
                try {
                    UpdateManager.checkAndDownloadBlocking(applicationContext)
                } catch (_: Exception) {
                }
            }, "vna-update-check").start()
        }
    }

    private fun installCrashReporter() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val settings = SettingsStore.load(this)
                diagnostics.submitError(
                    category = "crash",
                    module = "app.crash",
                    description = "Erro não tratado: ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
                    stackTrace = throwable.stackTraceToString(),
                    simulatedFlag = diagnostics.simulated,
                    autoUpload = settings.sendDiagnostics,
                )
            } catch (_: Exception) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    fun addHistory(message: String, category: String = "info") {
        val entry = HistoryEntry(
            timestamp = LocalDateTime.now().format(formatter),
            category = category,
            message = message,
        )
        synchronized(historyList) {
            historyList.add(entry)
            if (historyList.size > 2000) {
                historyList.removeAt(0)
            }
        }
    }

    fun clearHistory() {
        synchronized(historyList) {
            historyList.clear()
        }
    }

    fun onUsbDetached(deviceName: String?) {
        val current = controller.transport as? UsbCdcTransport ?: return
        if (deviceName == null || current.device.deviceName == deviceName) {
            controller.disconnect()
            addHistory(
                "Equipamento USB desconectado. Nenhum resultado parcial foi aceito.",
                "aviso",
            )
        }
    }
}
