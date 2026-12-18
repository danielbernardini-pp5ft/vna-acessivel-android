package br.org.vnaacessivel

import br.org.vnaacessivel.application.analyze
import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.batteryPercentEstimate
import br.org.vnaacessivel.domain.formatAngle
import br.org.vnaacessivel.domain.formatBatteryReading
import br.org.vnaacessivel.domain.formatDb
import br.org.vnaacessivel.domain.formatGroupDelay
import br.org.vnaacessivel.domain.formatQ
import br.org.vnaacessivel.domain.groupDelaySecondsAtFrequency
import br.org.vnaacessivel.domain.groupDelaySecondsAtPoint
import br.org.vnaacessivel.domain.parseBatteryMillivolts
import br.org.vnaacessivel.domain.swrFromGamma
import br.org.vnaacessivel.domain.zeroReactanceFrequencyHz
import br.org.vnaacessivel.domain.formatFrequencyHz
import br.org.vnaacessivel.domain.formatImpedance
import br.org.vnaacessivel.domain.formatNumber
import br.org.vnaacessivel.domain.formatOhms
import br.org.vnaacessivel.domain.formatSwr
import br.org.vnaacessivel.domain.impedanceFromGamma
import br.org.vnaacessivel.domain.interpolateAtFrequency
import br.org.vnaacessivel.domain.metricsForPoint
import br.org.vnaacessivel.domain.minSwrPoint
import br.org.vnaacessivel.domain.nearestPoint
import br.org.vnaacessivel.domain.returnLossDb
import br.org.vnaacessivel.domain.s11Db
import br.org.vnaacessivel.domain.swrRegions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculationsTest {

    @Test
    fun swrOfZeroReflectionIsOne() {
        assertEquals(1.0, swrFromGamma(Complex(0.0, 0.0)), 1e-12)
    }

    @Test
    fun swrOfOneThirdReflectionIsTwo() {
        assertEquals(2.0, swrFromGamma(Complex(1.0 / 3.0, 0.0)), 1e-12)
    }

    @Test
    fun swrAtOrAboveUnitMagnitudeIsInfinite() {
        assertTrue(swrFromGamma(Complex(1.0, 0.0)).isInfinite())
        assertTrue(swrFromGamma(Complex(1.5, 0.0)).isInfinite())
    }

    @Test
    fun impedanceForOpenShortAndMatched() {
        assertNull(impedanceFromGamma(Complex(1.0, 0.0)))
        val short = impedanceFromGamma(Complex(-1.0, 0.0))
        assertNotNull(short)
        assertEquals(0.0, short!!.re, 1e-9)
        assertEquals(0.0, short.im, 1e-9)
        val matched = impedanceFromGamma(Complex(0.0, 0.0))
        assertEquals(50.0, matched!!.re, 1e-9)
    }

    @Test
    fun s11DbAndReturnLoss() {
        assertEquals(20.0 * Math.log10(0.5), s11Db(Complex(0.5, 0.0)), 1e-12)
        assertEquals(-20.0 * Math.log10(0.5), returnLossDb(Complex(0.5, 0.0)), 1e-12)
        assertTrue(s11Db(Complex(0.0, 0.0)).isInfinite())
        assertTrue(returnLossDb(Complex(0.0, 0.0)).isInfinite())
    }

    @Test
    fun metricsContainDerivedValues() {
        val point = SweepPoint(7_100_000, Complex(0.2, -0.1))
        val metrics = metricsForPoint(point, 50.0)
        assertEquals(7_100_000, metrics.frequencyHz)
        assertEquals(swrFromGamma(point.s11), metrics.swr, 1e-12)
        assertNotNull(metrics.impedance)
        assertEquals(
            metrics.impedance!!.abs(),
            metrics.zMagnitude!!,
            1e-9,
        )
        assertEquals(
            Math.toDegrees(Math.atan2(point.s11.im, point.s11.re)),
            metrics.s11PhaseDeg,
            1e-9,
        )
    }

    @Test
    fun nearestInterpolationAndMinimum() {
        val points = listOf(
            SweepPoint(1_000_000, Complex(0.5, 0.0)),
            SweepPoint(2_000_000, Complex(0.1, 0.0)),
            SweepPoint(3_000_000, Complex(0.3, 0.0)),
        )
        assertEquals(2_000_000, nearestPoint(points, 1_900_000)!!.frequencyHz)
        val interpolated = interpolateAtFrequency(points, 1_500_000)!!
        assertEquals(0.3, interpolated.s11.re, 1e-9)
        assertEquals(1_000_000, interpolateAtFrequency(points, 10)!!.frequencyHz)
        val best = minSwrPoint(points)!!
        assertEquals(2_000_000, best.first.frequencyHz)
        assertEquals(swrFromGamma(Complex(0.1, 0.0)), best.second, 1e-12)
    }

    @Test
    fun swrRegionsFindContiguousRegions() {
        val points = listOf(
            SweepPoint(1_000_000, Complex(0.1, 0.0)),
            SweepPoint(2_000_000, Complex(0.2, 0.0)),
            SweepPoint(3_000_000, Complex(0.8, 0.0)),
            SweepPoint(4_000_000, Complex(0.15, 0.0)),
        )
        val regions = swrRegions(points, 2.0)
        assertEquals(2, regions.size)
        assertEquals(1_000_000, regions[0].startHz)
        assertEquals(2_000_000, regions[0].endHz)
        assertEquals(1_000_000, regions[0].widthHz)
        assertEquals(1_000_000, regions[0].minFrequencyHz)
    }

    @Test
    fun swrRegionsRejectInvalidLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            swrRegions(listOf(SweepPoint(1_000_000, Complex(0.1, 0.0))), 1.0)
        }
    }

    @Test
    fun analysisRejectsInvalidInputs() {
        val measurement = Measurement(
            config = SweepConfig(1_000_000, 2_000_000, 2),
            points = listOf(
                SweepPoint(1_000_000, Complex(0.1, 0.0)),
                SweepPoint(2_000_000, Complex(0.2, 0.0)),
            ),
            device = DeviceInfo(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            analyze(measurement, null, 1.0)
        }
        val empty = Measurement(
            config = SweepConfig(1_000_000, 2_000_000, 2),
            points = emptyList(),
            device = DeviceInfo(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            analyze(empty)
        }
    }

    @Test
    fun groupDelayFromS21PhaseSlope() {
        val delay = 2.0e-9
        val points = (0..2).map { index ->
            val frequency = 100_000_000L + index * 1_000_000L
            val phase = -2.0 * Math.PI * frequency * delay
            SweepPoint(
                frequency,
                Complex(0.0, 0.0),
                Complex(kotlin.math.cos(phase), kotlin.math.sin(phase)),
            )
        }
        assertEquals(delay, groupDelaySecondsAtPoint(points, 1)!!, 1e-13)
        assertEquals(delay, groupDelaySecondsAtPoint(points, 0)!!, 1e-13)
        assertEquals(delay, groupDelaySecondsAtPoint(points, 2)!!, 1e-13)
        assertEquals(delay, groupDelaySecondsAtFrequency(points, 101_500_000L)!!, 1e-13)
        assertNull(groupDelaySecondsAtPoint(points.map { it.copy(s21 = null) }, 1))
    }

    @Test
    fun zeroReactanceFindsCrossing() {
        fun gammaFor(x: Double): Complex {
            val z = Complex(50.0, x)
            return (z - Complex(50.0, 0.0)) / (z + Complex(50.0, 0.0))
        }
        val points = listOf(
            SweepPoint(1_000_000L, gammaFor(-10.0)),
            SweepPoint(2_000_000L, gammaFor(10.0)),
        )
        assertEquals(1_500_000L, zeroReactanceFrequencyHz(points))
    }

    @Test
    fun analysisComputesResonanceBandwidthAndQ() {
        val points = listOf(
            SweepPoint(1_000_000L, Complex(0.5, 0.0), Complex(0.8, 0.0)),
            SweepPoint(2_000_000L, Complex(0.2, 0.0), Complex(0.9, 0.0)),
            SweepPoint(3_000_000L, Complex(0.1, 0.0), Complex(1.0, 0.0)),
            SweepPoint(4_000_000L, Complex(0.2, 0.0), Complex(0.9, 0.0)),
            SweepPoint(5_000_000L, Complex(0.5, 0.0), Complex(0.8, 0.0)),
        )
        val measurement = Measurement(
            config = SweepConfig(1_000_000L, 5_000_000L, 5),
            points = points,
            device = DeviceInfo(),
        )
        val result = analyze(measurement, null, 2.0)
        assertEquals(3_000_000L, result.minFrequencyHz)
        assertEquals(2_000_000L, result.bandStartHz)
        assertEquals(4_000_000L, result.bandEndHz)
        assertEquals(2_000_000L, result.bandwidthHz)
        assertEquals(1.5, result.qFactor!!, 1e-9)
        assertTrue(!result.bandwidthLimitedBySweep)
        assertEquals(3_000_000L, result.s21PeakFrequencyHz)
        assertEquals(0.0, result.s21PeakDb!!, 1e-9)
        assertEquals(4_000_000L, result.s21Bandwidth3DbHz)
        assertEquals(0.75, result.s21QFactor!!, 1e-9)
    }

    @Test
    fun batteryParsingAndFormatting() {
        assertEquals(4213, parseBatteryMillivolts("4213mV"))
        assertEquals(4123, parseBatteryMillivolts("4.123V"))
        assertEquals(4213, parseBatteryMillivolts("4213"))
        assertNull(parseBatteryMillivolts("Command not recognised."))
        assertNull(parseBatteryMillivolts(""))
        assertEquals(0, batteryPercentEstimate(3300))
        assertEquals(100, batteryPercentEstimate(4200))
        assertEquals(50, batteryPercentEstimate(3750))
        assertEquals("4.123 V (estimativa 91%)", formatBatteryReading(4123))
        assertEquals("não disponível", formatBatteryReading(null))
    }

    @Test
    fun formattingOfSpecialValues() {
        assertEquals("12.000 ns", formatGroupDelay(12e-9))
        assertEquals("1.500 µs", formatGroupDelay(1.5e-6))
        assertEquals("não disponível", formatGroupDelay(null))
        assertEquals("1.50", formatQ(1.5))
        assertEquals("não disponível", formatQ(null))
        assertEquals("não disponível", formatNumber(Double.NaN))
        assertEquals("infinita", formatNumber(Double.POSITIVE_INFINITY))
        assertEquals("indefinida", formatNumber(Double.NEGATIVE_INFINITY))
        assertEquals("não disponível", formatOhms(null))
        assertEquals("1.23 graus", formatAngle(1.2339))
        assertEquals("1.50 dB", formatDb(1.5))
        assertEquals("não disponível", formatSwr(Double.NaN))
        assertEquals("7.050000 MHz", formatFrequencyHz(7_050_000))
        assertEquals("50.000000 MHz", formatFrequencyHz(50_000_000))
        assertEquals("não disponível", formatImpedance(null))
    }
}
