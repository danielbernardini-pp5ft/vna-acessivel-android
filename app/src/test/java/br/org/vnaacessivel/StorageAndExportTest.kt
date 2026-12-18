package br.org.vnaacessivel

import br.org.vnaacessivel.application.ExportError
import br.org.vnaacessivel.application.exportCsvText
import br.org.vnaacessivel.application.exportTouchstoneS1pText
import br.org.vnaacessivel.application.exportTxtText
import br.org.vnaacessivel.data.StorageError
import br.org.vnaacessivel.data.measurementFromJson
import br.org.vnaacessivel.data.measurementToJson
import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.Marker
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.channelForFrequency
import br.org.vnaacessivel.domain.fmChannelCategory
import br.org.vnaacessivel.domain.fmChannelFrequencyHz
import br.org.vnaacessivel.domain.fmChannels
import br.org.vnaacessivel.domain.formatGeneral
import br.org.vnaacessivel.domain.formatPointWithS21
import br.org.vnaacessivel.domain.s21Db
import br.org.vnaacessivel.domain.s21PhaseDeg
import br.org.vnaacessivel.domain.allProfiles
import br.org.vnaacessivel.domain.hamProfiles
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageAndExportTest {

    private fun sample(): Measurement = Measurement(
        config = SweepConfig(3_000_000, 30_000_000, 2),
        points = listOf(
            SweepPoint(3_000_000, Complex(0.5, -0.1), Complex(0.9, 0.1)),
            SweepPoint(30_000_000, Complex(0.1, 0.2)),
        ),
        timestamp = "2026-12-15T12:00:00+00:00",
        device = DeviceInfo("NanoVNA-H4", "1.2.44", "SERIAL1", "info", "help", true),
        z0 = 50.0,
        notes = "Observação ção",
        markers = mutableListOf(Marker(1, "M1", 3_000_000, false, "nota")),
    )

    @Test
    fun measurementRoundTripPreservesData() {
        val measurement = sample()
        val json = measurementToJson(measurement)
        assertTrue(json.contains("\"schema_version\": 1"))
        assertTrue(json.contains("Observação ção"))
        val other = sample()
        other.markers.clear()
        val loaded = measurementFromJson(json)
        assertEquals(2, loaded.points.size)
        assertEquals(3_000_000L, loaded.points[0].frequencyHz)
        assertEquals(loaded.points[0].s11.re, measurement.points[0].s11.re, 1e-12)
        assertEquals(0.9, loaded.points[0].s21!!.re, 1e-12)
        assertEquals(1, loaded.markers.size)
        assertEquals("M1", loaded.markers[0].name)
        assertEquals("NanoVNA-H4", loaded.device.model)
        assertEquals("SERIAL1", loaded.device.serial)
        assertEquals("Observação ção", loaded.notes)
        assertEquals(50.0, loaded.z0, 0.0)
    }

    @Test
    fun invalidMeasurementFilesAreRejected() {
        assertThrows(StorageError::class.java) { measurementFromJson("não é json") }
        assertThrows(StorageError::class.java) { measurementFromJson("{}") }
        val newer = JSONObject().put("schema_version", 2)
        assertThrows(StorageError::class.java) { measurementFromJson(newer.toString()) }
        assertTrue(
            assertThrows(StorageError::class.java) {
                measurementFromJson(newer.toString())
            }.message!!.contains("versão mais nova")
        )
        val missing = JSONObject(measurementToJson(sample())).put("points", org.json.JSONArray())
        val missingError = assertThrows(StorageError::class.java) { measurementFromJson(missing.toString()) }
        assertTrue(missingError.message!!.contains("não contém pontos"))
        val wrongCount = JSONObject(measurementToJson(sample()))
        wrongCount.getJSONObject("config").put("points", 5)
        val wrongError = assertThrows(StorageError::class.java) { measurementFromJson(wrongCount.toString()) }
        assertTrue(wrongError.message!!.contains("não corresponde"))
        val invalidZ0 = JSONObject(measurementToJson(sample())).put("z0", -1)
        assertThrows(StorageError::class.java) { measurementFromJson(invalidZ0.toString()) }
    }

    @Test
    fun csvHasExpectedHeaderAndRows() {
        val csv = exportCsvText(sample())
        val lines = csv.replace("\r\n", "\n").trimEnd('\n').split("\n")
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("Frequencia_Hz;S11_real;S11_imag;S11_dB;ROE;"))
        assertTrue(lines[1].startsWith("3000000;"))
        assertEquals(11, lines[1].split(";").size)
    }

    @Test
    fun s21FormattingAndExportsIncludeTransmission() {
        val s21 = Complex(1.0011, -0.00035)
        val point = SweepPoint(87_500_000, Complex(0.005, 0.0), s21)
        val text = formatPointWithS21(point, 50.0, 3)
        assertTrue(text.contains("S21 0.010 dB"))
        assertTrue(text.contains("|S21| 1.001"))
        assertTrue(text.contains("fase de S21 -0.020 graus"))
        assertEquals(0.010, s21Db(s21), 0.001)
        assertEquals(-0.020, s21PhaseDeg(s21), 0.001)

        val measurement = sample()
        val csv = exportCsvText(measurement, includeS21 = true)
            .replace("\r\n", "\n").trimEnd('\n').split("\n")
        assertTrue(csv[0].endsWith(";S21_real;S21_imag;S21_dB;S21_fase_graus;Atraso_grupo_s"))
        val firstRow = csv[1].split(";")
        assertEquals(16, firstRow.size)
        assertEquals("0.900000000", firstRow[11])
        assertEquals("0.100000000", firstRow[12])
        assertEquals("", firstRow[15])
        assertTrue(csv[2].endsWith(";;;;;"))

        val txt = exportTxtText(measurement, includeS21 = true)
        assertTrue(txt.contains("Pontos com S21: 1 de 2"))
        assertTrue(txt.contains("S21 -0.861861 dB"))
        assertTrue(txt.contains("Métricas automáticas"))
        assertTrue(txt.contains("Frequência de ressonância"))
    }

    @Test
    fun groupDelayAppearsInPointTextCsvAndTxt() {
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
        val measurement = Measurement(
            config = SweepConfig(100_000_000L, 102_000_000L, 3),
            points = points,
            device = DeviceInfo("NanoVNA-H4", "1.2.44", "SERIAL1", "info", "help", true),
        )
        val pointText = formatPointWithS21(points[1], 50.0, 3, 2e-9)
        assertTrue(pointText.contains("atraso de grupo 2.000 ns"))

        val csv = exportCsvText(measurement, includeS21 = true)
            .replace("\r\n", "\n").trimEnd('\n').split("\n")
        assertEquals(16, csv[0].split(";").size)
        val rows = csv.drop(1).map { it.split(";") }
        assertEquals(16, rows[0].size)
        assertEquals(2.0e-9, rows[1][15].toDouble(), 1e-12)
        assertEquals(2.0e-9, rows[2][15].toDouble(), 1e-12)

        val txt = exportTxtText(measurement, includeS21 = true)
        assertTrue(txt.contains("atraso de grupo"))
        assertTrue(txt.contains("Frequência de ressonância"))
        assertTrue(txt.contains("S21: pico de ganho"))
    }

    @Test
    fun txtHasSummaryAnalysisPointsAndMarkers() {
        val txt = exportTxtText(sample())
        assertTrue(txt.contains("Resumo da medição"))
        assertTrue(txt.contains("Análise de antena"))
        assertTrue(txt.contains("Pontos medidos"))
        assertTrue(txt.contains("Marcadores"))
        assertTrue(txt.contains("estimado=False"))
        assertTrue(txt.contains("R não disponível").not())
    }

    @Test
    fun touchstoneHasStandardHeaderAndValues() {
        val s1p = exportTouchstoneS1pText(sample())
        assertTrue(s1p.startsWith("! Exportado pelo VNA Acessível"))
        assertTrue(s1p.contains("# Hz S RI R 50"))
        assertTrue(s1p.contains("3000000 "))
        val empty = Measurement(
            config = SweepConfig(3_000_000, 30_000_000, 2),
            points = emptyList(),
        )
        assertThrows(ExportError::class.java) { exportTouchstoneS1pText(empty) }
    }

    @Test
    fun generalFormatMatchesPythonStyle() {
        assertEquals("50", formatGeneral(50.0, 6))
        assertEquals("1.5", formatGeneral(1.5, 6))
        assertEquals("1e-05", formatGeneral(1e-5, 9))
        assertEquals("123.456", formatGeneral(123.456, 9))
        assertEquals("1e+15", formatGeneral(1e15, 9))
    }

    @Test
    fun fmChannelDataAndProfiles() {
        val channels = fmChannels()
        assertEquals(160, channels.size)
        assertEquals(76_100_000L, fmChannelFrequencyHz(141))
        assertEquals(107_900_000L, fmChannelFrequencyHz(300))
        assertEquals(200_000L, fmChannelFrequencyHz(142) - fmChannelFrequencyHz(141))
        assertEquals("RadCom", fmChannelCategory(198))
        assertEquals("RadCom", fmChannelCategory(199))
        assertEquals("RadCom", fmChannelCategory(200))
        assertEquals("FM convencional", fmChannelCategory(201))
        assertEquals(198, channelForFrequency(87_500_000))
        assertEquals(null, channelForFrequency(87_500_001))
        assertThrows(IllegalArgumentException::class.java) { fmChannelFrequencyHz(140) }
        assertThrows(IllegalArgumentException::class.java) { fmChannelFrequencyHz(301) }
        assertEquals(4, allProfiles().size - hamProfiles().size)
        assertEquals(12, hamProfiles().size)
        assertNotNull(allProfiles().firstOrNull { it.name.contains("2 metros") })
        assertFalse(allProfiles().isEmpty())
    }
}
