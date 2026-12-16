package br.org.vnaacessivel.application

import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.formatGeneral
import br.org.vnaacessivel.domain.formatMeasurementSummary
import br.org.vnaacessivel.domain.metricsForPoint

class ExportError(message: String) : Exception(message)

val CSV_HEADER = listOf(
    "Frequencia_Hz",
    "S11_real",
    "S11_imag",
    "S11_dB",
    "ROE",
    "R_ohm",
    "X_ohm",
    "Z_modulo_ohm",
    "Z_angulo_graus",
    "Perda_retorno_dB",
    "Fase_S11_graus",
)

fun exportCsvText(measurement: Measurement): String {
    val builder = StringBuilder()
    builder.append(CSV_HEADER.joinToString(";")).append("\r\n")
    for (point in measurement.points) {
        val metrics = metricsForPoint(point, measurement.z0)
        val row = listOf(
            point.frequencyHz.toString(),
            String.format(java.util.Locale.US, "%.9f", point.s11.re),
            String.format(java.util.Locale.US, "%.9f", point.s11.im),
            number(metrics.s11Db),
            number(metrics.swr),
            number(metrics.impedance?.re),
            number(metrics.impedance?.im),
            number(metrics.zMagnitude),
            number(metrics.zAngleDeg),
            number(metrics.returnLossDb),
            number(metrics.s11PhaseDeg),
        )
        builder.append(row.joinToString(";")).append("\r\n")
    }
    return builder.toString()
}

fun exportTxtText(
    measurement: Measurement,
    swrLimit: Double = 2.0,
    targetFrequencyHz: Long? = null,
): String {
    val lines = mutableListOf(
        formatMeasurementSummary(measurement),
        "",
        formatAnalysis(analyze(measurement, targetFrequencyHz, swrLimit)),
        "",
        "Pontos medidos",
    )
    for (point in measurement.points) {
        val metrics = metricsForPoint(point, measurement.z0)
        lines.add(
            "${point.frequencyHz} Hz; " +
                String.format(java.util.Locale.US, "%.9f", point.s11.re) + "; " +
                String.format(java.util.Locale.US, "%.9f", point.s11.im) + "; " +
                "ROE ${text(metrics.swr)}; " +
                "R ${text(metrics.impedance?.re)}; " +
                "X ${text(metrics.impedance?.im)}; " +
                "S11 ${text(metrics.s11Db)} dB; " +
                "fase de S11 ${text(metrics.s11PhaseDeg)} graus; " +
                "perda de retorno ${text(metrics.returnLossDb)} dB"
        )
    }
    if (measurement.markers.isNotEmpty()) {
        lines.add("")
        lines.add("Marcadores")
        for (marker in measurement.markers) {
            lines.add(
                "${marker.id}; ${marker.name}; ${marker.frequencyHz} Hz; " +
                    "estimado=${if (marker.estimated) "True" else "False"}; ${marker.note}"
            )
        }
    }
    return lines.joinToString("\n") + "\n"
}

fun exportTouchstoneS1pText(measurement: Measurement): String {
    if (measurement.points.isEmpty()) {
        throw ExportError("A medição não contém pontos para exportar.")
    }
    val summary = formatMeasurementSummary(measurement).split("\n")
    val lines = mutableListOf("! Exportado pelo VNA Acessível")
    for (index in 1..4) {
        if (index < summary.size) lines.add("! ${summary[index]}")
    }
    lines.add("# Hz S RI R ${formatGeneral(measurement.z0, 6)}")
    for (point in measurement.points) {
        lines.add(
            "${point.frequencyHz} " +
                String.format(java.util.Locale.US, "%.12e", point.s11.re) + " " +
                String.format(java.util.Locale.US, "%.12e", point.s11.im)
        )
    }
    return lines.joinToString("\n") + "\n"
}

private fun number(value: Double?): String {
    if (value == null) return ""
    return formatGeneral(value, 9)
}

private fun text(value: Double?): String {
    if (value == null) return "não disponível"
    return formatGeneral(value, 6)
}
