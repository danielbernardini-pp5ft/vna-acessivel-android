package br.org.vnaacessivel.device

import br.org.vnaacessivel.domain.BatteryStatus
import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.DeviceCapabilities
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.SdFile
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.parseBatteryMillivolts
import br.org.vnaacessivel.domain.sortPoints
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

class NanoVna(
    private val transport: Transport,
    private val defaultTimeout: Double = DEFAULT_TIMEOUT,
    private val fixedSweepWaitMs: Long = FIXED_SWEEP_WAIT_MS,
    private val protocolLogger: ((String, String, Long, String) -> Unit)? = null,
) : Device {

    private var currentInfo = DeviceInfo()
    private var currentCapabilities = DeviceCapabilities()
    private var connected = false
    private var sweepPausedForCal = false

    override val capabilities: DeviceCapabilities
        get() = currentCapabilities

    override val info: DeviceInfo
        get() = currentInfo

    override fun connect(): DeviceInfo {
        transport.open()
        connected = true
        try {
            currentInfo = identify()
        } catch (exc: Exception) {
            connected = false
            try {
                transport.close()
            } catch (_: Exception) {
            }
            throw exc
        }
        return currentInfo
    }

    override fun disconnect() {
        connected = false
        sweepPausedForCal = false
        try {
            transport.close()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun identify(): DeviceInfo {
        // Modelos e firmwares diferentes podem não ter todos os comandos de
        // identificação. Tenta cada um sem impedir a conexão dos demais.
        // O NanoVNA-F original responde "Command not recognised." aos comandos
        // que não existem. Essas respostas de erro não são dados do equipamento.
        val infoText = cleanProbeText(try {
            command("info")
        } catch (_: VnaException) {
            ""
        })
        val versionText = cleanProbeText(try {
            command("version")
        } catch (_: VnaException) {
            ""
        })
        val helpText = cleanProbeText(try {
            command("help", 5.0)
        } catch (_: VnaException) {
            ""
        })
        val currentSweep = try {
            command("sweep")
        } catch (_: VnaException) {
            ""
        }
        val serialNumber = cleanProbeText(try {
            command("SN")
        } catch (_: VnaException) {
            ""
        })
        var identified = infoText.isNotEmpty() || versionText.isNotEmpty() || helpText.isNotEmpty() ||
            parseSweepTriplet(currentSweep) != null
        if (!identified) {
            // O NanoVNA-F original não tem info/version/help úteis, mas responde ao estado de calibração.
            val calProbe = try {
                command("cal")
            } catch (_: VnaException) {
                ""
            }
            val lowerCal = calProbe.lowercase()
            identified = lowerCal.contains("load") || lowerCal.contains("open") ||
                lowerCal.contains("short") || lowerCal.contains("cal'ed")
        }
        if (!identified) {
            connected = false
            try {
                transport.close()
            } catch (_: Exception) {
            }
            throw DeviceException(
                "O equipamento USB não respondeu aos comandos de um NanoVNA compatível."
            )
        }
        val fallbackModel = cleanModelName((transport as? DeviceIdentityHint)?.fallbackModel)
            ?.takeIf { it.lowercase().contains("nanovna") || it.lowercase().contains("vna") }
        val infoModel = parseModel(infoText)
        val versionModel = parseModel(versionText)
        var model = when {
            infoModel != null && !infoModel.equals("nanovna", ignoreCase = true) -> infoModel
            versionModel != null -> versionModel
            infoModel != null -> infoModel
            else -> fallbackModel?.takeIf { it.isNotBlank() } ?: "desconhecido"
        }
        val fixed101 = isFixed101Console(infoText, helpText, currentSweep, model)
        if (fixed101 && !model.lowercase().contains("nanovna")) {
            // Fingerprint do console do NanoVNA-F original: sem comando scan,
            // sweep responde 3 números com 101 pontos e help lista pause/resume.
            model = "NanoVNA-F"
        }
        val firmware = parseFirmware(versionText, fixed101)
        currentInfo = DeviceInfo(
            model = model,
            firmware = firmware,
            serial = parseSerial(serialNumber),
            infoText = infoText,
            helpText = helpText,
            identified = true,
        )
        currentCapabilities = buildCapabilities(infoText, helpText, currentSweep, model)
        return currentInfo
    }

    @Synchronized
    override fun scan(
        config: SweepConfig,
        progress: ((String) -> Unit)?,
        cancel: AtomicBoolean?,
    ): List<SweepPoint> {
        if (!connected) {
            throw DeviceException("Conecte o equipamento antes de iniciar a varredura.")
        }
        validateConfig(config)
        checkCancel(cancel)
        progress?.invoke(
            "Iniciando varredura de " +
                String.format(java.util.Locale.US, "%.6f", config.startHz / 1e6) + " MHz a " +
                String.format(java.util.Locale.US, "%.6f", config.stopHz / 1e6) + " MHz " +
                "com ${config.points} pontos."
        )
        val errors = mutableListOf<String>()
        var points: List<SweepPoint>? = null
        // Apenas no NanoVNA-F 1.0.2 com sweep por pontos: a varredura contínua
        // ativa faz scan/sweep expirarem. Pausa durante a medição e retoma no fim.
        val pauseForScan = shouldPauseSweepForScan()
        if (pauseForScan) {
            try {
                command("pause")
                sweepPausedForCal = true
            } catch (_: Exception) {
            }
        }
        try {
            if (currentCapabilities.supportsScan) {
                try {
                    points = scanAscii(config, cancel)
                } catch (exc: OperationCancelledException) {
                    throw exc
                } catch (exc: DeviceException) {
                    errors.add(exc.message ?: "")
                }
            }
            if (points == null) {
                try {
                    points = sweepAndData(config, cancel)
                } catch (exc: OperationCancelledException) {
                    throw exc
                } catch (exc: DeviceException) {
                    errors.add(exc.message ?: "")
                }
            }
        } finally {
            if (pauseForScan) resumeSweepAfterCal()
        }
        if (points == null) {
            val parts = errors.map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }
            val detail = if (parts.isNotEmpty()) parts.joinToString("; ") + "." else "resposta inválida."
            throw DeviceException("Não foi possível concluir a varredura: $detail")
        }
        checkCancel(cancel)
        if (points.size != config.points) {
            throw DeviceException(
                "Varredura incompleta: recebidos " +
                    "${points.size} de ${config.points} pontos. " +
                    "O resultado não foi aceito como medição válida."
            )
        }
        val sorted = sortPoints(points)
        progress?.invoke("Varredura concluída com ${sorted.size} pontos.")
        return sorted
    }

    private fun shouldManageSweepForCal(): Boolean {
        val caps = currentCapabilities
        if (caps.minPoints == 101 && caps.maxPoints == 101 && !caps.supportsSweepPoints) {
            return true
        }
        val helpLower = currentInfo.helpText.lowercase()
        return isOriginalFModel(currentInfo.model) &&
            Regex("\\bpause\\b").containsMatchIn(helpLower) &&
            Regex("\\bresume\\b").containsMatchIn(helpLower) &&
            Regex("\\bsweep\\b").containsMatchIn(helpLower)
    }

    private fun shouldPauseSweepForScan(): Boolean =
        currentCapabilities.supportsSweepPoints && shouldManageSweepForCal()

    private fun resumeSweepAfterCal() {
        if (!sweepPausedForCal) return
        try {
            command("resume")
        } catch (_: Exception) {
        }
        sweepPausedForCal = false
    }

    @Synchronized
    fun readCalStatus(): String {
        if (!shouldManageSweepForCal()) return command("cal")
        if (!sweepPausedForCal) {
            try {
                command("pause")
                sweepPausedForCal = true
            } catch (_: Exception) {
            }
        }
        var lastError: DeviceException? = null
        try {
            // O firmware 1.0.2 do NanoVNA-F pode demorar a responder ao estado
            // da calibração enquanto a varredura contínua está ativa.
            repeat(2) { attempt ->
                try {
                    return command("cal", max(defaultTimeout, CAL_TIMEOUT))
                } catch (exc: DeviceException) {
                    lastError = exc
                    val message = (exc.message ?: "").lowercase()
                    if ("tempo esgotado" !in message && "timeout" !in message) throw exc
                    if (attempt == 0) Thread.sleep(500L)
                }
            }
            if (lastError != null) throw lastError!!
            return ""
        } finally {
            resumeSweepAfterCal()
        }
    }

    /** Lê a tensão da bateria pelo comando vbat do firmware, quando disponível. */
    @Synchronized
    fun readBatteryStatus(): BatteryStatus {
        return try {
            val raw = command("vbat", max(defaultTimeout, 3.0))
            val voltageMv = parseBatteryMillivolts(raw)
            BatteryStatus(voltageMv, raw, voltageMv != null)
        } catch (exc: DeviceException) {
            BatteryStatus(null, exc.message ?: "", false)
        }
    }

    @Synchronized
    fun calReset(): String = command("cal reset", max(defaultTimeout, CAL_TIMEOUT))

    @Synchronized
    fun calOpen(): String = fixedCalCommand("cal open")

    @Synchronized
    fun calShort(): String = fixedCalCommand("cal short")

    @Synchronized
    fun calLoad(): String = fixedCalCommand("cal load")

    @Synchronized
    fun calThru(): String = fixedCalCommand("cal thru")

    @Synchronized
    fun calIsolation(): String = fixedCalCommand("cal isoln")

    @Synchronized
    fun calDone(): String = command("cal done", max(defaultTimeout, CAL_TIMEOUT))

    @Synchronized
    fun calOn(): String = command("cal on")

    @Synchronized
    fun calOff(): String = command("cal off")

    @Synchronized
    fun saveCalibration(slot: Int): String {
        if (slot !in 0..4) {
            throw DeviceException("O slot de calibração deve estar entre 0 e 4.")
        }
        return command("save $slot")
    }

    @Synchronized
    fun loadCalibration(slot: Int): String {
        if (slot !in 0..4) {
            throw DeviceException("O slot de calibração deve estar entre 0 e 4.")
        }
        return command("recall $slot")
    }

    @Synchronized
    fun listSdFiles(): List<SdFile> {
        if (!connected) throw DeviceException("Conecte o equipamento para listar o cartão SD.")
        val response = command("sd_list", max(defaultTimeout, 6.0)).trim()
        if (response.isEmpty()) return emptyList()
        if (response.contains("err: no card", ignoreCase = true)) {
            throw DeviceException("Cartão microSD não encontrado ou não inserido no NanoVNA.")
        }
        val lower = response.lowercase()
        if (lower.contains("sd_list?") || lower.contains("usage:") ||
            lower.contains("not recognised") || lower.contains("not recognized")
        ) {
            throw DeviceException("Este firmware não oferece a listagem do cartão SD.")
        }
        return parseSdFileList(response)
    }

    @Synchronized
    fun readSdFile(name: String): ByteArray {
        if (!connected) throw DeviceException("Conecte o equipamento para ler o cartão SD.")
        validateSdFileName(name)
        val commandText = "sd_read $name"
        val echo = (commandText + "\r\n").toByteArray(Charsets.US_ASCII)
        try {
            transport.resetInputBuffer()
            transport.write((commandText + "\r").toByteArray(Charsets.US_ASCII))
            val header = transport.readExact(echo.size + 4, 8.0)
            if (!header.copyOfRange(0, echo.size).contentEquals(echo)) {
                val rest = runCatching { transport.readUntil(PROMPT, 2.0) }.getOrNull()
                val raw = String(header + (rest ?: ByteArray(0)), Charsets.US_ASCII)
                    .replace("ch>", "")
                    .trim()
                throw DeviceException(
                    "Resposta inesperada ao ler \"$name\" do cartão SD: " +
                        raw.take(160)
                )
            }
            val offset = echo.size
            val size = (header[offset].toLong() and 0xFF) or
                ((header[offset + 1].toLong() and 0xFF) shl 8) or
                ((header[offset + 2].toLong() and 0xFF) shl 16) or
                ((header[offset + 3].toLong() and 0xFF) shl 24)
            if (size > MAX_SD_FILE_BYTES) {
                val rest = runCatching { transport.readUntil(PROMPT, 2.0) }.getOrNull()
                val raw = String(
                    header.copyOfRange(offset, offset + 4) + (rest ?: ByteArray(0)),
                    Charsets.US_ASCII,
                ).replace("ch>", "").trim()
                throw DeviceException(describeSdReadError(raw, name))
            }
            val data = if (size > 0L) {
                val timeout = max(10.0, 8.0 + size / 100_000.0)
                transport.readExact(size.toInt(), timeout)
            } else {
                ByteArray(0)
            }
            runCatching { transport.readUntil(PROMPT, 5.0) }
            return data
        } catch (exc: TransportTimeout) {
            throw DeviceException("Tempo esgotado ao ler \"$name\" do cartão SD.")
        } catch (exc: TransportException) {
            connected = false
            throw DeviceException(exc.message ?: "Falha de comunicação ao ler o cartão SD.")
        }
    }

    @Synchronized
    fun deleteSdFile(name: String): String {
        if (!connected) throw DeviceException("Conecte o equipamento para excluir do cartão SD.")
        validateSdFileName(name)
        val response = command("sd_delete $name", max(defaultTimeout, 6.0)).trim()
        if (response.contains("err: no card", ignoreCase = true)) {
            throw DeviceException("Cartão microSD não encontrado ou não inserido no NanoVNA.")
        }
        if (response.contains("delete:", ignoreCase = true) && response.endsWith(" OK")) {
            return response
        }
        throw DeviceException(
            "Não foi possível excluir \"$name\" do cartão SD." +
                if (response.isNotEmpty()) " Resposta: $response" else ""
        )
    }

    private fun validateSdFileName(name: String) {
        if (name.isBlank() || name.length > 48) {
            throw DeviceException("Nome de arquivo do cartão SD inválido: \"$name\".")
        }
        if (name.any { it.code < 0x20 || it == ' ' || it == '\t' || it == '"' || it == '\'' }) {
            throw DeviceException(
                "O console do NanoVNA não aceita nomes com espaços ou aspas: \"$name\"."
            )
        }
    }

    private fun parseSdFileList(response: String): List<SdFile> {
        val files = mutableListOf<SdFile>()
        for (rawLine in response.split('\n')) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("ch>")) continue
            val split = line.lastIndexOf(' ')
            if (split <= 0) continue
            val name = line.substring(0, split).trim()
            val size = line.substring(split + 1).trim().toLongOrNull() ?: continue
            if (name.isEmpty() || name == "." || name == "..") continue
            files.add(SdFile(name, size))
        }
        return files.sortedBy { it.name.lowercase() }
    }

    private fun describeSdReadError(raw: String, name: String): String {
        val lower = raw.lowercase()
        return when {
            lower.contains("no card") ->
                "Cartão microSD não encontrado ou não inserido no NanoVNA."
            lower.contains("no file") -> "Arquivo \"$name\" não encontrado no cartão SD."
            lower.contains("sd_read?") || lower.contains("usage:") ->
                "Este firmware não oferece a leitura de arquivos do cartão SD."
            else -> "Falha ao ler \"$name\" do cartão SD. Resposta: ${raw.take(160)}"
        }
    }

    @Synchronized
    fun applySweepConfig(config: SweepConfig): String {
        if (!connected) {
            throw DeviceException("Conecte o equipamento antes de aplicar a faixa de frequência.")
        }
        validateConfig(config)
        if (currentCapabilities.supportsSweepPoints) {
            return command("sweep ${config.startHz} ${config.stopHz} ${config.points}")
        }
        // NanoVNA-F original: sweep aceita só início e fim, usa 101 pontos fixos
        // e imprime o texto de usage depois de aplicar a faixa. Esse texto não é erro.
        val response = command("sweep ${config.startHz} ${config.stopHz}")
        return if (looksLikeCommandError(response)) "" else response
    }

    @Synchronized
    fun diagnosticCommand(command: String, timeout: Double? = null): String =
        command(command, timeout)

    fun validateConfig(config: SweepConfig) {
        val caps = currentCapabilities
        if (caps.minFrequencyHz != null && config.startHz < caps.minFrequencyHz) {
            throw DeviceException(
                "A frequência inicial está abaixo do limite detectado do equipamento " +
                    String.format(java.util.Locale.US, "(%.6f MHz).", caps.minFrequencyHz / 1e6)
            )
        }
        if (caps.maxFrequencyHz != null && config.stopHz > caps.maxFrequencyHz) {
            throw DeviceException(
                "A frequência final está acima do limite detectado do equipamento " +
                    String.format(java.util.Locale.US, "(%.6f MHz).", caps.maxFrequencyHz / 1e6)
            )
        }
        if (caps.maxPoints != null && caps.maxPoints == caps.minPoints && config.points != caps.maxPoints) {
            throw DeviceException(
                "Este equipamento usa quantidade fixa de ${caps.maxPoints} pontos. " +
                    "Ajuste a quantidade de pontos para ${caps.maxPoints}."
            )
        }
        if (config.points < caps.minPoints) {
            throw DeviceException(
                "A quantidade de pontos deve ser pelo menos ${caps.minPoints}."
            )
        }
        if (caps.maxPoints != null && config.points > caps.maxPoints) {
            throw DeviceException(
                "A quantidade de pontos excede o máximo detectado de ${caps.maxPoints}."
            )
        }
    }

    @Synchronized
    private fun scanAscii(config: SweepConfig, cancel: AtomicBoolean?): List<SweepPoint> {
        var timeout = max(3.0, 0.01 * config.points + 2.0)
        if (shouldPauseSweepForScan()) timeout = max(timeout, CAL_TIMEOUT)
        val response = command("scan ${config.startHz} ${config.stopHz} ${config.points} 7", timeout)
        checkCancel(cancel)
        val lines = response.split("\n").filter { it.isNotBlank() }
        if (lines.isEmpty()) {
            throw DeviceException("O equipamento não retornou pontos para a varredura.")
        }
        val points = mutableListOf<SweepPoint>()
        for (line in lines) {
            val tokens = line.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.size == 1 && !looksNumeric(tokens[0])) {
                throw DeviceException("Resposta do equipamento: ${line.trim()}")
            }
            if (tokens.size < 3) {
                throw DeviceException("Formato de resposta da varredura não reconhecido.")
            }
            try {
                val frequency = tokens[0].toDouble().toLong()
                val s11 = Complex(tokens[1].toDouble(), tokens[2].toDouble())
                val s21 = if (tokens.size >= 5) {
                    Complex(tokens[3].toDouble(), tokens[4].toDouble())
                } else {
                    null
                }
                points.add(SweepPoint(frequency, s11, s21))
            } catch (exc: NumberFormatException) {
                throw DeviceException("Formato numérico inválido na resposta da varredura.")
            }
        }
        return points
    }

    @Synchronized
    private fun sweepAndData(config: SweepConfig, cancel: AtomicBoolean?): List<SweepPoint> {
        if (!currentCapabilities.supportsSweepPoints) {
            return fixedSweepAndData(config, cancel)
        }
        if (shouldPauseSweepForScan()) {
            return pointsSweepAndData(config, cancel)
        }
        val timeout = max(3.0, config.points * 0.02)
        val sweepResponse = command("sweep ${config.startHz} ${config.stopHz} ${config.points}")
        checkCancel(cancel)
        if (looksLikeCommandError(sweepResponse)) {
            // Firmwares fixos (como o NanoVNA-F original) usam sweep com dois argumentos.
            command("sweep ${config.startHz} ${config.stopHz}")
            checkCancel(cancel)
        }
        var frequencies = readFrequencies(timeout)
        if (frequencies.size != config.points) {
            // Alguns firmwares ignoram a quantidade de pontos; tenta novamente sem ela.
            command("sweep ${config.startHz} ${config.stopHz}")
            checkCancel(cancel)
            val retry = readFrequencies(max(timeout, frequencies.size * 0.02))
            if (retry.size == config.points || frequencies.size != config.points) {
                frequencies = retry
            }
        }
        val gammas = readGammaData(max(3.0, frequencies.size * 0.02))
        return finishPoints(config, frequencies, gammas, cancel)
    }

    /**
     * Varredura do NanoVNA-F original: o firmware faz uma varredura contínua
     * em segundo plano e não tem o comando scan. Para obter dados novos:
     * pausa, aplica a faixa, retoma, espera uma varredura completa e pausa
     * antes de ler frequências e dados. Depois retoma a tela do aparelho.
     */
    private fun fixedSweepAndData(
        config: SweepConfig,
        cancel: AtomicBoolean?,
    ): List<SweepPoint> {
        try {
            command("pause")
            val toggle = temporaryStart(config.startHz, config.stopHz)
            if (toggle != null) {
                command("sweep $toggle ${config.stopHz}")
            }
            command("sweep ${config.startHz} ${config.stopHz}")
            command("resume")
            waitFixedSweep(cancel)
            command("pause")
            val frequencies = readFrequencies(max(5.0, config.points * 0.02))
            checkCancel(cancel)
            val gammas = readGammaData(max(5.0, frequencies.size * 0.02))
            checkCancel(cancel)
            return finishPoints(config, frequencies, gammas, cancel)
        } finally {
            try {
                command("resume")
            } catch (_: Exception) {
            }
        }
    }

    /** Varredura com pontos no NanoVNA-F 1.0.2, pausando a varredura contínua. */
    private fun pointsSweepAndData(
        config: SweepConfig,
        cancel: AtomicBoolean?,
    ): List<SweepPoint> {
        try {
            command("pause")
            sweepPausedForCal = true
            val toggle = temporaryStart(config.startHz, config.stopHz)
            if (toggle != null) {
                command(
                    "sweep $toggle ${config.stopHz} ${config.points}",
                    max(defaultTimeout, CAL_TIMEOUT),
                )
            }
            command(
                "sweep ${config.startHz} ${config.stopHz} ${config.points}",
                max(defaultTimeout, CAL_TIMEOUT),
            )
            command("resume")
            sweepPausedForCal = false
            waitFixedSweep(cancel)
            command("pause")
            sweepPausedForCal = true
            val timeout = max(5.0, config.points * 0.02)
            val frequencies = readFrequencies(timeout)
            checkCancel(cancel)
            val gammas = readGammaData(max(5.0, frequencies.size * 0.02))
            checkCancel(cancel)
            return finishPoints(config, frequencies, gammas, cancel)
        } finally {
            resumeSweepAfterCal()
        }
    }

    /**
     * Antes de coletar um padrão no NanoVNA-F original, força uma varredura
     * nova para não copiar dados antigos do padrão anterior.
     */
    private fun refreshFixedSweepForCollect() {
        try {
            command("pause")
            sweepPausedForCal = true
        } catch (_: Exception) {
            sweepPausedForCal = false
        }
        val triplet = runCatching { parseSweepTriplet(command("sweep")) }.getOrNull()
        if (triplet != null && triplet.first < triplet.second) {
            val start = triplet.first
            val stop = triplet.second
            val points = triplet.third
            val toggle = temporaryStart(start, stop)
            if (currentCapabilities.supportsSweepPoints) {
                if (toggle != null) runCatching { command("sweep $toggle $stop $points") }
                runCatching { command("sweep $start $stop $points") }
            } else {
                if (toggle != null) runCatching { command("sweep $toggle $stop") }
                runCatching { command("sweep $start $stop") }
            }
        }
        try {
            command("resume")
            sweepPausedForCal = false
        } catch (_: Exception) {
        }
        waitFixedSweep(null)
        // Deixa a varredura pausada durante a coleta/consulta de calibração.
        try {
            command("pause")
            sweepPausedForCal = true
        } catch (_: Exception) {
            sweepPausedForCal = false
        }
    }

    private fun fixedCalCommand(commandName: String): String {
        val manageSweep = shouldManageSweepForCal()
        if (manageSweep) refreshFixedSweepForCollect()
        return try {
            command(commandName, max(defaultTimeout, CAL_TIMEOUT))
        } catch (exc: Exception) {
            if (manageSweep) resumeSweepAfterCal()
            throw exc
        }
    }

    private fun temporaryStart(start: Long, stop: Long): Long? = when {
        start + 1 < stop -> start + 1
        start > 50_000L -> start - 1
        else -> null
    }

    private fun waitFixedSweep(cancel: AtomicBoolean?) {
        if (fixedSweepWaitMs <= 0) return
        val deadline = System.nanoTime() + fixedSweepWaitMs * 1_000_000L
        while (true) {
            checkCancel(cancel)
            val remainingMs = (deadline - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0) break
            Thread.sleep(minOf(remainingMs, 50L))
        }
        checkCancel(cancel)
    }

    private fun readGammaData(timeout: Double): MutableList<Complex> {
        val dataResponse = command("data 0", timeout)
        val gammas = mutableListOf<Complex>()
        for (line in dataResponse.split("\n")) {
            val tokens = line.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            if (tokens.size < 2) {
                throw DeviceException("Resposta de dados inválida: ${line.trim()}")
            }
            try {
                gammas.add(Complex(tokens[0].toDouble(), tokens[1].toDouble()))
            } catch (exc: NumberFormatException) {
                throw DeviceException("Resposta de dados inválida: ${line.trim()}")
            }
        }
        return gammas
    }

    private fun finishPoints(
        config: SweepConfig,
        frequencies: List<Long>,
        gammas: List<Complex>,
        cancel: AtomicBoolean?,
    ): List<SweepPoint> {
        checkCancel(cancel)
        if (frequencies.size != config.points) {
            val extra = if (frequencies.size == 101 && !currentCapabilities.supportsScan &&
                !currentCapabilities.supportsSweepPoints) {
                " O NanoVNA-F original usa 101 pontos fixos."
            } else {
                ""
            }
            throw DeviceException(
                "O equipamento retornou ${frequencies.size} frequências " +
                    "para ${config.points} pontos.$extra"
            )
        }
        if (gammas.size != frequencies.size) {
            throw DeviceException(
                "O equipamento retornou ${gammas.size} amostras " +
                    "para ${frequencies.size} frequências."
            )
        }
        val s21 = if (currentCapabilities.supportsS21) {
            readS21Data(frequencies.size, max(3.0, frequencies.size * 0.02))
        } else {
            null
        }
        return frequencies.indices.map { SweepPoint(frequencies[it], gammas[it], s21?.getOrNull(it)) }
    }

    private fun readFrequencies(timeout: Double): MutableList<Long> {
        val frequencyResponse = command("frequencies", timeout)
        val frequencies = mutableListOf<Long>()
        for (line in frequencyResponse.split("\n")) {
            val tokens = line.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            try {
                frequencies.add(tokens[0].toDouble().toLong())
            } catch (exc: NumberFormatException) {
                throw DeviceException("Resposta de frequências inválida: ${line.trim()}")
            }
        }
        return frequencies
    }

    private fun readS21Data(expectedCount: Int, timeout: Double): List<Complex>? {
        val response = try {
            command("data 1", timeout)
        } catch (_: DeviceException) {
            return null
        }
        val values = mutableListOf<Complex>()
        for (line in response.split("\n")) {
            val tokens = line.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            if (tokens.size < 2) return null
            try {
                values.add(Complex(tokens[0].toDouble(), tokens[1].toDouble()))
            } catch (_: NumberFormatException) {
                return null
            }
        }
        return values.takeIf { it.size == expectedCount }
    }

    private fun looksLikeCommandError(response: String): Boolean {
        val lower = response.lowercase()
        return listOf(
            "usage", "error", "not recognised", "not recognized", "unknown",
            "invalid", "syntax", "sweep?", "command",
        ).any { lower.contains(it) }
    }

    @Synchronized
    private fun command(command: String, timeout: Double? = null): String {
        val started = System.nanoTime()
        val raw = try {
            transport.resetInputBuffer()
            transport.write((command + "\r").toByteArray(Charsets.US_ASCII))
            transport.readUntil(PROMPT, timeout ?: defaultTimeout)
        } catch (exc: TransportTimeout) {
            notifyProtocol(command, started, "", "erro: ${exc.message ?: "tempo esgotado"}")
            throw DeviceException(exc.message ?: "Tempo esgotado.")
        } catch (exc: TransportException) {
            connected = false
            notifyProtocol(command, started, "", "erro: ${exc.message ?: "falha de comunicação"}")
            throw DeviceException(exc.message ?: "Falha de comunicação.")
        }
        val text = String(raw, Charsets.US_ASCII).replace("\r", "\n")
        val lines = mutableListOf<String>()
        for (line in text.split("\n")) {
            val stripped = line.trim()
            if (stripped.isEmpty()) continue
            if (stripped.startsWith("ch>")) continue
            if (stripped == command) continue
            lines.add(stripped)
        }
        val response = lines.joinToString("\n")
        notifyProtocol(command, started, response, "")
        return response
    }

    private fun notifyProtocol(
        command: String,
        startedNanos: Long,
        response: String,
        note: String,
    ) {
        val logger = protocolLogger ?: return
        val durationMs = (System.nanoTime() - startedNanos) / 1_000_000L
        try {
            logger(command, response, durationMs, note)
        } catch (_: Exception) {
        }
    }

    private fun buildCapabilities(
        infoText: String,
        helpText: String,
        currentSweep: String,
        model: String,
    ): DeviceCapabilities {
        val modelLower = model.lowercase()
        val hasNanoVnaModel = modelLower.contains("nanovna") || infoText.lowercase().contains("nanovna")
        val sweepTriplet = parseSweepTriplet(currentSweep)
        val hasHelpText = helpText.isNotBlank()
        val isOriginalF = Regex("nanovna[-_ ]?f($|\\s|virtual|_|\\.)").containsMatchIn(modelLower) &&
            !Regex("(^|[^a-z0-9])(v2|v3|f2|f3|plus)([^a-z0-9]|$)").containsMatchIn(modelLower)
        var (minFrequency, maxFrequency) = parseFrequencyRange(infoText)
        var supportsScan = Regex("\\bscan\\b").containsMatchIn(helpText)
        var supportsCal = Regex("\\bcal\\b").containsMatchIn(helpText)
        var supportsS21 = supportsScan || Regex("\\bdata\\b").containsMatchIn(helpText)
        var supportsSweepPoints = true
        val supportsSdCard = Regex("\\bsd_list\\b").containsMatchIn(helpText) &&
            Regex("\\bsd_read\\b").containsMatchIn(helpText)
        val notes = mutableListOf<String>()
        var minPoints = 2
        var maxPoints: Int? = null
        var validated = false
        val fixed101 = isFixed101Console(infoText, helpText, currentSweep, model)
        if (fixed101) {
            minPoints = 101
            maxPoints = 101
            supportsSweepPoints = false
            supportsCal = true
            supportsS21 = true
            notes.add(
                "Equipamento de console com 101 pontos fixos (NanoVNA-F original): " +
                    "usa sweep com início e fim, sem comando scan, e lê S21 por data 1."
            )
            if (isOriginalF || modelLower.contains("nanovna")) {
                notes.add(
                    "Faixa típica do NanoVNA-F original: 50 kHz a 1 GHz ou 1,5 GHz conforme o firmware; " +
                        "o firmware não informa a faixa e o app não bloqueia frequências."
                )
            }
        } else if (isOriginalF) {
            // Firmware 1.0.2 do NanoVNA-F: tem scan e sweep com pontos, mas o
            // limite de pontos do F original é 101.
            maxPoints = 101
            notes.add(
                "NanoVNA-F original: limite de 101 pontos por varredura; " +
                    "a varredura contínua é pausada durante a calibração."
            )
        } else if (!hasHelpText && (hasNanoVnaModel || sweepTriplet != null)) {
            // Console textual sem help: comandos cal e data 1 existem nos firmwares NanoVNA.
            supportsCal = true
            supportsS21 = true
        }
        val hint = (transport as? CapabilitiesHint)?.capabilitiesHint
        if (hint != null) {
            minFrequency = hint.minFrequencyHz ?: minFrequency
            maxFrequency = hint.maxFrequencyHz ?: maxFrequency
            minPoints = hint.minPoints
            maxPoints = hint.maxPoints
            supportsScan = hint.supportsScan
            supportsSweepPoints = hint.supportsSweepPoints
            supportsCal = hint.supportsCalStatus
            supportsS21 = hint.supportsS21
            validated = hint.validated
            notes.addAll(hint.notes)
        } else {
            notes.add("Limite máximo de pontos não confirmado; valide com o firmware instalado.")
        }
        if (minFrequency == null) {
            notes.add("Faixa mínima não identificada no texto do equipamento.")
        }
        if (maxFrequency == null) {
            notes.add("Faixa máxima não identificada no texto do equipamento.")
        }
        return DeviceCapabilities(
            minFrequencyHz = minFrequency,
            maxFrequencyHz = maxFrequency,
            minPoints = minPoints,
            maxPoints = maxPoints,
            supportsScan = supportsScan,
            supportsSweepPoints = supportsSweepPoints,
            supportsS21 = supportsS21,
            supportsCalStatus = supportsCal,
            supportsSdCard = supportsSdCard,
            validated = validated,
            notes = notes,
        )
    }

    private fun checkCancel(cancel: AtomicBoolean?) {
        if (cancel != null && cancel.get()) {
            throw OperationCancelledException("Operação cancelada pelo usuário.")
        }
    }

    companion object {
        val PROMPT = "ch>".toByteArray(Charsets.US_ASCII)
        const val DEFAULT_TIMEOUT = 3.0
        const val CAL_TIMEOUT = 15.0
        const val FIXED_SWEEP_WAIT_MS = 1500L
        private const val MAX_SD_FILE_BYTES = 32L * 1024L * 1024L

        /** Remove respostas de comando não reconhecido usadas como sonda. */
        fun cleanProbeText(raw: String): String {
            val lines = raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return ""
            val allErrors = lines.all { line ->
                val lower = line.lowercase()
                lower.startsWith("usage") ||
                    lower.contains("not recognised") ||
                    lower.contains("not recognized") ||
                    lower.contains("unknown command") ||
                    lower.contains("incorrect command parameter") ||
                    lower.startsWith("error")
            }
            return if (allErrors) "" else raw.trim()
        }

        fun isOriginalFModel(model: String): Boolean {
            val modelLower = model.lowercase()
            return Regex("nanovna[-_ ]?f($|\\s|virtual|_|\\.)").containsMatchIn(modelLower) &&
                !Regex("(^|[^a-z0-9])(v2|v3|f2|f3|plus)([^a-z0-9]|$)").containsMatchIn(modelLower)
        }

        fun parseFirmware(versionText: String, fixed101: Boolean = false): String {
            val text = versionText.trim()
            if (text.isNotEmpty()) {
                val patterns = listOf(
                    Regex("Firmware\\s+([^\\s,;]+)", RegexOption.IGNORE_CASE),
                    Regex("Version\\s*[:=]\\s*([^\\s,;]+)", RegexOption.IGNORE_CASE),
                )
                for (pattern in patterns) {
                    val match = pattern.find(text)
                    if (match != null) return match.groupValues[1].trim()
                }
                val line = text.split("\n").firstOrNull { it.trim().isNotEmpty() }
                    ?.trim()?.trimStart(':')?.trim()
                if (!line.isNullOrEmpty()) return line
            }
            return if (fixed101) "original (sem comando version)" else "desconhecido"
        }

        fun isFixed101Console(
            infoText: String,
            helpText: String,
            currentSweep: String,
            model: String,
        ): Boolean {
            val supportsScan = Regex("\\bscan\\b").containsMatchIn(helpText)
            if (supportsScan) return false
            val isOriginalF = isOriginalFModel(model)
            if (isOriginalF) return true
            // O firmware original imprime a lista de comandos em help (pause,
            // resume, sweep, data, cal), não tem scan e responde 101 pontos.
            if (parseSweepTriplet(currentSweep)?.third == 101) return true
            val helpLower = helpText.lowercase()
            val helpHasPause = Regex("\\bpause\\b").containsMatchIn(helpLower)
            val helpHasResume = Regex("\\bresume\\b").containsMatchIn(helpLower)
            val helpHasSweep = Regex("\\bsweep\\b").containsMatchIn(helpLower)
            return helpHasPause && helpHasResume && helpHasSweep
        }

        private val MULTIPLIERS = mapOf(
            "" to 1.0,
            "k" to 1e3,
            "m" to 1e6,
            "g" to 1e9,
        )

        fun parseModel(infoText: String): String? {
            var match = Regex("Model\\s*:\\s*(.+)", RegexOption.IGNORE_CASE).find(infoText)
            if (match == null) {
                match = Regex("Board\\s*:\\s*(.+)", RegexOption.IGNORE_CASE).find(infoText)
            }
            if (match != null) return match.groupValues[1].trim()
            val modelPattern = Regex(
                "\\b(NanoVNA(?:[\\s_-]?H\\s*4|[\\s_-]?H|[\\s_-]?F(?:[\\s_-]*V[23])?|" +
                    "[\\s_-]?V2(?:\\s*Plus4(?:\\s*Pro)?|\\s*Plus5|\\s*Plus)?)?|" +
                    "S-?A-?A-?2N?|SAA-?2N?|LiteVNA(?:\\s*\\d+)?|TinyVNA)\\b",
                RegexOption.IGNORE_CASE,
            )
            for (line in infoText.split("\n")) {
                val found = modelPattern.find(line)
                if (found != null) return found.groupValues[1].trim()
            }
            return null
        }

        /** Limpa descrições USB genéricas e sufixos como "Virtual COMPort". */
        fun cleanModelName(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim()
                .replace(Regex("\\s*(virtual)?\\s*com\\s*port\\s*$", RegexOption.IGNORE_CASE), "")
                .trim()
            val lower = cleaned.lowercase()
            if (cleaned.isEmpty()) return null
            if (!lower.contains("nanovna") && listOf(
                    "virtual", "usb serial", "serial", "comport", "virtual comport", "chibios", "cdc",
                ).any { lower == it || lower.contains(it) }
            ) {
                return null
            }
            return cleaned
        }

        fun parseSweepTriplet(text: String): Triple<Long, Long, Int>? {
            val tokens = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.size < 3) return null
            return try {
                Triple(tokens[0].toLong(), tokens[1].toLong(), tokens[2].toInt())
            } catch (_: NumberFormatException) {
                null
            }
        }

        fun parseSerial(text: String): String {
            for (line in text.split("\n")) {
                var candidate = line.trim()
                if (candidate.isEmpty()) continue
                val lower = candidate.lowercase()
                if (listOf(
                        "not recognised",
                        "not recognized",
                        "not supported",
                        "unknown",
                        "error",
                        "usage",
                    ).any { lower.contains(it) }
                ) {
                    return ""
                }
                if (candidate.contains(":")) {
                    candidate = candidate.substringAfter(":").trim()
                }
                return candidate
            }
            return ""
        }

        fun parseFrequencyRange(infoText: String): Pair<Long?, Long?> {
            for (line in infoText.split("\n")) {
                if (!line.lowercase().contains("freq")) continue
                val content = if (line.contains(":")) line.substringAfter(":") else line
                var parts = content.split(
                    Regex("\\s*~\\s*|\\s+a\\s+|\\s+to\\s+|\\s+-\\s+"),
                    limit = 2,
                )
                if (parts.size != 2) {
                    val compact = Regex(
                        "^\\s*([0-9]+(?:[.,][0-9]+)?\\s*[kKmMgG]?(?:hz)?)" +
                            "\\s*-\\s*" +
                            "([0-9]+(?:[.,][0-9]+)?\\s*[kKmMgG]?(?:hz)?)",
                        RegexOption.IGNORE_CASE,
                    ).find(content)
                    if (compact == null) continue
                    parts = listOf(compact.groupValues[1], compact.groupValues[2])
                }
                var start = parseFrequencyToken(parts[0])
                var stop = parseFrequencyToken(parts[1])
                if (start != null && stop != null) {
                    if (start > stop) {
                        val temp = start
                        start = stop
                        stop = temp
                    }
                    return start.toLong() to stop.toLong()
                }
            }
            return null to null
        }

        private fun parseFrequencyToken(token: String): Double? {
            val match = Regex(
                "([0-9]+(?:[.,][0-9]+)?)\\s*([kKmMgG]?)\\s*(?:hz)?",
                RegexOption.IGNORE_CASE,
            ).find(token.trim()) ?: return null
            val value = match.groupValues[1].replace(",", ".").toDouble()
            val unit = match.groupValues[2].lowercase()
            return value * (MULTIPLIERS[unit] ?: 1.0)
        }

        private fun firstLine(text: String): String? {
            for (line in text.split("\n")) {
                if (line.trim().isNotEmpty()) return line.trim()
            }
            return null
        }

        private fun looksNumeric(token: String): Boolean =
            token.toDoubleOrNull() != null
    }
}
