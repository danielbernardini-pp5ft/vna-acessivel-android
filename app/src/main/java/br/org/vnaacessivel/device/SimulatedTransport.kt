package br.org.vnaacessivel.device

import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.DeviceCapabilities
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

fun syntheticS11(frequencyHz: Long): Complex {
    if (frequencyHz <= 0) return Complex.ZERO
    val f0 = 100.05e6
    val inductance = 253e-9
    val capacitance = 10e-12
    val resistance = 50.0
    val omega = 2.0 * Math.PI * frequencyHz
    val reactance = omega * inductance - 1.0 / (omega * capacitance)
    @Suppress("UNUSED_VARIABLE")
    val ignoredF0 = f0
    val impedance = Complex(resistance, reactance)
    return (impedance - Complex(50.0, 0.0)) / (impedance + Complex(50.0, 0.0))
}

fun syntheticS21(frequencyHz: Long): Complex {
    if (frequencyHz <= 0) return Complex.ZERO
    val magnitude = 0.98
    val phase = -2.0 * Math.PI * frequencyHz * 2e-9
    return Complex(magnitude * cos(phase), magnitude * sin(phase))
}

/**
 * Simulador interno para testes sem hardware. Nunca deve ser apresentado como
 * equipamento real.
 */
class SimulatedTransport(
    val failCommands: List<String> = emptyList(),
    val errorCommands: Map<String, String> = emptyMap(),
    val model: String = "NanoVNA (simulado)",
    val firmware: String = "1.2.44-sim",
) : Transport, CapabilitiesHint {

    private var open = false
    private var pending: ByteArray = ByteArray(0)
    private var timeoutNext = false
    private var sweep = Triple(50_000L, 1_500_000_000L, 101)
    private var lastFrequencies: List<Long> = emptyList()
    val calls: MutableList<String> = mutableListOf()
    private val calFlags = mutableSetOf("load", "es", "er", "et", "apply")
    private var calDone = true
    private var calOn = true
    private var calSlot: Int? = null

    override val capabilitiesHint: DeviceCapabilities = DeviceCapabilities(
        minFrequencyHz = 50_000,
        maxFrequencyHz = 1_500_000_000,
        minPoints = MIN_POINTS,
        maxPoints = MAX_POINTS,
        supportsScan = true,
        supportsS21 = true,
        supportsCalStatus = true,
        validated = false,
        notes = listOf(
            "Transporte simulado para testes; não é validação de hardware real.",
            "Limites do simulador: 50 kHz a 1,5 GHz e 11 a 201 pontos.",
        ),
    )

    override val isOpen: Boolean
        get() = open

    override fun open() {
        open = true
        pending = "ch>".toByteArray(Charsets.US_ASCII)
    }

    override fun close() {
        open = false
    }

    override fun resetInputBuffer() {
        pending = ByteArray(0)
    }

    fun simulateDisconnect() {
        open = false
    }

    override fun write(data: ByteArray) {
        if (!open) throw TransportException("Equipamento desconectado.")
        val command = String(data, Charsets.US_ASCII).trim()
        if (command.isEmpty()) {
            pending = "ch>".toByteArray(Charsets.US_ASCII)
            return
        }
        calls.add(command)
        if (failCommands.any { command.startsWith(it) }) {
            pending = ByteArray(0)
            timeoutNext = true
            return
        }
        for ((prefix, message) in errorCommands) {
            if (command.startsWith(prefix)) {
                pending = "$message\r\nch>".toByteArray(Charsets.US_ASCII)
                return
            }
        }
        pending = (respond(command) + "\r\nch>").toByteArray(Charsets.US_ASCII)
    }

    override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray {
        if (!open) throw TransportException("Equipamento desconectado.")
        if (timeoutNext) {
            timeoutNext = false
            throw TransportTimeout("Tempo esgotado aguardando resposta simulada.")
        }
        if (pending.isEmpty()) {
            throw TransportTimeout("Tempo esgotado aguardando resposta simulada.")
        }
        var data = pending
        pending = ByteArray(0)
        if (!containsMarker(data, marker)) {
            data += marker
        }
        return data
    }

    private fun containsMarker(data: ByteArray, marker: ByteArray): Boolean {
        if (marker.isEmpty() || data.size < marker.size) return false
        for (index in 0..data.size - marker.size) {
            var match = true
            for (offset in marker.indices) {
                if (data[index + offset] != marker[offset]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    private fun respond(command: String): String = when {
        command == "info" ->
            "Model:        $model\r\n" +
                "Frequency:    50k ~ 1.5GHz\r\n" +
                "Build time:   09 Dec 2026 - 12:00:00"
        command == "version" -> firmware
        command == "help" ->
            "help:                lists all the registered commands\r\n" +
                "scan:                usage: scan {start(Hz)} {stop(Hz)} [points] [outmask]\r\n" +
                "sweep:               usage: sweep [start(Hz)] [stop(Hz)] [points]\r\n" +
                "data:                usage: data [array]\r\n" +
                "frequencies:         usage: frequencies\r\n" +
                "cal:                 usage: cal [load|open|short|thru|done|reset|on|off]\r\n" +
                "save:                usage: save {id}\r\n" +
                "recall:              usage: recall {id}\r\n" +
                "pause:               usage: pause\r\n" +
                "resume:              usage: resume\r\n" +
                "SN:                  usage: Show serial number\r\n" +
                "vbat:                usage: Show battery voltage\r\n" +
                "version:             usage: Show NanoVNA version\r\n" +
                "info:                usage: NanoVNA info"
        command == "SN" -> "SIM0001"
        command == "sweep" -> "${sweep.first} ${sweep.second} ${sweep.third}"
        command.startsWith("sweep ") -> {
            val parts = command.split(Regex("\\s+"))
            if (parts.size == 4) {
                sweep = Triple(parts[1].toLong(), parts[2].toLong(), parts[3].toInt())
            }
            ""
        }
        command == "frequencies" -> {
            val frequencies = frequencies(sweep.first, sweep.second, sweep.third)
            lastFrequencies = frequencies
            frequencies.joinToString("\r\n")
        }
        command == "data 0" -> {
            val frequencies = lastFrequencies.ifEmpty {
                frequencies(sweep.first, sweep.second, sweep.third)
            }
            frequencies.joinToString("\r\n") { frequency ->
                val s11 = syntheticS11(frequency)
                String.format(Locale.US, "%.6f %.6f", s11.re, s11.im)
            }
        }
        command.startsWith("scan ") -> scan(command)
        command == "pause" || command == "resume" -> ""
        command == "cal" -> calStatusText()
        command.startsWith("cal ") -> calCommand(command)
        command.startsWith("save ") -> {
            val parts = command.split(Regex("\\s+"))
            if (parts.size == 2) {
                val slot = parts[1].toIntOrNull()
                if (slot == null) {
                    "Command not recognised."
                } else if (slot !in 0..4) {
                    "Save slot must be 0-4."
                } else {
                    calSlot = slot
                    "Calibration saved to slot $slot."
                }
            } else {
                "Command not recognised."
            }
        }
        command.startsWith("recall ") -> {
            val parts = command.split(Regex("\\s+"))
            if (parts.size == 2) {
                val slot = parts[1].toIntOrNull()
                if (slot == null) {
                    "Command not recognised."
                } else if (slot !in 0..4) {
                    "Recall slot must be 0-4."
                } else {
                    calSlot = slot
                    calDone = true
                    calOn = true
                    calFlags.clear()
                    calFlags.addAll(listOf("load", "es", "er", "et", "apply"))
                    "Calibration recalled from slot $slot."
                }
            } else {
                "Command not recognised."
            }
        }
        command == "edelay" -> "0.000000"
        command == "vbat" -> "4123mV"
        command.startsWith("capture") -> "capture"
        else -> "Command not recognised."
    }

    private fun calStatusText(): String {
        val labels = linkedMapOf(
            "load" to "load",
            "open" to "open",
            "short" to "short",
            "thru" to "thru",
            "isoln" to "isoln",
            "es" to "Es",
            "er" to "Er",
            "et" to "Et",
            "apply" to "cal'ed",
        )
        return labels.entries.filter { calFlags.contains(it.key) }
            .joinToString(" ") { it.value }
    }

    private fun calCommand(command: String): String {
        val parts = command.split(Regex("\\s+"))
        val sub = parts.getOrNull(1) ?: ""
        return when (sub) {
            "reset" -> {
                calFlags.clear()
                calDone = false
                calOn = false
                calSlot = null
                "Calibration reset."
            }
            "open" -> {
                calFlags.add("open")
                calFlags.removeAll(setOf("es", "er", "apply"))
                calDone = false
                "Open standard collected."
            }
            "short" -> {
                calFlags.add("short")
                calFlags.removeAll(setOf("es", "er", "apply"))
                calDone = false
                "Short standard collected."
            }
            "load" -> {
                calFlags.add("load")
                calFlags.remove("apply")
                calDone = false
                "Load standard collected."
            }
            "thru" -> {
                calFlags.add("thru")
                calFlags.removeAll(setOf("et", "apply"))
                calDone = false
                "Thru standard collected."
            }
            "isoln" -> {
                calFlags.add("isoln")
                calFlags.remove("apply")
                calDone = false
                "Isolation standard collected."
            }
            "done" -> {
                calDone = true
                calOn = true
                if (calFlags.contains("open") && calFlags.contains("short")) {
                    calFlags.add("es")
                    calFlags.add("er")
                    calFlags.removeAll(setOf("open", "short"))
                }
                if (calFlags.contains("thru")) {
                    calFlags.add("et")
                    calFlags.remove("thru")
                }
                calFlags.add("apply")
                val status = calFlags.joinToString(" ")
                "C${calSlot ?: 0} $status cal'ed"
            }
            "on" -> {
                calOn = true
                if (calDone) calFlags.add("apply")
                "Calibration correction enabled."
            }
            "off" -> {
                calOn = false
                calFlags.remove("apply")
                "Calibration correction disabled."
            }
            else -> "Command not recognised."
        }
    }

    private fun scan(command: String): String {
        val parts = command.split(Regex("\\s+"))
        if (parts.size < 4) {
            return "usage: scan {start(Hz)} {stop(Hz)} [points] [outmask]"
        }
        val start = parts[1].toLongOrNull() ?: return "Command not recognised."
        val stop = parts[2].toLongOrNull() ?: return "Command not recognised."
        val points = parts[3].toIntOrNull() ?: return "Command not recognised."
        val mask = if (parts.size > 4) {
            parts[4].removePrefix("0x").removePrefix("0X").toIntOrNull(if (parts[4].startsWith("0x", true)) 16 else 10) ?: 7
        } else {
            7
        }
        if (points < MIN_POINTS || points > MAX_POINTS) {
            return "sweep points exceeds range $MIN_POINTS -$MAX_POINTS"
        }
        val frequencies = frequencies(start, stop, points)
        lastFrequencies = frequencies
        sweep = Triple(start, stop, points)
        val lines = mutableListOf<String>()
        for (frequency in frequencies) {
            val values = mutableListOf<String>()
            if (mask and 1 != 0) values.add(frequency.toString())
            if (mask and 2 != 0) {
                val gamma = syntheticS11(frequency)
                values.add(String.format(Locale.US, "%.6f", gamma.re))
                values.add(String.format(Locale.US, "%.6f", gamma.im))
            }
            if (mask and 4 != 0) {
                val s21 = syntheticS21(frequency)
                values.add(String.format(Locale.US, "%.6f", s21.re))
                values.add(String.format(Locale.US, "%.6f", s21.im))
            }
            lines.add(values.joinToString(" "))
        }
        return lines.joinToString("\r\n")
    }

    companion object {
        const val MIN_POINTS = 11
        const val MAX_POINTS = 201

        fun frequencies(start: Long, stop: Long, points: Int): List<Long> {
            if (points <= 1) return listOf(start)
            val step = (stop - start).toDouble() / (points - 1)
            return (0 until points).map { kotlin.math.round(start + step * it).toLong() }
        }
    }
}

private operator fun ByteArray.plus(other: ByteArray): ByteArray {
    val output = ByteArrayOutputStream()
    output.write(this)
    output.write(other)
    return output.toByteArray()
}
