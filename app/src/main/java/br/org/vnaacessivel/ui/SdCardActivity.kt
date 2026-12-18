package br.org.vnaacessivel.ui

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.domain.SdFile
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.Locale

class SdCardActivity : AppCompatActivity() {

    private lateinit var equipmentText: TextView
    private lateinit var statusText: TextView
    private lateinit var filesContainer: LinearLayout
    private lateinit var buttonRefresh: Button

    private var busy = false
    private var pendingFileName: String = ""
    private val actionButtons = mutableListOf<Button>()

    private val createDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> writeUri(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sd_card)
        setupToolbar("Cartão SD do NanoVNA")

        equipmentText = findViewById(R.id.sdEquipmentText)
        statusText = findViewById(R.id.sdStatusText)
        filesContainer = findViewById(R.id.sdFilesContainer)
        buttonRefresh = findViewById(R.id.buttonRefreshSd)

        pendingFileName = savedInstanceState?.getString(KEY_PENDING_FILE) ?: ""
        buttonRefresh.setOnClickListener { refreshFileList(showErrors = true) }
        refreshEquipment()
        if (vnaApp().controller.isConnected) {
            refreshFileList(showErrors = false)
        } else {
            setStatus("Conecte o equipamento para acessar o cartão SD.")
        }
        updateControls()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_FILE, pendingFileName)
    }

    override fun onResume() {
        super.onResume()
        refreshEquipment()
        updateControls()
    }

    private fun refreshEquipment() {
        val controller = vnaApp().controller
        val info = controller.deviceInfo
        equipmentText.text = if (controller.isConnected && info != null) {
            "Equipamento: ${info.model}; firmware ${info.firmware}; conectado."
        } else {
            "Equipamento: desconectado."
        }
    }

    private fun updateControls() {
        val connected = vnaApp().controller.isConnected
        buttonRefresh.isEnabled = connected && !busy
        actionButtons.forEach { it.isEnabled = connected && !busy }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        updateControls()
    }

    private fun setStatus(message: String) {
        statusText.text = message
        statusText.announce(message)
    }

    private fun refreshFileList(showErrors: Boolean, successMessage: String? = null) {
        if (busy) return
        val controller = vnaApp().controller
        if (!controller.isConnected) {
            val message = "Conecte o equipamento para acessar o cartão SD."
            setStatus(message)
            if (showErrors) showErrorDialog(message)
            return
        }
        setBusy(true)
        setStatus("Lendo a lista de arquivos do cartão SD...")
        runBackground {
            try {
                val files = controller.listSdFiles()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    renderFiles(files)
                    val message = successMessage ?: if (files.isEmpty()) {
                        "Nenhum arquivo encontrado no cartão SD."
                    } else {
                        "${files.size} arquivo(s) encontrado(s) no cartão SD."
                    }
                    setStatus(message)
                }
            } catch (exc: Exception) {
                val message = exc.message ?: "Falha ao ler o cartão SD."
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    filesContainer.removeAllViews()
                    actionButtons.clear()
                    updateControls()
                    setStatus(message)
                    vnaApp().addHistory("Cartão SD: $message", "erro")
                    if (showErrors) showErrorDialog(message)
                }
            }
        }
    }

    private fun renderFiles(files: List<SdFile>) {
        filesContainer.removeAllViews()
        actionButtons.clear()
        if (files.isEmpty()) {
            updateControls()
            return
        }
        val density = resources.displayMetrics.density
        val buttonMinHeight = (56 * density).toInt()
        val spacing = (6 * density).toInt()
        for (file in files) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(0, 0, 0, (12 * density).toInt())
            }
            val title = TextView(this).apply {
                text = "${file.name}\nTamanho: ${formatFileSize(file.sizeBytes)}"
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setPadding(0, 0, 0, (4 * density).toInt())
            }
            val buttonRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            val download = MaterialButton(this).apply {
                text = "Baixar"
                contentDescription = "Baixar arquivo ${file.name}"
                minHeight = buttonMinHeight
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).also {
                    it.marginEnd = spacing
                }
                setOnClickListener { downloadFile(file) }
            }
            val delete = MaterialButton(this).apply {
                text = "Excluir"
                contentDescription = "Excluir arquivo ${file.name}"
                minHeight = buttonMinHeight
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { confirmDelete(file) }
            }
            actionButtons.add(download)
            actionButtons.add(delete)
            buttonRow.addView(download)
            buttonRow.addView(delete)
            row.addView(title)
            row.addView(buttonRow)
            filesContainer.addView(row)
        }
        updateControls()
    }

    private val pendingTempFile: File get() = File(cacheDir, "sd_download.tmp")
    private val pendingNameFile: File get() = File(cacheDir, "sd_download.name")

    private fun downloadFile(file: SdFile) {
        if (busy) return
        val controller = vnaApp().controller
        if (!controller.isConnected) {
            val message = "Conecte o equipamento para baixar o arquivo."
            setStatus(message)
            showErrorDialog(message)
            return
        }
        setBusy(true)
        setStatus("Baixando ${file.name} do cartão SD...")
        runBackground {
            try {
                val data = controller.readSdFile(file.name)
                pendingTempFile.writeBytes(data)
                pendingNameFile.writeText(file.name)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    pendingFileName = file.name
                    setStatus("Arquivo ${file.name} lido (${formatFileSize(data.size.toLong())}). Escolha onde salvar.")
                    try {
                        createDocument.launch(file.name)
                    } catch (exc: Exception) {
                        cleanupPending()
                        setBusy(false)
                        val message = "Não foi possível abrir o seletor de arquivos: ${exc.message}"
                        setStatus(message)
                        showErrorDialog(message)
                    }
                }
            } catch (exc: Exception) {
                cleanupPending()
                val message = exc.message ?: "Falha ao baixar ${file.name}."
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    setStatus(message)
                    showErrorDialog(message)
                }
            }
        }
    }

    private fun writeUri(uri: Uri?) {
        val name = pendingFileName.ifEmpty {
            runCatching { pendingNameFile.readText() }.getOrDefault("")
        }
        pendingFileName = ""
        if (uri == null) {
            cleanupPending()
            setBusy(false)
            setStatus("Operação cancelada.")
            return
        }
        if (name.isEmpty() || !pendingTempFile.exists()) {
            cleanupPending()
            setBusy(false)
            val message = "Não foi possível identificar o arquivo baixado. Tente baixar novamente."
            setStatus(message)
            showErrorDialog(message)
            return
        }
        setBusy(true)
        setStatus("Salvando $name...")
        runBackground {
            try {
                val size = pendingTempFile.length()
                pendingTempFile.inputStream().use { input ->
                    contentResolver.openOutputStream(uri)?.use { output ->
                        input.copyTo(output)
                    } ?: throw IllegalStateException("Não foi possível abrir o arquivo para escrita.")
                }
                cleanupPending()
                val message = "Arquivo $name salvo em " +
                    "${uri.lastPathSegment ?: "arquivo escolhido"} " +
                    "(${formatFileSize(size)})."
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    setStatus(message)
                    vnaApp().addHistory(message, "info")
                }
            } catch (exc: Exception) {
                val message = "Falha ao salvar $name: ${exc.message}"
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    setStatus(message)
                    showErrorDialog(message)
                }
            } finally {
                cleanupPending()
            }
        }
    }

    private fun cleanupPending() {
        runCatching { if (pendingTempFile.exists()) pendingTempFile.delete() }
        runCatching { if (pendingNameFile.exists()) pendingNameFile.delete() }
    }

    private fun confirmDelete(file: SdFile) {
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle("Excluir arquivo do cartão SD")
            .setMessage("Excluir \"${file.name}\" do cartão SD?\nIsto não pode ser desfeito.")
            .setPositiveButton("Excluir") { _, _ -> deleteFile(file) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun deleteFile(file: SdFile) {
        if (busy) return
        val controller = vnaApp().controller
        if (!controller.isConnected) {
            val message = "Conecte o equipamento para excluir o arquivo."
            setStatus(message)
            showErrorDialog(message)
            return
        }
        setBusy(true)
        setStatus("Excluindo ${file.name} do cartão SD...")
        runBackground {
            try {
                controller.deleteSdFile(file.name)
                val message = "Arquivo excluído do cartão SD: ${file.name}."
                vnaApp().addHistory(message, "info")
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    refreshFileList(showErrors = true, successMessage = message)
                }
            } catch (exc: Exception) {
                val message = exc.message ?: "Falha ao excluir ${file.name}."
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    setStatus(message)
                    showErrorDialog(message)
                }
            }
        }
    }

    private fun formatFileSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes bytes"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    companion object {
        private const val KEY_PENDING_FILE = "pending_file"
    }
}
