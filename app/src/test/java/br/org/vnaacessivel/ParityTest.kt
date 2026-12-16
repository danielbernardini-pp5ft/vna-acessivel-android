package br.org.vnaacessivel

import br.org.vnaacessivel.application.analyze
import br.org.vnaacessivel.application.compare
import br.org.vnaacessivel.application.exportCsvText
import br.org.vnaacessivel.application.exportTouchstoneS1pText
import br.org.vnaacessivel.application.exportTxtText
import br.org.vnaacessivel.application.formatAnalysis
import br.org.vnaacessivel.application.formatComparison
import br.org.vnaacessivel.data.measurementFromJson
import br.org.vnaacessivel.data.measurementToJson
import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.Marker
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.channelForFrequency
import br.org.vnaacessivel.domain.formatDb
import br.org.vnaacessivel.domain.formatFmChannel
import br.org.vnaacessivel.domain.formatFrequencyHz
import br.org.vnaacessivel.domain.formatImpedance
import br.org.vnaacessivel.domain.formatMarker
import br.org.vnaacessivel.domain.formatMeasurementSummary
import br.org.vnaacessivel.domain.formatMetrics
import br.org.vnaacessivel.domain.formatPoint
import br.org.vnaacessivel.domain.formatSwr
import br.org.vnaacessivel.domain.fmChannelCategory
import br.org.vnaacessivel.domain.fmChannelFrequencyHz
import br.org.vnaacessivel.domain.metricsForPoint
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParityTest {

    private val vector: JSONObject by lazy {
        val stream = javaClass.classLoader!!.getResourceAsStream("parity.json")
        JSONObject(stream!!.bufferedReader(Charsets.UTF_8).readText())
    }

    private fun buildMeasurement(): Measurement {
        val pointsArray = vector.getJSONArray("points")
        val points = mutableListOf<SweepPoint>()
        for (index in 0 until pointsArray.length()) {
            val item = pointsArray.getJSONObject(index)
            val s21 = if (item.isNull("s21_re")) {
                null
            } else {
                Complex(item.getDouble("s21_re"), item.getDouble("s21_im"))
            }
            points.add(
                SweepPoint(
                    frequencyHz = item.getLong("frequency_hz"),
                    s11 = Complex(item.getDouble("s11_re"), item.getDouble("s11_im")),
                    s21 = s21,
                )
            )
        }
        return Measurement(
            config = SweepConfig(3_000_000, 30_000_000, 11),
            points = points,
            timestamp = "2026-12-15T12:00:00+00:00",
            device = DeviceInfo(
                model = "NanoVNA-H4",
                firmware = "1.2.44",
                serial = "TESTE",
                identified = true,
            ),
            z0 = 50.0,
            notes = "Teste de paridade",
            markers = mutableListOf(
                Marker(1, "M1", 7_100_000, false, "nota"),
                Marker(2, "Interpolado", 7_150_000, true, ""),
            ),
        )
    }

    @Test
    fun metricsAndFormattingMatchWindows() {
        val measurement = buildMeasurement()
        val pointsArray = vector.getJSONArray("points")
        for (index in 0 until pointsArray.length()) {
            val expected = pointsArray.getJSONObject(index)
            val point = measurement.points[index]
            val metrics = metricsForPoint(point, 50.0)
            assertEquals(expected.getDouble("s11_db"), metrics.s11Db, 1e-9)
            assertEquals(expected.getDouble("swr"), metrics.swr, 1e-9)
            assertEquals(expected.getDouble("return_loss_db"), metrics.returnLossDb, 1e-9)
            assertEquals(expected.getDouble("s11_phase_deg"), metrics.s11PhaseDeg, 1e-9)
            assertEquals(expected.getDouble("z_magnitude"), metrics.zMagnitude!!, 1e-9)
            assertEquals(expected.getDouble("z_angle_deg"), metrics.zAngleDeg!!, 1e-9)
            assertEquals(expected.getDouble("impedance_re"), metrics.impedance!!.re, 1e-9)
            assertEquals(expected.getDouble("impedance_im"), metrics.impedance!!.im, 1e-9)
            assertEquals(expected.getString("formatted"), formatPoint(point, 50.0, 3))
            assertEquals(expected.getString("formatted2"), formatPoint(point, 50.0, 2))
            assertEquals(expected.getString("metrics_text"), formatMetrics(metrics, 3))
        }
    }

    @Test
    fun summaryAnalysisAndMarkersMatchWindows() {
        val measurement = buildMeasurement()
        assertEquals(
            vector.getString("summary"),
            formatMeasurementSummary(measurement, 3),
        )
        val analysis = analyze(measurement, 7_100_000, 2.0)
        assertEquals(vector.getString("analysis_text"), formatAnalysis(analysis, 3))
        val noTarget = analyze(measurement, null, 2.0)
        assertEquals(
            vector.getString("analysis_no_target_text"),
            formatAnalysis(noTarget, 3),
        )
        val comparison = compare(measurement, measurement, 7_100_000, 2.0)
        assertEquals(vector.getString("comparison_text"), formatComparison(comparison, 3))
        val markerTexts = vector.getJSONArray("marker_texts")
        measurement.markers.forEachIndexed { index, marker ->
            assertEquals(
                markerTexts.getString(index),
                formatMarker(marker, measurement, 3),
            )
        }
    }

    @Test
    fun exportsMatchWindows() {
        val measurement = buildMeasurement()
        val exports = vector.getJSONObject("exports")
        val csv = exportCsvText(measurement)
        assertEquals(exports.getString("csv"), csv.replace("\r\n", "\n"))
        assertTrue("CSV deve usar CRLF como no Windows", csv.contains("\r\n"))
        assertEquals(
            exports.getString("txt"),
            exportTxtText(measurement, 2.0, 7_100_000).replace("\r\n", "\n"),
        )
        assertEquals(
            exports.getString("s1p"),
            exportTouchstoneS1pText(measurement).replace("\r\n", "\n"),
        )
    }

    @Test
    fun frequencyFormatsAndFmMatchWindows() {
        val formats = vector.getJSONObject("frequency_formats")
        assertEquals(formats.getString("7050000"), formatFrequencyHz(7_050_000))
        assertEquals(formats.getString("50000"), formatFrequencyHz(50_000))
        assertEquals(formats.getString("1500000000"), formatFrequencyHz(1_500_000_000))
        assertEquals(formats.getString("999"), formatFrequencyHz(999))

        val fm = vector.getJSONObject("fm")
        val channels = fm.getJSONObject("channels")
        for (key in channels.keys()) {
            val expected = channels.getJSONObject(key)
            val number = key.toInt()
            assertEquals(expected.getLong("frequency_hz"), fmChannelFrequencyHz(number))
            assertEquals(expected.getString("category"), fmChannelCategory(number))
            assertEquals(expected.getString("text"), formatFmChannel(number))
        }
        val byFrequency = fm.getJSONObject("channel_for_frequency")
        assertEquals(
            byFrequency.getInt("76100000"),
            channelForFrequency(76_100_000),
        )
        assertNull(channelForFrequency(76_150_000))
        assertNull(channelForFrequency(108_000_000))
        assertTrue(byFrequency.isNull("76150000"))
        assertTrue(byFrequency.isNull("108000000"))
    }

    @Test
    fun edgeFormatsMatchWindows() {
        val edges = vector.getJSONObject("edges")
        assertEquals(edges.getString("swr_inf"), formatSwr(Double.POSITIVE_INFINITY))
        assertEquals(edges.getString("db_neg_inf"), formatDb(Double.NEGATIVE_INFINITY))
        assertEquals(edges.getString("db_pos_inf"), formatDb(Double.POSITIVE_INFINITY))
        assertEquals(edges.getString("impedance_none"), formatImpedance(null))
    }

    @Test
    fun windowsMeasurementFileCanBeOpenedAndRoundTripped() {
        val windowsJson = vector.getString("measurement_json")
        val measurement = measurementFromJson(windowsJson)
        assertEquals("NanoVNA-H4", measurement.device.model)
        assertEquals("1.2.44", measurement.device.firmware)
        assertEquals("TESTE", measurement.device.serial)
        assertEquals(11, measurement.points.size)
        assertEquals(3_000_000L, measurement.config.startHz)
        assertEquals(30_000_000L, measurement.config.stopHz)
        assertEquals(2, measurement.markers.size)
        assertEquals("Interpolado", measurement.markers[1].name)
        assertTrue(measurement.markers[1].estimated)

        val kotlinJson = measurementToJson(measurement)
        val reparsed = measurementFromJson(kotlinJson)
        assertEquals(measurement.points.size, reparsed.points.size)
        assertEquals(measurement.points[3].s11.re, reparsed.points[3].s11.re, 1e-12)
        assertEquals(measurement.points[3].s11.im, reparsed.points[3].s11.im, 1e-12)
        assertNotNull(reparsed.points[0].s21)

        val original = JSONObject(windowsJson)
        val generated = JSONObject(kotlinJson)
        assertEquals(original.getInt("schema_version"), generated.getInt("schema_version"))
        assertEquals(original.getJSONObject("config").getInt("points"),
            generated.getJSONObject("config").getInt("points"))
        assertEquals(
            original.getJSONArray("points").length(),
            generated.getJSONArray("points").length(),
        )
    }
}
