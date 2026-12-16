package br.org.vnaacessivel

import br.org.vnaacessivel.application.AppController
import br.org.vnaacessivel.data.CalibrationSlotCodec
import br.org.vnaacessivel.data.CalibrationSlotRecord
import br.org.vnaacessivel.domain.SweepConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationSlotTest {

    @Test
    fun slotRecordRoundTripPreservesFields() {
        val records = listOf(
            CalibrationSlotRecord(3, "OSL 144-148 MHz", 144_000_000, 148_000_000, 401,
                "2026-12-16T17:40:00Z"),
            CalibrationSlotRecord(1, "OSL 30-40 MHz", 30_000_000, 40_000_000, 11,
                "2026-12-15T10:00:00Z"),
        )
        val json = CalibrationSlotCodec.encode(records)
        val decoded = CalibrationSlotCodec.decode(json)
        assertEquals(2, decoded.size)
        assertEquals(1, decoded[0].slot)
        assertEquals(3, decoded[1].slot)
        assertEquals("OSL 144-148 MHz", decoded[1].name)
        assertEquals(144_000_000L, decoded[1].startHz)
        assertEquals(148_000_000L, decoded[1].stopHz)
        assertEquals(401, decoded[1].points)
        assertEquals("2026-12-16T17:40:00Z", decoded[1].savedAt)
    }

    @Test
    fun invalidOrEmptyRegistryIsIgnored() {
        assertTrue(CalibrationSlotCodec.decode(null).isEmpty())
        assertTrue(CalibrationSlotCodec.decode("").isEmpty())
        assertTrue(CalibrationSlotCodec.decode("não é json").isEmpty())
        assertTrue(CalibrationSlotCodec.decode("""[{"slot":9,"name":"x"}]""").isEmpty())
        assertTrue(
            CalibrationSlotCodec.decode(
                """[{"slot":2,"name":"","startHz":1,"stopHz":2,"points":2,"savedAt":"a"}]"""
            ).isEmpty()
        )
    }

    @Test
    fun controllerReadsCurrentSweepConfig() {
        val controller = AppController(settings = br.org.vnaacessivel.domain.AppSettings())
        assertNull(controller.readCurrentSweepConfig())
        controller.connectSimulated()
        assertNotNull(controller.readCurrentSweepConfig())
        controller.applySweepConfig(144_000_000, 148_000_000, 101)
        assertEquals(
            SweepConfig(144_000_000, 148_000_000, 101),
            controller.readCurrentSweepConfig(),
        )
        controller.disconnect()
        assertNull(controller.readCurrentSweepConfig())
    }
}
