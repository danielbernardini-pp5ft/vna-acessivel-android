package br.org.vnaacessivel.application

import br.org.vnaacessivel.data.measurementFromJson
import br.org.vnaacessivel.data.measurementToJson
import br.org.vnaacessivel.device.DeviceException
import br.org.vnaacessivel.device.NanoVna
import br.org.vnaacessivel.device.SimulatedTransport
import br.org.vnaacessivel.device.Transport
import br.org.vnaacessivel.domain.AppSettings
import br.org.vnaacessivel.domain.BatteryStatus
import br.org.vnaacessivel.domain.DeviceCapabilities
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.Marker
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SdFile
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SwrMaximum
import br.org.vnaacessivel.domain.interpolateAtFrequency
import br.org.vnaacessivel.domain.maxSwrPoint
import br.org.vnaacessivel.domain.nearestPoint
import java.util.concurrent.atomic.AtomicBoolean

class ControllerError(message: String) : Exception(message)

class AppController(
    val settings: AppSettings,
    private val log: (String, String) -> Unit = { _, _ -> },
    private val settingsSaver: (AppSettings) -> Unit = {},
) {
    var device: NanoVna? = null
        private set
    var transport: Transport? = null
        private set
    var deviceInfo: DeviceInfo? = null
        private set
    var batteryStatus: BatteryStatus? = null
        private set
    var capabilities: DeviceCapabilities? = null
        private set
    var measurement: Measurement? = null
    var markers: MutableList<Marker> = mutableListOf()
    var connectedPort: String? = null
        private set
    var lastConnectionMode: String? = null
        private set

    val isConnected: Boolean
        get() = device != null

    fun connectSimulated(): DeviceInfo {
        disconnect()
        val simulated = SimulatedTransport()
        val info = connectTransport(simulated, "SIMULADOR")
        lastConnectionMode = "SIMULADOR"
        return info
    }

    fun connectUsb(transport: Transport, label: String = "USB"): DeviceInfo {
        disconnect()
        val info = connectTransport(transport, label)
        lastConnectionMode = "USB"
        return info
    }

    private fun connectTransport(transport: Transport, label: String): DeviceInfo {
        val driver = NanoVna(transport)
        val info = try {
            driver.connect()
        } catch (exc: Exception) {
            this.device = null
            this.transport = null
            this.deviceInfo = null
            this.capabilities = null
            throw exc
        }
        this.device = driver
        this.transport = transport
        this.deviceInfo = info
        this.capabilities = driver.capabilities
        this.connectedPort = label
        log("Conectado a ${info.model}; firmware ${info.firmware}.", "info")
        return info
    }

    fun disconnect() {
        try {
            device?.disconnect()
        } catch (_: Exception) {
        }
        device = null
        transport = null
        deviceInfo = null
        capabilities = null
        batteryStatus = null
        if (connectedPort != null) {
            log("Desconectado de $connectedPort.", "info")
        }
        connectedPort = null
    }

    fun scan(
        config: SweepConfig,
        progress: ((String) -> Unit)? = null,
        cancel: AtomicBoolean? = null,
    ): Measurement {
        val driver = device ?: throw DeviceException("Conecte o equipamento antes de medir.")
        val points = driver.scan(config, progress, cancel)
        val result = Measurement(
            config = config,
            points = points,
            device = driver.info,
            z0 = settings.z0,
        )
        measurement = result
        markers = result.markers
        log(
            "Medição concluída: ${points.size} pontos entre " +
                String.format(java.util.Locale.US, "%.6f", config.startHz / 1e6) + " MHz e " +
                String.format(java.util.Locale.US, "%.6f", config.stopHz / 1e6) + " MHz.",
            "info",
        )
        return result
    }

    fun scanS21(
        config: SweepConfig,
        progress: ((String) -> Unit)? = null,
        cancel: AtomicBoolean? = null,
    ): Measurement {
        val driver = device ?: throw DeviceException("Conecte o equipamento antes de medir S21.")
        val points = driver.scan(config, progress, cancel)
        if (points.isEmpty() || points.any { it.s21 == null }) {
            throw DeviceException(
                "O equipamento não retornou dados de transmissão S21 para esta medição."
            )
        }
        val result = Measurement(
            config = config,
            points = points,
            device = driver.info,
            z0 = settings.z0,
        )
        log(
            "Medição S21 concluída: ${points.size} pontos entre " +
                String.format(java.util.Locale.US, "%.6f", config.startHz / 1e6) + " MHz e " +
                String.format(java.util.Locale.US, "%.6f", config.stopHz / 1e6) + " MHz.",
            "info",
        )
        return result
    }

    fun analyze(targetFrequencyHz: Long? = null, swrLimit: Double = 2.0): AnalysisResult {
        val current = measurement ?: throw ControllerError("Não há medição para analisar.")
        return analyze(current, targetFrequencyHz, swrLimit)
    }

    fun createMarker(
        frequencyHz: Long,
        name: String? = null,
        interpolate: Boolean = false,
        note: String = "",
    ): Marker {
        val current = measurement ?: throw ControllerError("Não há medição para criar marcador.")
        if (current.points.isEmpty()) {
            throw ControllerError("A medição não possui pontos.")
        }
        val storedFrequency: Long
        val estimated: Boolean
        if (interpolate) {
            val lowest = current.points.minOf { it.frequencyHz }
            val highest = current.points.maxOf { it.frequencyHz }
            if (frequencyHz < lowest || frequencyHz > highest) {
                throw ControllerError(
                    "A frequência está fora da faixa medida; não é possível " +
                        "interpolar com os dados disponíveis."
                )
            }
            val point = interpolateAtFrequency(current.points, frequencyHz)
                ?: throw ControllerError("Não foi possível interpolar a frequência.")
            storedFrequency = frequencyHz
            val measured = nearestPoint(current.points, frequencyHz)
            estimated = measured == null || measured.frequencyHz != frequencyHz
            @Suppress("UNUSED_VARIABLE")
            val ignored = point
        } else {
            val point = nearestPoint(current.points, frequencyHz)
                ?: throw ControllerError("Não foi possível localizar o ponto mais próximo.")
            storedFrequency = point.frequencyHz
            estimated = false
        }
        val markerId = (markers.maxOfOrNull { it.id } ?: 0) + 1
        val marker = Marker(
            id = markerId,
            name = name ?: "Marcador $markerId",
            frequencyHz = storedFrequency,
            estimated = estimated,
            note = note,
        )
        markers.add(marker)
        syncMarkersToMeasurement()
        log("Marcador criado: ${marker.name}.", "info")
        return marker
    }

    fun createMarkerAtPoint(frequencyHz: Long, name: String? = null): Marker =
        createMarker(frequencyHz, name, interpolate = false)

    fun removeMarker(markerId: Int) {
        markers.removeAll { it.id == markerId }
        syncMarkersToMeasurement()
        log("Marcador $markerId removido.", "info")
    }

    private fun syncMarkersToMeasurement() {
        val current = measurement ?: return
        if (current.markers !== markers) {
            current.markers.clear()
            current.markers.addAll(markers)
        }
    }

    fun renameMarker(markerId: Int, name: String) {
        val marker = markers.firstOrNull { it.id == markerId }
            ?: throw ControllerError("Marcador não encontrado.")
        marker.name = name
        log("Marcador $markerId renomeado para $name.", "info")
    }

    fun measurementJson(): String {
        val current = measurement ?: throw ControllerError("Não há medição para salvar.")
        if (current.markers !== markers) {
            current.markers.clear()
            current.markers.addAll(markers)
        }
        return measurementToJson(current)
    }

    fun loadMeasurementJson(text: String): Measurement {
        val loaded = measurementFromJson(text)
        measurement = loaded
        markers = loaded.markers.toMutableList()
        log("Medição carregada.", "info")
        return loaded
    }

    fun exportCsvText(): String {
        val current = measurement ?: throw ControllerError("Não há medição para exportar.")
        log("CSV preparado para exportação.", "info")
        return exportCsvText(current, includeS21 = true)
    }

    fun exportTxtText(targetFrequencyHz: Long? = null, swrLimit: Double = 2.0): String {
        val current = measurement ?: throw ControllerError("Não há medição para exportar.")
        log("TXT preparado para exportação.", "info")
        return exportTxtText(current, swrLimit, targetFrequencyHz, includeS21 = true)
    }

    fun exportTouchstoneText(): String {
        val current = measurement ?: throw ControllerError("Não há medição para exportar.")
        log("Touchstone preparado para exportação.", "info")
        return exportTouchstoneS1pText(current)
    }

    fun readCalStatus(): String {
        val driver = device ?: throw DeviceException("Conecte o equipamento para consultar a calibração.")
        return driver.readCalStatus()
    }

    /**
     * Faz uma varredura de conferência com a calibração ativa, sem substituir a
     * medição atual. Devolve a pior ROE encontrada na faixa.
     */
    fun verifyCalibrationWithLoad(config: SweepConfig, cancel: AtomicBoolean? = null): SwrMaximum? {
        val driver = device ?: throw DeviceException(
            "Conecte o equipamento para conferir a calibração com a carga LOAD."
        )
        val points = driver.scan(config, null, cancel)
        return maxSwrPoint(points)
    }

    fun readBatteryStatus(): BatteryStatus? {
        val driver = device ?: return null
        val status = driver.readBatteryStatus()
        batteryStatus = status
        return status
    }

    fun calReset(): String = requireDevice("Conecte o equipamento para redefinir a calibração.").calReset()

    fun calOpen(): String = requireDevice("Conecte o equipamento para coletar o padrão OPEN.").calOpen()

    fun calShort(): String = requireDevice("Conecte o equipamento para coletar o padrão SHORT.").calShort()

    fun calLoad(): String = requireDevice("Conecte o equipamento para coletar o padrão LOAD.").calLoad()

    fun calThru(): String = requireDevice("Conecte o equipamento para coletar o padrão THRU.").calThru()

    fun calIsolation(): String = requireDevice("Conecte o equipamento para coletar o padrão ISOLN.").calIsolation()

    fun calDone(): String = requireDevice("Conecte o equipamento para finalizar a calibração.").calDone()

    fun calOn(): String = requireDevice("Conecte o equipamento para habilitar a correção.").calOn()

    fun calOff(): String = requireDevice("Conecte o equipamento para desabilitar a correção.").calOff()

    fun saveCalibration(slot: Int): String =
        requireDevice("Conecte o equipamento para salvar a calibração.").saveCalibration(slot)

    fun loadCalibration(slot: Int): String =
        requireDevice("Conecte o equipamento para recuperar a calibração.").loadCalibration(slot)

    fun listSdFiles(): List<SdFile> =
        requireDevice("Conecte o equipamento para listar o cartão SD.").listSdFiles()

    fun readSdFile(name: String): ByteArray =
        requireDevice("Conecte o equipamento para ler o cartão SD.").readSdFile(name)

    fun deleteSdFile(name: String): String =
        requireDevice("Conecte o equipamento para excluir do cartão SD.").deleteSdFile(name)

    fun validateSweepConfig(startHz: Long, stopHz: Long, points: Int) {
        val driver = device ?: throw DeviceException("Conecte o equipamento antes de validar a faixa.")
        driver.validateConfig(SweepConfig(startHz, stopHz, points))
    }

    fun applySweepConfig(startHz: Long, stopHz: Long, points: Int): String {
        val driver = device ?: throw DeviceException("Conecte o equipamento antes de aplicar a faixa.")
        return driver.applySweepConfig(SweepConfig(startHz, stopHz, points))
    }

    /** Lê do equipamento a faixa e os pontos ativos no momento, sem alterar nada. */
    fun readCurrentSweepConfig(): SweepConfig? {
        val driver = device ?: return null
        val response = try {
            driver.diagnosticCommand("sweep", 3.0)
        } catch (_: Exception) {
            return null
        }
        val parts = response.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size < 3) return null
        return try {
            SweepConfig(parts[0].toLong(), parts[1].toLong(), parts[2].toInt())
        } catch (_: Exception) {
            null
        }
    }

    fun diagnosticReport(): String {
        val driver = device ?: throw DeviceException("Conecte o equipamento para gerar o diagnóstico.")
        val commands = listOf(
            "info" to 3.0,
            "version" to 3.0,
            "help" to 5.0,
            "sweep" to 3.0,
            "SN" to 3.0,
            "cal" to 3.0,
            "vbat" to 3.0,
            "frequencies" to 5.0,
            "data 0" to 8.0,
        )
        val sections = mutableListOf(
            "Diagnóstico somente leitura do NanoVNA",
            "Modo: somente leitura (sem gravação de firmware ou calibração)",
            "Conexão: ${connectedPort ?: "desconhecido"}",
            "",
        )
        for ((command, timeout) in commands) {
            sections.add("===== Comando: $command =====")
            try {
                val response = driver.diagnosticCommand(command, timeout)
                sections.add(response.ifEmpty { "(sem resposta textual)" })
            } catch (exc: Exception) {
                sections.add("ERRO: ${exc.message}")
            }
            sections.add("")
        }
        return sections.joinToString("\n")
    }

    fun saveSettings() {
        try {
            settingsSaver(settings)
            log("Configurações salvas.", "info")
        } catch (exc: Exception) {
            throw ControllerError("Não foi possível salvar configurações: ${exc.message}")
        }
    }

    private fun requireDevice(message: String): NanoVna =
        device ?: throw DeviceException(message)
}
