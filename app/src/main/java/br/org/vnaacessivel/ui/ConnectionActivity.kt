package br.org.vnaacessivel.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import br.org.vnaacessivel.R
import br.org.vnaacessivel.device.NanoVnaUsb
import br.org.vnaacessivel.domain.formatBatteryReading
import br.org.vnaacessivel.device.UsbCdcTransport
import java.util.Locale

class ConnectionActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var deviceInfo: TextView
    private lateinit var batteryText: TextView
    private lateinit var logText: TextView
    private lateinit var buttonConnect: Button
    private lateinit var buttonDisconnect: Button
    private lateinit var buttonReconnect: Button
    private lateinit var buttonBattery: Button
    private lateinit var simulatedCheck: CheckBox
    private lateinit var simulationNote: TextView
    private var busy = false
    private var batteryLoading = false
    private var pendingDevice: UsbDevice? = null
    private var receiversRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val device = @Suppress("DEPRECATION")
                    intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val target = device ?: pendingDevice
                    if (granted && target != null) {
                        connectUsbDevice(target)
                    } else {
                        busy = false
                        val message = "Permissão de acesso ao USB negada."
                        setStatus(message)
                        vnaApp().controller.reportError("usb_permission", "device.usb", message)
                        refreshUi()
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = @Suppress("DEPRECATION")
                    intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val app = vnaApp()
                    val current = app.controller.transport as? UsbCdcTransport
                    if (current != null && (device == null || current.device.deviceName == device.deviceName)) {
                        app.onUsbDetached(device?.deviceName)
                        setStatus("Equipamento desconectado. Conecte novamente para continuar.")
                        refreshUi()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_connection)
        setupToolbar("Conexão")

        statusText = findViewById(R.id.statusText)
        deviceInfo = findViewById(R.id.deviceInfo)
        batteryText = findViewById(R.id.batteryText)
        logText = findViewById(R.id.logText)
        buttonConnect = findViewById(R.id.buttonConnect)
        buttonDisconnect = findViewById(R.id.buttonDisconnect)
        buttonReconnect = findViewById(R.id.buttonReconnect)
        buttonBattery = findViewById(R.id.buttonBattery)
        simulatedCheck = findViewById(R.id.simulatedCheck)
        simulationNote = findViewById(R.id.simulationNote)

        buttonConnect.setOnClickListener { onConnectClicked() }
        buttonReconnect.setOnClickListener { onReconnectClicked() }
        buttonDisconnect.setOnClickListener { onDisconnectClicked() }
        buttonBattery.setOnClickListener { loadBattery(force = true) }
        simulatedCheck.setOnCheckedChangeListener { _, checked ->
            simulationNote.visibility = if (checked) android.view.View.VISIBLE else android.view.View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        if (!receiversRegistered) {
            val filter = IntentFilter().apply {
                addAction(ACTION_USB_PERMISSION)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(
                this,
                usbReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiversRegistered = true
        }
        refreshUi()
    }

    override fun onPause() {
        super.onPause()
        if (receiversRegistered) {
            try {
                unregisterReceiver(usbReceiver)
            } catch (_: Exception) {
            }
            receiversRegistered = false
        }
    }

    private fun onConnectClicked() {
        if (busy) return
        if (simulatedCheck.isChecked) {
            connectSimulated()
        } else {
            connectUsb()
        }
    }

    private fun onReconnectClicked() {
        if (busy) return
        when (vnaApp().controller.lastConnectionMode) {
            "SIMULADOR" -> connectSimulated()
            "USB" -> connectUsb()
            else -> setStatus("Nenhuma conexão anterior para reconectar.")
        }
    }

    private fun onDisconnectClicked() {
        if (busy) return
        vnaApp().controller.disconnect()
        vnaApp().addHistory("Equipamento desconectado.", "info")
        setStatus("Desconectado.")
        refreshUi()
    }

    private fun connectSimulated() {
        busy = true
        setStatus("Conectando ao simulador...")
        refreshUi()
        runBackground {
            try {
                val info = vnaApp().controller.connectSimulated()
                runOnUiThread {
                    busy = false
                    setStatus("Conectado ao simulador: ${info.model}; firmware ${info.firmware}.")
                    refreshUi()
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    busy = false
                    setStatus("Falha na conexão: ${exc.message}")
                    refreshUi()
                    showErrorDialog(exc.message ?: "Falha ao conectar ao simulador.")
                }
            }
        }
    }

    private fun connectUsb() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = NanoVnaUsb.findDevices(manager)
        if (devices.isEmpty()) {
            val message = "Nenhum NanoVNA encontrado na porta USB. " +
                "Conecte o equipamento com um adaptador OTG ou marque Usar simulador."
            setStatus(message)
            showErrorDialog(message)
            return
        }
        val device = devices.first()
        pendingDevice = device
        if (manager.hasPermission(device)) {
            connectUsbDevice(device)
            return
        }
        busy = true
        setStatus("Solicitando permissão de acesso ao USB...")
        refreshUi()
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
        val pendingIntent = android.app.PendingIntent.getBroadcast(
            this,
            0,
            intent,
            android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.requestPermission(device, pendingIntent)
    }

    private fun connectUsbDevice(device: UsbDevice) {
        busy = true
        setStatus("Conectando por USB a ${NanoVnaUsb.describe(device)}...")
        refreshUi()
        runBackground {
            try {
                val transport = UsbCdcTransport(applicationContext, device)
                val info = vnaApp().controller.connectUsb(transport, "USB")
                runOnUiThread {
                    busy = false
                    setStatus("Conectado: ${info.model}; firmware ${info.firmware}.")
                    refreshUi()
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    busy = false
                    try {
                        vnaApp().controller.disconnect()
                    } catch (_: Exception) {
                    }
                    setStatus("Falha na conexão USB: ${exc.message}")
                    refreshUi()
                    showErrorDialog(exc.message ?: "Falha na conexão USB.")
                }
            }
        }
    }

    private fun setStatus(message: String) {
        statusText.text = message
        statusText.announce(message)
    }

    private fun loadBattery(force: Boolean) {
        val controller = vnaApp().controller
        if (batteryLoading || !controller.isConnected) return
        if (!force && controller.batteryStatus != null) return
        batteryLoading = true
        buttonBattery.isEnabled = false
        if (controller.batteryStatus == null) {
            batteryText.text = "Bateria do NanoVNA: consultando..."
        }
        runBackground {
            try {
                controller.readBatteryStatus()
            } catch (_: Exception) {
            }
            runOnUiThread {
                batteryLoading = false
                refreshUi()
            }
        }
    }

    private fun refreshUi() {
        val app = vnaApp()
        val controller = app.controller
        val connected = controller.isConnected
        val info = controller.deviceInfo
        val caps = controller.capabilities

        buttonConnect.isEnabled = !connected && !busy
        buttonDisconnect.isEnabled = connected && !busy
        buttonReconnect.isEnabled = !connected && !busy && controller.lastConnectionMode != null
        buttonBattery.isEnabled = connected && !busy && !batteryLoading
        simulatedCheck.isEnabled = !connected && !busy

        val battery = controller.batteryStatus
        batteryText.text = when {
            !connected -> "Bateria do NanoVNA: não consultada."
            battery == null -> "Bateria do NanoVNA: consultando..."
            battery.supported -> "Bateria do NanoVNA: ${formatBatteryReading(battery.voltageMv)}"
            else -> "Bateria do NanoVNA: não disponível neste firmware."
        }

        if (connected && info != null) {
            statusText.text = "Conectado: ${info.model}; firmware ${info.firmware}; " +
                (controller.connectedPort ?: "")
            val lines = mutableListOf(
                "Modelo: ${info.model}",
                "Firmware: ${info.firmware}",
                "Número de série: ${info.serial.ifEmpty { "não informado" }}",
                "Conexão: ${controller.connectedPort ?: ""}",
            )
            if (caps != null) {
                if (caps.minFrequencyHz != null && caps.maxFrequencyHz != null) {
                    lines.add(
                        "Faixa detectada: " +
                            String.format(Locale.US, "%.6f", caps.minFrequencyHz / 1e6) + " a " +
                            String.format(Locale.US, "%.6f", caps.maxFrequencyHz / 1e6) + " MHz"
                    )
                } else {
                    lines.add("Faixa de frequência: não identificada.")
                }
                lines.add(
                    if (caps.maxPoints != null && caps.maxPoints == caps.minPoints) {
                        "Pontos por varredura: quantidade fixa de ${caps.minPoints}"
                    } else {
                        "Pontos por varredura: mínimo ${caps.minPoints}, máximo " +
                            (caps.maxPoints?.toString() ?: "não confirmado")
                    }
                )
                lines.add("Varredura pelo comando scan: " + if (caps.supportsScan) "suportada" else "não detectada")
                lines.add("Pontos configuráveis no comando sweep: " + if (caps.supportsSweepPoints) "sim" else "não (pontos fixos)")
                lines.add("Medição S21 disponível: " + if (caps.supportsS21) "sim" else "não detectada")
                lines.add("Estado de calibração consultável: " + if (caps.supportsCalStatus) "sim" else "não detectado")
                lines.add("Cartão SD (comandos do firmware): " + if (caps.supportsSdCard) "disponível" else "não detectado")
                lines.add("Validação com hardware real: " + if (caps.validated) "registrada" else "pendente")
                if (caps.notes.isNotEmpty()) {
                    lines.add("Observações:")
                    caps.notes.forEach { lines.add("- $it") }
                }
            }
            if (info.infoText.isNotEmpty()) {
                lines.add("")
                lines.add("Resposta de identificação:")
                lines.add(info.infoText)
            }
            deviceInfo.text = lines.joinToString("\n")
            if (battery == null) loadBattery(force = false)
        } else if (!busy) {
            statusText.text = "Desconectado."
            deviceInfo.text = "Nenhum equipamento conectado."
        }

        logText.text = app.history.joinToString("\n") {
            "[${it.timestamp}] ${it.category.uppercase()}: ${it.message}"
        }
    }

    companion object {
        const val ACTION_USB_PERMISSION = "br.org.vnaacessivel.USB_PERMISSION"
    }
}
