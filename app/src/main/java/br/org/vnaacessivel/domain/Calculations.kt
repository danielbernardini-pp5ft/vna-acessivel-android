package br.org.vnaacessivel.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class PointMetrics(
    val frequencyHz: Long,
    val gamma: Complex,
    val s11Db: Double,
    val swr: Double,
    val impedance: Complex?,
    val zMagnitude: Double?,
    val zAngleDeg: Double?,
    val returnLossDb: Double,
    val s11PhaseDeg: Double = 0.0,
)

data class SwrRegion(
    val startHz: Long,
    val endHz: Long,
    val widthHz: Long,
    val minSwr: Double,
    val minFrequencyHz: Long,
)

fun swrFromGamma(gamma: Complex): Double {
    val magnitude = gamma.abs()
    if (!magnitude.isFinite() || magnitude >= 1.0) return Double.POSITIVE_INFINITY
    return (1.0 + magnitude) / (1.0 - magnitude)
}

fun impedanceFromGamma(gamma: Complex, z0: Double = 50.0): Complex? {
    val denominator = 1.0 - gamma.re
    val denominatorComplex = Complex(1.0 - gamma.re, -gamma.im)
    if (denominatorComplex.abs() < 1e-15) return null
    val numerator = Complex(1.0 + gamma.re, gamma.im)
    return numerator / denominatorComplex * z0
}

fun s11Db(gamma: Complex): Double {
    val magnitude = gamma.abs()
    if (magnitude == 0.0) return Double.NEGATIVE_INFINITY
    if (!magnitude.isFinite()) return Double.POSITIVE_INFINITY
    return 20.0 * log10(magnitude)
}

fun s21Db(s21: Complex): Double {
    val magnitude = s21.abs()
    if (magnitude == 0.0) return Double.NEGATIVE_INFINITY
    if (!magnitude.isFinite()) return Double.POSITIVE_INFINITY
    return 20.0 * log10(magnitude)
}

fun s21PhaseDeg(s21: Complex): Double = atan2(s21.im, s21.re) * 180.0 / Math.PI

fun s21PhaseRad(s21: Complex): Double = atan2(s21.im, s21.re)

fun wrapPhaseRadians(delta: Double): Double {
    if (!delta.isFinite()) return delta
    val twoPi = 2.0 * Math.PI
    var value = delta
    while (value > Math.PI) value -= twoPi
    while (value < -Math.PI) value += twoPi
    return value
}

/**
 * Atraso de grupo em segundos no ponto de índice informado.
 * Usa diferença central quando há vizinhos e diferença simples nas bordas.
 * Só é calculável quando os pontos têm S21.
 */
fun groupDelaySecondsAtPoint(points: List<SweepPoint>, index: Int): Double? {
    val ordered = sortPoints(points)
    if (index !in ordered.indices) return null
    if (ordered[index].s21 == null) return null
    val prev = ordered.getOrNull(index - 1)?.takeIf { it.s21 != null }
    val next = ordered.getOrNull(index + 1)?.takeIf { it.s21 != null }
    val first: SweepPoint
    val second: SweepPoint
    when {
        prev != null && next != null -> {
            first = prev
            second = next
        }
        next != null -> {
            first = ordered[index]
            second = next
        }
        prev != null -> {
            first = prev
            second = ordered[index]
        }
        else -> return null
    }
    val firstS21 = first.s21 ?: return null
    val secondS21 = second.s21 ?: return null
    val deltaFrequency = second.frequencyHz - first.frequencyHz
    if (deltaFrequency <= 0) return null
    val deltaPhase = wrapPhaseRadians(s21PhaseRad(secondS21) - s21PhaseRad(firstS21))
    return -deltaPhase / (2.0 * Math.PI * deltaFrequency.toDouble())
}

/** Atraso de grupo em segundos na frequência informada, interpolando vizinhos. */
fun groupDelaySecondsAtFrequency(points: List<SweepPoint>, frequencyHz: Long): Double? {
    val ordered = sortPoints(points).filter { it.s21 != null }
    if (ordered.size < 2) return null
    val exact = ordered.indexOfFirst { it.frequencyHz == frequencyHz }
    if (exact >= 0) return groupDelaySecondsAtPoint(ordered, exact)
    for (index in 0 until ordered.size - 1) {
        val first = ordered[index]
        val second = ordered[index + 1]
        if (frequencyHz in first.frequencyHz..second.frequencyHz) {
            val firstS21 = first.s21 ?: return null
            val secondS21 = second.s21 ?: return null
            val deltaFrequency = second.frequencyHz - first.frequencyHz
            if (deltaFrequency <= 0) return null
            val deltaPhase = wrapPhaseRadians(s21PhaseRad(secondS21) - s21PhaseRad(firstS21))
            return -deltaPhase / (2.0 * Math.PI * deltaFrequency.toDouble())
        }
    }
    return null
}

/** Frequência interpolada em que a reatância X cruza zero; escolhe a mais próxima da referência. */
fun zeroReactanceFrequencyHz(
    points: List<SweepPoint>,
    z0: Double = 50.0,
    nearFrequencyHz: Long? = null,
): Long? {
    val ordered = sortPoints(points)
    if (ordered.isEmpty()) return null
    val reference = nearFrequencyHz
    var best: Long? = null
    var bestDistance = Long.MAX_VALUE
    fun consider(frequency: Long) {
        val distance = abs(frequency - (reference ?: frequency))
        if (distance < bestDistance) {
            bestDistance = distance
            best = frequency
        }
    }
    val values = ordered.map { point ->
        val x = impedanceFromGamma(point.s11, z0)?.im
        point.frequencyHz to x
    }
    for ((frequency, x) in values) {
        if (x != null && x == 0.0) consider(frequency)
    }
    for (index in 0 until values.size - 1) {
        val (firstFrequency, firstX) = values[index]
        val (secondFrequency, secondX) = values[index + 1]
        if (firstX == null || secondX == null) continue
        if (firstX == 0.0 || secondX == 0.0) continue
        if ((firstX < 0.0 && secondX > 0.0) || (firstX > 0.0 && secondX < 0.0)) {
            val ratio = firstX / (firstX - secondX)
            val frequency = firstFrequency +
                (secondFrequency - firstFrequency).toDouble() * ratio
            consider(frequency.roundToLong())
        }
    }
    return best
}

/** Extrai a tensão da bateria em mV da resposta do comando vbat. */
fun parseBatteryMillivolts(response: String): Int? {
    val text = response.trim()
    if (text.isEmpty()) return null
    val lower = text.lowercase()
    if (listOf("not recognised", "not recognized", "unknown", "error", "usage")
            .any { lower.contains(it) }
    ) {
        return null
    }
    val match = Regex("(-?[0-9]+(?:[.,][0-9]+)?)").find(text) ?: return null
    val value = match.groupValues[1].replace(",", ".").toDoubleOrNull() ?: return null
    return when {
        lower.contains("mv") -> value.roundToInt()
        value > 100.0 -> value.roundToInt()
        value >= 1.0 && value <= 10.0 -> (value * 1000.0).roundToInt()
        else -> null
    }
}

/** Estimativa de carga de bateria Li-ion de célula única (3,3 V a 4,2 V). */
fun batteryPercentEstimate(voltageMv: Int): Int? {
    if (voltageMv <= 0) return null
    return ((voltageMv - 3300.0) / (4200.0 - 3300.0) * 100.0)
        .roundToInt()
        .coerceIn(0, 100)
}

fun returnLossDb(gamma: Complex): Double {
    val magnitude = gamma.abs()
    if (magnitude == 0.0) return Double.POSITIVE_INFINITY
    if (!magnitude.isFinite()) return Double.NEGATIVE_INFINITY
    return -20.0 * log10(magnitude)
}

fun metricsForPoint(point: SweepPoint, z0: Double = 50.0): PointMetrics {
    val impedance = impedanceFromGamma(point.s11, z0)
    val magnitude: Double?
    val angle: Double?
    if (impedance == null) {
        magnitude = null
        angle = null
    } else {
        magnitude = impedance.abs()
        angle = atan2(impedance.im, impedance.re) * 180.0 / Math.PI
    }
    return PointMetrics(
        frequencyHz = point.frequencyHz,
        gamma = point.s11,
        s11Db = s11Db(point.s11),
        swr = swrFromGamma(point.s11),
        impedance = impedance,
        zMagnitude = magnitude,
        zAngleDeg = angle,
        returnLossDb = returnLossDb(point.s11),
        s11PhaseDeg = atan2(point.s11.im, point.s11.re) * 180.0 / Math.PI,
    )
}

fun sortPoints(points: List<SweepPoint>): List<SweepPoint> =
    points.sortedBy { it.frequencyHz }

fun nearestPoint(points: List<SweepPoint>, frequencyHz: Long): SweepPoint? {
    if (points.isEmpty()) return null
    return points.minByOrNull { abs(it.frequencyHz - frequencyHz) }
}

fun interpolatePoints(first: SweepPoint, second: SweepPoint, frequencyHz: Long): SweepPoint {
    if (first.frequencyHz == second.frequencyHz) return first
    val ratio = (frequencyHz - first.frequencyHz).toDouble() /
        (second.frequencyHz - first.frequencyHz).toDouble()
    val s11 = first.s11 + (second.s11 - first.s11) * ratio
    val s21 = if (first.s21 == null || second.s21 == null) {
        null
    } else {
        first.s21 + (second.s21 - first.s21) * ratio
    }
    return SweepPoint(frequencyHz = frequencyHz, s11 = s11, s21 = s21)
}

fun interpolateAtFrequency(points: List<SweepPoint>, frequencyHz: Long): SweepPoint? {
    val ordered = sortPoints(points)
    if (ordered.isEmpty()) return null
    if (frequencyHz <= ordered.first().frequencyHz) return ordered.first()
    if (frequencyHz >= ordered.last().frequencyHz) return ordered.last()
    for (index in 0 until ordered.size - 1) {
        val first = ordered[index]
        val second = ordered[index + 1]
        if (first.frequencyHz <= frequencyHz && frequencyHz <= second.frequencyHz) {
            return interpolatePoints(first, second, frequencyHz)
        }
    }
    return null
}

fun minSwrPoint(points: List<SweepPoint>): Pair<SweepPoint, Double>? {
    if (points.isEmpty()) return null
    val best = points.minByOrNull { swrFromGamma(it.s11) } ?: return null
    return best to swrFromGamma(best.s11)
}

data class SwrMaximum(val swr: Double, val frequencyHz: Long)

/** Pior ROE da lista, usada para conferir a calibração com uma carga de 50 ohms. */
fun maxSwrPoint(points: List<SweepPoint>): SwrMaximum? {
    if (points.isEmpty()) return null
    var worst: SwrMaximum? = null
    for (point in points) {
        val raw = swrFromGamma(point.s11)
        val swr = if (raw.isNaN()) Double.POSITIVE_INFINITY else raw
        val current = worst
        if (current == null || swr > current.swr) {
            worst = SwrMaximum(swr, point.frequencyHz)
        }
    }
    return worst
}

fun swrRegions(points: List<SweepPoint>, limit: Double): List<SwrRegion> {
    if (limit <= 1.0) {
        throw IllegalArgumentException("O limite de ROE deve ser maior que 1:1.")
    }
    val ordered = sortPoints(points)
    val regions = mutableListOf<SwrRegion>()
    val current = mutableListOf<Pair<Long, Double>>()

    fun closeRegion() {
        if (current.isEmpty()) return
        val startHz = current.first().first
        val endHz = current.last().first
        val best = current.minByOrNull { it.second }!!
        regions.add(
            SwrRegion(
                startHz = startHz,
                endHz = endHz,
                widthHz = endHz - startHz,
                minSwr = best.second,
                minFrequencyHz = best.first,
            )
        )
        current.clear()
    }

    for (point in ordered) {
        val value = swrFromGamma(point.s11)
        if (value <= limit) {
            current.add(point.frequencyHz to value)
        } else {
            closeRegion()
        }
    }
    closeRegion()
    return regions
}
