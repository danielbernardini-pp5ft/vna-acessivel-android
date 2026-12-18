package br.org.vnaacessivel

import br.org.vnaacessivel.application.AppController
import br.org.vnaacessivel.application.CalibrationAssistant
import br.org.vnaacessivel.application.CalibrationAssistantType
import br.org.vnaacessivel.application.CalibrationStepKind
import br.org.vnaacessivel.domain.AppSettings
import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.SweepPoint
import br.org.vnaacessivel.domain.maxSwrPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationAssistantTest {

    @Test
    fun oslPlanHasExpectedOrder() {
        assertEquals(
            listOf(
                CalibrationStepKind.PREPARE,
                CalibrationStepKind.OPEN,
                CalibrationStepKind.SHORT,
                CalibrationStepKind.LOAD,
                CalibrationStepKind.DONE,
                CalibrationStepKind.VERIFY,
                CalibrationStepKind.SAVE,
            ),
            CalibrationAssistant.steps(CalibrationAssistantType.OSL),
        )
    }

    @Test
    fun twoPortPlanHasExpectedOrder() {
        assertEquals(
            listOf(
                CalibrationStepKind.PREPARE,
                CalibrationStepKind.OPEN,
                CalibrationStepKind.SHORT,
                CalibrationStepKind.LOAD,
                CalibrationStepKind.THRU,
                CalibrationStepKind.ISOLN,
                CalibrationStepKind.DONE,
                CalibrationStepKind.VERIFY,
                CalibrationStepKind.SAVE,
            ),
            CalibrationAssistant.steps(CalibrationAssistantType.FULL_2PORT),
        )
    }

    @Test
    fun parserAcceptsFirmwareStatusFormat() {
        assertEquals(
            setOf("load", "es", "er", "et", "caled"),
            CalibrationAssistant.parseFlags("load Es Er Et cal'ed"),
        )
        assertEquals(
            setOf("open", "short"),
            CalibrationAssistant.parseFlags("  OPEN   SHORT "),
        )
        assertTrue(CalibrationAssistant.parseFlags("").isEmpty())
        assertTrue(CalibrationAssistant.parseFlags("Command not recognised.").isEmpty())
    }

    @Test
    fun validatesEachStepAccordingToProtocol() {
        val osl = CalibrationAssistantType.OSL
        val full = CalibrationAssistantType.FULL_2PORT

        assertNull(
            CalibrationAssistant.validateStatus(CalibrationStepKind.PREPARE, osl, "")
        )
        assertNotNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.PREPARE, osl, "load Es Er cal'ed"
            )
        )
        assertNull(
            CalibrationAssistant.validateStatus(CalibrationStepKind.OPEN, osl, "open")
        )
        assertNotNull(
            CalibrationAssistant.validateStatus(CalibrationStepKind.OPEN, osl, "short")
        )
        assertNull(
            CalibrationAssistant.validateStatus(CalibrationStepKind.SHORT, osl, "open short")
        )
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.LOAD, osl, "load open short"
            )
        )
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.THRU, full, "load open short thru"
            )
        )
        assertNotNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.THRU, full, "load open short"
            )
        )
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.ISOLN, full, "load open short thru isoln"
            )
        )
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.DONE, osl, "load Es Er cal'ed"
            )
        )
        assertNotNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.DONE, osl, "load Es cal'ed"
            )
        )
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.DONE, full, "load isoln Es Er Et cal'ed"
            )
        )
        assertNotNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.DONE, full, "load isoln Es Er cal'ed"
            )
        )
    }

    @Test
    fun rejectsUnsupportedStatusQuery() {
        val message = CalibrationAssistant.validateStatus(
            CalibrationStepKind.OPEN,
            CalibrationAssistantType.OSL,
            "Command not recognised.",
        )
        assertNotNull(message)
        assertTrue(message!!.contains("não aceitou"))
    }

    @Test
    fun describeUsesPortaUmEPortaDois() {
        val config = br.org.vnaacessivel.domain.SweepConfig(
            87_500_000, 108_000_000, 401
        )
        val open = CalibrationAssistant.describe(
            CalibrationStepKind.OPEN,
            CalibrationAssistantType.FULL_2PORT,
            config,
            4,
            "FM",
        )
        assertTrue(open.instruction.contains("Porta 1"))
        val thru = CalibrationAssistant.describe(
            CalibrationStepKind.THRU,
            CalibrationAssistantType.FULL_2PORT,
            config,
            4,
            "FM",
        )
        assertTrue(thru.instruction.contains("Porta 1"))
        assertTrue(thru.instruction.contains("Porta 2"))
        val isoln = CalibrationAssistant.describe(
            CalibrationStepKind.ISOLN,
            CalibrationAssistantType.FULL_2PORT,
            config,
            4,
            "FM",
        )
        assertTrue(isoln.instruction.contains("Porta 2"))
        assertTrue(isoln.instruction.contains("Porta 1 aberta"))
    }

    @Test
    fun simulatedOslFlowPassesEveryStatusCheck() {
        val controller = AppController(AppSettings())
        controller.connectSimulated()
        controller.applySweepConfig(3_000_000, 30_000_000, 11)
        controller.calReset()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.PREPARE,
                CalibrationAssistantType.OSL,
                controller.readCalStatus(),
            )
        )
        controller.calOpen()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.OPEN,
                CalibrationAssistantType.OSL,
                controller.readCalStatus(),
            )
        )
        controller.calShort()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.SHORT,
                CalibrationAssistantType.OSL,
                controller.readCalStatus(),
            )
        )
        controller.calLoad()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.LOAD,
                CalibrationAssistantType.OSL,
                controller.readCalStatus(),
            )
        )
        controller.calDone()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.DONE,
                CalibrationAssistantType.OSL,
                controller.readCalStatus(),
            )
        )
    }

    @Test
    fun simulatedTwoPortFlowPassesEveryStatusCheck() {
        val controller = AppController(AppSettings())
        controller.connectSimulated()
        controller.applySweepConfig(3_000_000, 30_000_000, 11)
        controller.calReset()
        controller.calOpen()
        controller.calShort()
        controller.calLoad()
        controller.calThru()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.THRU,
                CalibrationAssistantType.FULL_2PORT,
                controller.readCalStatus(),
            )
        )
        controller.calIsolation()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.ISOLN,
                CalibrationAssistantType.FULL_2PORT,
                controller.readCalStatus(),
            )
        )
        controller.calDone()
        assertNull(
            CalibrationAssistant.validateStatus(
                CalibrationStepKind.DONE,
                CalibrationAssistantType.FULL_2PORT,
                controller.readCalStatus(),
            )
        )
    }

    @Test
    fun maxSwrPointFindsWorstPoint() {
        val matched = SweepPoint(100_000_000, Complex.ZERO)
        val mismatch = SweepPoint(101_000_000, Complex(0.2, 0.0))
        val open = SweepPoint(102_000_000, Complex(1.0, 0.0))
        val worst = maxSwrPoint(listOf(matched, mismatch, open))
        assertNotNull(worst)
        assertEquals(102_000_000L, worst!!.frequencyHz)
        assertTrue(worst.swr.isInfinite())

        val moderate = maxSwrPoint(listOf(matched, mismatch))
        assertNotNull(moderate)
        assertEquals(101_000_000L, moderate!!.frequencyHz)
        assertEquals(1.5, moderate.swr, 1e-9)
        assertNull(maxSwrPoint(emptyList()))
    }
}
