package br.org.vnaacessivel

import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.org.vnaacessivel.application.AppController
import br.org.vnaacessivel.data.StorageError
import br.org.vnaacessivel.device.DeviceException
import br.org.vnaacessivel.device.SimulatedTransport
import br.org.vnaacessivel.domain.AppSettings
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.ui.CalibrationActivity
import br.org.vnaacessivel.ui.ConnectionActivity
import br.org.vnaacessivel.ui.HistoryActivity
import br.org.vnaacessivel.ui.MarkersActivity
import br.org.vnaacessivel.ui.MeasurementsActivity
import br.org.vnaacessivel.ui.SettingsActivity
import br.org.vnaacessivel.ui.SweepActivity
import br.org.vnaacessivel.ui.ToolsActivity
import java.io.File
import org.hamcrest.CoreMatchers.containsString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SimulatorFlowTest {

    @Before
    fun setUp() {
        resetAppState()
    }

    @Test
    fun connectDisconnectAndReconnectWithSimulator() {
        ActivityScenario.launch(ConnectionActivity::class.java).use { scenario ->
            onView(withId(R.id.simulatedCheck)).perform(scrollTo(), click())
            assertTrue(textOf(scenario, R.id.deviceInfo).contains("Nenhum equipamento"))
            onView(withId(R.id.buttonConnect)).perform(scrollTo(), click())
            assertTrue(
                "Conexão simulada não concluiu",
                waitUntil(10000) { textOf(scenario, R.id.statusText).startsWith("Conectado") },
            )
            val info = textOf(scenario, R.id.deviceInfo)
            assertTrue(info.contains("NanoVNA (simulado)"))
            assertTrue(info.contains("1.2.44-sim"))
            assertTrue(info.contains("Validação com hardware real: pendente"))
            assertTrue(app().controller.isConnected)

            onView(withId(R.id.buttonDisconnect)).perform(scrollTo(), click())
            assertEquals("Desconectado.", textOf(scenario, R.id.statusText))
            assertTrue(!app().controller.isConnected)

            onView(withId(R.id.buttonReconnect)).perform(scrollTo(), click())
            assertTrue(
                "Reconexão simulada não concluiu",
                waitUntil(10000) { textOf(scenario, R.id.statusText).startsWith("Conectado") },
            )
            assertTrue(app().controller.isConnected)
        }
    }

    @Test
    fun sweepThenResultsAnalysisAndMarkers() {
        app().controller.connectSimulated()
        ActivityScenario.launch(SweepActivity::class.java).use { scenario ->
            onView(withId(R.id.startField)).perform(scrollTo(), replaceText("3"))
            onView(withId(R.id.stopField)).perform(scrollTo(), replaceText("30"))
            onView(withId(R.id.pointsField)).perform(scrollTo(), replaceText("11"))
            onView(withId(R.id.buttonStart)).perform(scrollTo(), click())
            assertTrue(
                "Varredura simulada não concluiu",
                waitUntil(15000) {
                    textOf(scenario, R.id.statusText).contains("Varredura concluída com 11 pontos")
                },
            )
            assertTrue(textOf(scenario, R.id.statusText).contains("Menor ROE"))
            assertTrue(textOf(scenario, R.id.resultText).contains("pontos: 11"))
        }
        val measurement = app().controller.measurement!!
        assertEquals(11, measurement.points.size)
        assertEquals("NanoVNA (simulado)", measurement.device.model)

        ActivityScenario.launch(MeasurementsActivity::class.java).use { scenario ->
            assertTrue(textOf(scenario, R.id.summaryText).contains("Resumo da medição"))
            assertTrue(textOf(scenario, R.id.summaryText).contains("NanoVNA (simulado)"))
            scenario.onActivity { activity ->
                val container = activity.findViewById<LinearLayout>(R.id.pointsContainer)
                assertEquals(11, container.childCount)
                val first = container.getChildAt(0) as TextView
                assertTrue(first.text.toString().contains("Ponto 1 de 11"))
                first.performClick()
            }
            assertTrue(textOf(scenario, R.id.detailText).startsWith("Ponto 1 de 11"))
            assertTrue(textOf(scenario, R.id.detailText).contains("ROE"))

            onView(withId(R.id.targetField)).perform(scrollTo(), replaceText("7.1"))
            onView(withId(R.id.limitField)).perform(scrollTo(), replaceText("2.0"))
            onView(withId(R.id.buttonAnalyze)).perform(scrollTo(), click())
            val analysis = textOf(scenario, R.id.analysisText)
            assertTrue(analysis.contains("Análise de antena"))
            assertTrue(analysis.contains("Menor ROE"))
            assertTrue(analysis.contains("Regiões contínuas") || analysis.contains("Nenhuma região"))

            onView(withId(R.id.buttonNext)).perform(scrollTo(), click())
            assertTrue(textOf(scenario, R.id.detailText).startsWith("Ponto 2 de 11"))
        }

        ActivityScenario.launch(MarkersActivity::class.java).use { scenario ->
            onView(withId(R.id.markerFreqField)).perform(scrollTo(), replaceText("7.1"))
            onView(withId(R.id.interpolateCheck)).perform(scrollTo(), click())
            onView(withId(R.id.buttonCreateMarker)).perform(scrollTo(), click())
            assertTrue(
                "Marcador não foi criado",
                waitUntil { textOf(scenario, R.id.detailText).contains("Marcador 1") },
            )
            assertTrue(textOf(scenario, R.id.detailText).contains("estimativa por interpolação"))
            scenario.onActivity { activity ->
                val container = activity.findViewById<LinearLayout>(R.id.markersContainer)
                assertEquals(1, container.childCount)
                assertTrue((container.getChildAt(0) as TextView).text.contains("Marcador 1"))
            }
            onView(withId(R.id.markerNameField)).perform(scrollTo(), replaceText("Alvo"))
            onView(withId(R.id.buttonRenameMarker)).perform(scrollTo(), click())
            scenario.onActivity { activity ->
                val row = activity.findViewById<LinearLayout>(R.id.markersContainer)
                    .getChildAt(0) as TextView
                assertTrue(row.text.toString().contains("Alvo"))
            }
            onView(withId(R.id.buttonRemoveMarker)).perform(scrollTo(), click())
            assertEquals("Marcador removido.", textOf(scenario, R.id.detailText))
            assertEquals(0, app().controller.markers.size)
        }
    }

    @Test
    fun sweepRejectsInvalidParametersWithDialog() {
        app().controller.connectSimulated()
        ActivityScenario.launch(SweepActivity::class.java).use {
            onView(withId(R.id.startField)).perform(scrollTo(), replaceText("30"))
            onView(withId(R.id.stopField)).perform(scrollTo(), replaceText("3"))
            onView(withId(R.id.pointsField)).perform(scrollTo(), replaceText("11"))
            onView(withId(R.id.buttonStart)).perform(scrollTo(), click())
            onView(withText("A frequência inicial deve ser menor que a final."))
                .check(matches(isDisplayed()))
            onView(withText("OK")).perform(click())
            assertNull(app().controller.measurement)
        }
    }

    private fun runCalibrationStep(
        scenario: ActivityScenario<CalibrationActivity>,
        buttonId: Int,
        label: String,
    ) {
        onView(withId(buttonId)).perform(scrollTo(), click())
        onView(withText("Confirmar")).perform(click())
        assertTrue(
            "Etapa $label não registrada",
            waitUntil(10000) { textOf(scenario, R.id.logText).contains("$label:") },
        )
    }

    @Test
    fun calibrationOpenShortLoadDoneSaveRecallWithSimulator() {
        app().controller.connectSimulated()
        ActivityScenario.launch(CalibrationActivity::class.java).use { scenario ->
            onView(withId(R.id.calStartField)).perform(scrollTo(), replaceText("3"))
            onView(withId(R.id.calStopField)).perform(scrollTo(), replaceText("30"))
            onView(withId(R.id.calPointsField)).perform(scrollTo(), replaceText("11"))
            onView(withId(R.id.buttonApplyRange)).perform(scrollTo(), click())
            assertTrue(
                "Faixa não foi aplicada",
                waitUntil { textOf(scenario, R.id.logText).contains("Faixa aplicada") },
            )
            runCalibrationStep(scenario, R.id.buttonReset, "RESET")
            runCalibrationStep(scenario, R.id.buttonOpen, "OPEN")
            assertTrue(
                textOf(scenario, R.id.calStatusText).contains("Estado bruto reportado pelo firmware"),
            )
            runCalibrationStep(scenario, R.id.buttonShort, "SHORT")
            runCalibrationStep(scenario, R.id.buttonLoad, "LOAD")
            runCalibrationStep(scenario, R.id.buttonDone, "DONE")
            assertTrue(textOf(scenario, R.id.logText).contains("cal'ed"))
            runCalibrationStep(scenario, R.id.buttonSave, "SAVE 0")
            runCalibrationStep(scenario, R.id.buttonRecall, "RECALL 0")
            val log = textOf(scenario, R.id.logText)
            assertTrue(log.contains("OPEN: Open standard collected."))
            assertTrue(log.contains("SHORT: Short standard collected."))
            assertTrue(log.contains("LOAD: Load standard collected."))
            assertTrue(log.contains("SAVE 0: Calibration saved to slot 0."))
            assertTrue(log.contains("RECALL 0: Calibration recalled from slot 0."))
        }
    }

    @Test
    fun invalidCalibrationSlotIsRejected() {
        app().controller.connectSimulated()
        ActivityScenario.launch(CalibrationActivity::class.java).use { scenario ->
            onView(withId(R.id.slotField)).perform(scrollTo(), replaceText("9"))
            onView(withId(R.id.buttonSave)).perform(scrollTo(), click())
            onView(withText("Informe um slot de memória válido (0 a 4)."))
                .check(matches(isDisplayed()))
            onView(withText("OK")).perform(click())
            assertTrue(textOf(scenario, R.id.logText).contains("ERRO: Informe um slot"))
        }
    }

    @Test
    fun toolsExportsImportDiagnosticsHistoryAndSettings() {
        val application = app()
        val controller = application.controller
        controller.connectSimulated()
        controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        controller.createMarker(7_100_000, "M1", interpolate = true)

        val json = controller.measurementJson()
        val csv = controller.exportCsvText()
        val txt = controller.exportTxtText()
        val s1p = controller.exportTouchstoneText()
        assertTrue(json.contains("\"schema_version\": 1"))
        assertTrue(csv.startsWith("Frequencia_Hz;S11_real;"))
        assertTrue(csv.contains("\r\n"))
        assertTrue(txt.contains("Análise de antena"))
        assertTrue(txt.contains("Marcador 1"))
        assertTrue(s1p.contains("# Hz S RI R 50"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val jsonFile = File(context.cacheDir, "test_measurement.json")
        jsonFile.writeText(json, Charsets.UTF_8)
        val loaded = AppController(AppSettings()).loadMeasurementJson(
            jsonFile.readText(Charsets.UTF_8)
        )
        assertEquals(11, loaded.points.size)
        assertEquals(1, loaded.markers.size)
        assertThrows(StorageError::class.java) {
            AppController(AppSettings()).loadMeasurementJson("{json invalido")
        }

        ActivityScenario.launch(ToolsActivity::class.java).use { scenario ->
            onView(withId(R.id.buttonDiagnostic)).perform(scrollTo(), click())
            assertTrue(
                "Diagnóstico não concluiu",
                waitUntil(15000) {
                    textOf(scenario, R.id.diagnosticText).contains("Comando: info")
                },
            )
            val diagnostic = textOf(scenario, R.id.diagnosticText)
            assertTrue(diagnostic.contains("NanoVNA (simulado)"))
            assertTrue(diagnostic.contains("somente leitura"))
        }

        ActivityScenario.launch(HistoryActivity::class.java).use { scenario ->
            assertTrue(
                waitUntil { textOf(scenario, R.id.historyText).contains("Conectado") },
            )
        }

        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            onView(withId(R.id.decimalsField)).perform(scrollTo(), replaceText("2"))
            onView(withId(R.id.z0Field)).perform(scrollTo(), replaceText("75"))
            onView(withId(R.id.buttonSaveSettings)).perform(scrollTo(), click())
            assertTrue(textOf(scenario, R.id.statusText).contains("Configurações aplicadas"))
            assertEquals(2, controller.settings.decimalPlaces)
            assertEquals(75.0, controller.settings.z0, 0.0)
        }
    }

    @Test
    fun emptyStatesAreClearWithoutMeasurement() {
        ActivityScenario.launch(MeasurementsActivity::class.java).use { scenario ->
            assertTrue(textOf(scenario, R.id.emptyText).contains("Nenhuma medição"))
        }
        ActivityScenario.launch(MarkersActivity::class.java).use { scenario ->
            assertTrue(textOf(scenario, R.id.emptyText).contains("Nenhuma medição"))
        }
    }

    @Test
    fun repeatedSimulatedScansAreStable() {
        val controller = app().controller
        controller.connectSimulated()
        repeat(10) {
            val measurement = controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
            assertEquals(11, measurement.points.size)
            assertTrue(measurement.points.all { it.s11.abs().isFinite() })
        }
        val completed = app().history.count { it.message.startsWith("Medição concluída") }
        assertEquals(10, completed)
    }

    @Test
    fun disconnectDuringOperationRejectsPartialResult() {
        val controller = app().controller
        controller.connectSimulated()
        val transport = controller.transport as SimulatedTransport
        transport.simulateDisconnect()
        assertThrows(DeviceException::class.java) {
            controller.scan(SweepConfig(3_000_000, 30_000_000, 11))
        }
        assertNull(controller.measurement)
    }
}
