package br.org.vnaacessivel

import br.org.vnaacessivel.application.AppController
import br.org.vnaacessivel.application.ControllerError
import br.org.vnaacessivel.device.DeviceException
import br.org.vnaacessivel.domain.AppSettings
import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.SweepConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerTest {

    private fun connected(): AppController {
        val controller = AppController(AppSettings())
        controller.connectSimulated()
        return controller
    }

    @Test
    fun connectAndDisconnectSimulator() {
        val logs = mutableListOf<String>()
        val controller = AppController(AppSettings(), log = { message, _ -> logs.add(message) })
        assertFalse(controller.isConnected)
        val info = controller.connectSimulated()
        assertTrue(controller.isConnected)
        assertEquals("NanoVNA (simulado)", info.model)
        assertEquals("SIMULADOR", controller.connectedPort)
        assertEquals("SIMULADOR", controller.lastConnectionMode)
        assertNotNull(controller.capabilities)
        controller.disconnect()
        assertFalse(controller.isConnected)
        assertTrue(logs.any { it.contains("Conectado") })
        assertTrue(logs.any { it.contains("Desconectado") })
    }

    @Test
    fun scanRequiresConnection() {
        val controller = AppController(AppSettings())
        val error = assertThrows(DeviceException::class.java) {
            controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        }
        assertTrue(error.message!!.contains("Conecte o equipamento"))
        assertThrows(ControllerError::class.java) { controller.analyze() }
    }

    @Test
    fun scanStoresMeasurementAndMarkers() {
        val controller = connected()
        val measurement = controller.scan(SweepConfig(3_000_000, 30_000_000, 21))
        assertEquals(21, measurement.points.size)
        assertEquals(50.0, measurement.z0, 0.0)
        assertEquals("NanoVNA (simulado)", measurement.device.model)
        assertNotNull(controller.measurement)
        val analysis = controller.analyze(7_100_000, 2.0)
        assertTrue(analysis.minSwr > 1.0)
        assertNotNull(analysis.targetPoint)
    }

    @Test
    fun scanS21ReturnsTransmissionData() {
        val controller = connected()
        val measurement = controller.scanS21(SweepConfig(3_000_000, 30_000_000, 11))
        assertTrue(measurement.points.all { it.s21 != null })
    }

    @Test
    fun markersRequireMeasurementAndWorkByPoint() {
        val controller = AppController(AppSettings())
        assertThrows(ControllerError::class.java) {
            controller.createMarker(7_100_000)
        }
        controller.connectSimulated()
        controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        val marker = controller.createMarkerAtPoint(7_000_000)
        assertEquals(1, marker.id)
        assertFalse(marker.estimated)
        val storedPoint = controller.measurement!!.points.first { it.frequencyHz == marker.frequencyHz }
        assertTrue(Math.abs(storedPoint.frequencyHz - 7_000_000) <= 2_700_000)
        val interpolated = controller.createMarker(7_100_000, interpolate = true)
        assertEquals(2, interpolated.id)
        assertTrue(interpolated.estimated)
        controller.renameMarker(2, "Alvo")
        assertEquals("Alvo", controller.markers[1].name)
        controller.removeMarker(1)
        assertEquals(1, controller.markers.size)
        assertThrows(ControllerError::class.java) { controller.renameMarker(99, "x") }
    }

    @Test
    fun markerInterpolationOutsideRangeIsRejected() {
        val controller = connected()
        controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        val error = assertThrows(ControllerError::class.java) {
            controller.createMarker(50_000_000, interpolate = true)
        }
        assertTrue(error.message!!.contains("fora da faixa"))
    }

    @Test
    fun calibrationOperationsRequireConnection() {
        val controller = AppController(AppSettings())
        assertThrows(DeviceException::class.java) { controller.calReset() }
        assertThrows(DeviceException::class.java) { controller.calOpen() }
        assertThrows(DeviceException::class.java) { controller.calDone() }
        assertThrows(DeviceException::class.java) { controller.readCalStatus() }
        assertThrows(DeviceException::class.java) { controller.saveCalibration(0) }
        assertThrows(DeviceException::class.java) { controller.applySweepConfig(3_000_000, 30_000_000, 11) }
    }

    @Test
    fun calibrationThroughController() {
        val controller = connected()
        controller.applySweepConfig(3_000_000, 30_000_000, 11)
        assertTrue(controller.calReset().isNotEmpty())
        assertTrue(controller.calOpen().isNotEmpty())
        assertTrue(controller.calShort().isNotEmpty())
        assertTrue(controller.calLoad().isNotEmpty())
        assertTrue(controller.calDone().contains("cal'ed"))
        assertTrue(controller.calOn().contains("enabled"))
        assertTrue(controller.calOff().contains("disabled"))
        assertTrue(controller.saveCalibration(1).contains("slot 1"))
        assertTrue(controller.loadCalibration(1).contains("slot 1"))
        assertTrue(controller.readCalStatus().isNotEmpty())
        assertThrows(DeviceException::class.java) { controller.saveCalibration(7) }
    }

    @Test
    fun exportAndLoadRequireMeasurement() {
        val controller = AppController(AppSettings())
        assertThrows(ControllerError::class.java) { controller.measurementJson() }
        assertThrows(ControllerError::class.java) { controller.exportCsvText() }
        assertThrows(ControllerError::class.java) { controller.exportTxtText() }
        assertThrows(ControllerError::class.java) { controller.exportTouchstoneText() }
        assertThrows(Exception::class.java) { controller.loadMeasurementJson("invalido") }
    }

    @Test
    fun saveLoadAndExportThroughController() {
        val controller = connected()
        controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        controller.createMarker(7_100_000, "M1", interpolate = true)
        val json = controller.measurementJson()
        assertTrue(json.contains("\"schema_version\": 1"))
        val other = AppController(AppSettings())
        val loaded = other.loadMeasurementJson(json)
        assertEquals(11, loaded.points.size)
        assertEquals(1, other.markers.size)
        assertTrue(controller.exportCsvText().startsWith("Frequencia_Hz;S11_real;"))
        assertTrue(controller.exportTxtText().contains("Análise de antena"))
        assertTrue(controller.exportTouchstoneText().startsWith("! Exportado pelo VNA ACessível".replace("AC", "Ac")))
    }

    @Test
    fun settingsSaverAndDiagnosticReport() {
        var saved = 0
        val controller = AppController(
            AppSettings(),
            settingsSaver = { saved++ },
        )
        controller.saveSettings()
        assertEquals(1, saved)
        assertThrows(DeviceException::class.java) { controller.diagnosticReport() }
        controller.connectSimulated()
        val report = controller.diagnosticReport()
        assertTrue(report.contains("Comando: info"))
        assertTrue(report.contains("Comando: vbat"))
        assertTrue(report.contains("4123mV"))
        assertTrue(report.contains("NanoVNA (simulado)"))
        assertTrue(report.contains("somente leitura"))
        val battery = controller.readBatteryStatus()
        assertEquals(4123, battery?.voltageMv)
        assertTrue(battery?.supported == true)
    }

    @Test
    fun scanProgressMessagesAreForwarded() {
        val controller = connected()
        val messages = mutableListOf<String>()
        controller.scan(SweepConfig(3_000_000, 30_000_000, 11), progress = { messages.add(it) })
        assertTrue(messages.any { it.contains("Iniciando varredura") })
        assertTrue(messages.any { it.contains("Varredura concluída") })
    }

    @Test
    fun measureWithCustomZ0UsesSetting() {
        val controller = AppController(AppSettings(z0 = 75.0))
        controller.connectSimulated()
        val measurement = controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        assertEquals(75.0, measurement.z0, 0.0)
        val analysis = controller.analyze()
        assertEquals(75.0, analysis.z0, 0.0)
    }

    @Test
    fun pointSortingIsApplied() {
        val unsorted = listOf(
            br.org.vnaacessivel.domain.SweepPoint(3_000_000, Complex(0.1, 0.0)),
            br.org.vnaacessivel.domain.SweepPoint(1_000_000, Complex(0.2, 0.0)),
            br.org.vnaacessivel.domain.SweepPoint(2_000_000, Complex(0.3, 0.0)),
        )
        val measurement = br.org.vnaacessivel.domain.Measurement(
            config = SweepConfig(1_000_000, 3_000_000, 3),
            points = unsorted,
        )
        assertEquals(listOf(1_000_000L, 2_000_000L, 3_000_000L), measurement.frequencies)
    }
}
