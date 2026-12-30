package br.org.vnaacessivel.domain

import java.time.Instant

const val SCHEMA_VERSION = 1

data class SweepPoint(
    val frequencyHz: Long,
    val s11: Complex,
    val s21: Complex? = null,
) {
    val s11Magnitude: Double
        get() = s11.abs()
}

data class SweepConfig(
    val startHz: Long,
    val stopHz: Long,
    val points: Int,
) {
    init {
        if (points < 2) {
            throw IllegalArgumentException("A quantidade de pontos deve ser pelo menos 2.")
        }
        if (startHz <= 0 || stopHz <= 0) {
            throw IllegalArgumentException("As frequências devem ser positivas.")
        }
        if (startHz >= stopHz) {
            throw IllegalArgumentException("A frequência inicial deve ser menor que a final.")
        }
    }

    val centerHz: Long
        get() = (startHz + stopHz) / 2

    val spanHz: Long
        get() = stopHz - startHz

    val stepHz: Double
        get() = spanHz.toDouble() / (points - 1)

    companion object {
        fun fromCenterSpan(centerHz: Long, spanHz: Long, points: Int): SweepConfig {
            if (spanHz <= 0) {
                throw IllegalArgumentException("O span deve ser maior que zero.")
            }
            if (centerHz - spanHz / 2 <= 0) {
                throw IllegalArgumentException(
                    "O centro e o span resultam em frequência inválida."
                )
            }
            return SweepConfig(
                startHz = centerHz - spanHz / 2,
                stopHz = centerHz + spanHz / 2,
                points = points,
            )
        }
    }
}

data class DeviceInfo(
    val model: String = "desconhecido",
    val firmware: String = "desconhecido",
    val serial: String = "",
    val infoText: String = "",
    val helpText: String = "",
    val identified: Boolean = false,
)

data class BatteryStatus(
    val voltageMv: Int?,
    val raw: String = "",
    val supported: Boolean = voltageMv != null,
)

data class SdFile(
    val name: String,
    val sizeBytes: Long,
)

data class DeviceCapabilities(
    val minFrequencyHz: Long? = null,
    val maxFrequencyHz: Long? = null,
    val minPoints: Int = 2,
    val maxPoints: Int? = null,
    val supportsScan: Boolean = false,
    val supportsSweepPoints: Boolean = true,
    val supportsS21: Boolean = false,
    val supportsCalStatus: Boolean = false,
    val supportsSdCard: Boolean = false,
    val validated: Boolean = false,
    val notes: List<String> = emptyList(),
)

class Measurement(
    val config: SweepConfig,
    points: List<SweepPoint>,
    val timestamp: String = Instant.now().toString(),
    val device: DeviceInfo = DeviceInfo(),
    val z0: Double = 50.0,
    val notes: String = "",
    val markers: MutableList<Marker> = mutableListOf(),
    val schemaVersion: Int = SCHEMA_VERSION,
) {
    val points: List<SweepPoint> = points.sortedBy { it.frequencyHz }

    val frequencies: List<Long>
        get() = points.map { it.frequencyHz }
}

data class Marker(
    val id: Int,
    var name: String,
    val frequencyHz: Long,
    val estimated: Boolean = false,
    val note: String = "",
)

data class AppSettings(
    var decimalPlaces: Int = 3,
    var z0: Double = 50.0,
    var announceLevel: String = "normal",
    var sendDiagnostics: Boolean = true,
)
