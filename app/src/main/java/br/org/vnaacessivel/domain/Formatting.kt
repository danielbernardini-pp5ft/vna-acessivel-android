package br.org.vnaacessivel.domain

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

private val TZ_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")

fun formatFrequencyHz(frequencyHz: Long, decimals: Int = 6): String {
    return when {
        frequencyHz >= 1_000_000L ->
            String.format(Locale.US, "%.${decimals}f MHz", frequencyHz / 1_000_000.0)
        frequencyHz >= 1_000L ->
            String.format(Locale.US, "%.3f kHz", frequencyHz / 1_000.0)
        else -> "$frequencyHz Hz"
    }
}

fun formatNumber(value: Double, decimals: Int = 3): String {
    if (value.isNaN()) return "não disponível"
    if (value.isInfinite()) return if (value > 0) "infinita" else "indefinida"
    return String.format(Locale.US, "%.${decimals}f", value)
}

fun formatSwr(value: Double, decimals: Int = 2): String {
    if (value.isInfinite()) return "infinita"
    if (value.isNaN()) return "não disponível"
    return String.format(Locale.US, "%.${decimals}f:1", value)
}

fun formatOhms(value: Double?, decimals: Int = 2): String {
    if (value == null) return "não disponível"
    return String.format(Locale.US, "%.${decimals}f Ω", value)
}

fun formatImpedance(impedance: Complex?, decimals: Int = 2): String {
    if (impedance == null) return "não disponível"
    return String.format(
        Locale.US,
        "%.${decimals}f%+.${decimals}fj Ω",
        impedance.re,
        impedance.im,
    )
}

fun formatAngle(value: Double?, decimals: Int = 2): String {
    if (value == null) return "não disponível"
    return String.format(Locale.US, "%.${decimals}f graus", value)
}

fun formatDb(value: Double, decimals: Int = 2): String {
    if (value.isNaN()) return "não disponível"
    if (value.isInfinite()) return if (value < 0) "menos infinito dB" else "infinito dB"
    return String.format(Locale.US, "%.${decimals}f dB", value)
}

fun formatGroupDelay(seconds: Double?, decimals: Int = 3): String {
    if (seconds == null || !seconds.isFinite()) return "não disponível"
    val absolute = abs(seconds)
    return when {
        absolute < 1e-6 -> String.format(Locale.US, "%.${decimals}f ns", seconds * 1e9)
        absolute < 1e-3 -> String.format(Locale.US, "%.${decimals}f µs", seconds * 1e6)
        else -> String.format(Locale.US, "%.${decimals}f ms", seconds * 1e3)
    }
}

fun formatQ(value: Double?, decimals: Int = 2): String {
    if (value == null || !value.isFinite()) return "não disponível"
    return String.format(Locale.US, "%.${decimals}f", value)
}

fun formatBatteryReading(voltageMv: Int?): String {
    if (voltageMv == null || voltageMv <= 0) return "não disponível"
    val volts = String.format(Locale.US, "%.3f V", voltageMv / 1000.0)
    val percent = batteryPercentEstimate(voltageMv)
    return if (percent != null) "$volts (estimativa $percent%)" else volts
}

fun formatPoint(point: SweepPoint, z0: Double = 50.0, decimals: Int = 3): String =
    formatMetrics(metricsForPoint(point, z0), decimals)

fun formatPointWithS21(
    point: SweepPoint,
    z0: Double = 50.0,
    decimals: Int = 3,
    groupDelaySeconds: Double? = null,
): String {
    val base = formatPoint(point, z0, decimals)
    val s21 = point.s21 ?: return base
    val text = StringBuilder(
        "$base, S21 ${formatDb(s21Db(s21), decimals)}, " +
            "|S21| ${formatNumber(s21.abs(), decimals)}, " +
            "fase de S21 ${formatAngle(s21PhaseDeg(s21), decimals)}"
    )
    if (groupDelaySeconds != null) {
        text.append(", atraso de grupo ${formatGroupDelay(groupDelaySeconds, decimals)}")
    }
    return text.toString()
}

fun formatMetrics(metrics: PointMetrics, decimals: Int = 3): String {
    val parts = mutableListOf(
        formatFrequencyHz(metrics.frequencyHz),
        "ROE ${formatSwr(metrics.swr)}",
        "R ${formatOhms(metrics.impedance?.re, decimals)}",
        "X ${formatOhms(metrics.impedance?.im, decimals)}",
        "|Z| ${formatOhms(metrics.zMagnitude, decimals)}",
        "ângulo de Z ${formatAngle(metrics.zAngleDeg, decimals)}",
        "S11 ${formatDb(metrics.s11Db, decimals)}",
        "fase de S11 ${formatAngle(metrics.s11PhaseDeg, decimals)}",
        "perda de retorno ${formatDb(metrics.returnLossDb, decimals)}",
    )
    if (metrics.impedance == null) {
        parts.add("impedância não calculável para este valor de S11")
    }
    return parts.joinToString(", ")
}

fun formatMarker(
    marker: Marker,
    measurement: Measurement,
    decimals: Int = 3,
    includeS21: Boolean = false,
): String {
    val point = if (marker.estimated) {
        interpolateAtFrequency(measurement.points, marker.frequencyHz)
    } else {
        nearestPoint(measurement.points, marker.frequencyHz)
    }
    val prefix = "Marcador ${marker.id} ${marker.name}"
    if (point == null) return "$prefix: sem dados"
    val pointText = if (includeS21) {
        val groupDelay = groupDelaySecondsAtFrequency(measurement.points, marker.frequencyHz)
        formatPointWithS21(point, measurement.z0, decimals, groupDelay)
    } else {
        formatPoint(point, measurement.z0, decimals)
    }
    val text = StringBuilder("$prefix: $pointText")
    if (marker.estimated) text.append(" (estimativa por interpolação)")
    if (marker.note.isNotEmpty()) text.append(" Observação: ${marker.note}")
    return text.toString()
}

fun formatMeasurementSummary(
    measurement: Measurement,
    decimals: Int = 3,
    includeS21: Boolean = false,
): String {
    val lines = mutableListOf(
        "Resumo da medição",
        "Data e hora: ${formatTimestamp(measurement.timestamp)}",
        "Equipamento: ${measurement.device.model}",
        "Firmware: ${measurement.device.firmware}",
        "Faixa: ${formatFrequencyHz(measurement.config.startHz)} a " +
            formatFrequencyHz(measurement.config.stopHz),
        "Centro: ${formatFrequencyHz(measurement.config.centerHz)}",
        "Span: ${formatFrequencyHz(measurement.config.spanHz)}",
        "Pontos: ${measurement.points.size}",
        "Z0: ${formatOhms(measurement.z0)}",
    )
    val pointsWithS21 = measurement.points.count { it.s21 != null }
    if (includeS21 && pointsWithS21 > 0) {
        lines.add("Pontos com S21: $pointsWithS21 de ${measurement.points.size}")
    }
    if (measurement.markers.isNotEmpty()) {
        lines.add("Marcadores: ${measurement.markers.size}")
    }
    if (measurement.notes.isNotEmpty()) {
        lines.add("Observações: ${measurement.notes}")
    }
    lines.add(
        "Observação: ROE, impedância e perda de retorno dependem da calibração, " +
            "cabos, conectores e montagem do ensaio."
    )
    return lines.joinToString("\n")
}

fun formatFmChannel(number: Int): String {
    val frequencyHz = fmChannelFrequencyHz(number)
    val category = fmChannelCategory(number)
    val suffix = if (category == CATEGORY_RADCOM) " (reservado à RadCom)" else ""
    return "Canal $number: ${formatFrequencyHz(frequencyHz)}$suffix"
}

fun formatTimestamp(timestamp: String): String {
    try {
        val zoned = try {
            OffsetDateTime.parse(timestamp).atZoneSameInstant(ZoneId.systemDefault())
        } catch (exc: Exception) {
            LocalDateTime.parse(timestamp).atZone(ZoneId.systemDefault())
        }
        return zoned.format(TZ_FORMAT)
    } catch (exc: Exception) {
        return timestamp
    }
}

/**
 * Formata um número como o formato "g" do Python (precisão em dígitos
 * significativos, sem zeros à direita).
 */
fun formatGeneral(value: Double, precision: Int): String {
    if (value.isNaN()) return "nan"
    if (value.isInfinite()) return if (value > 0) "inf" else "-inf"
    if (value == 0.0) return "0"
    val scientific = String.format(Locale.US, "%.${precision - 1}e", value)
    val parts = scientific.split("e")
    val mantissa = parts[0].trimEnd('0').trimEnd('.')
    val exponent = parts[1].toInt()
    return if (exponent >= -4 && exponent < precision) {
        val rounded = java.math.BigDecimal(value)
            .round(java.math.MathContext(precision))
            .stripTrailingZeros()
        val plain = rounded.toPlainString()
        if (plain == "-0") "0" else plain
    } else {
        val sign = if (exponent < 0) "-" else "+"
        val absolute = abs(exponent)
        val exponentText = if (absolute < 10) "0$absolute" else absolute.toString()
        "${mantissa}e$sign$exponentText"
    }
}

@Suppress("unused")
private fun log10Safe(value: Double): Double = log10(value)
