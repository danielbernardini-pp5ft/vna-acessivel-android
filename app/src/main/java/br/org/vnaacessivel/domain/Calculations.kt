package br.org.vnaacessivel.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.log10
import kotlin.math.pow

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
