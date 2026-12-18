package br.org.vnaacessivel

import br.org.vnaacessivel.device.SimulatedTransport
import br.org.vnaacessivel.device.TransportException
import br.org.vnaacessivel.device.TransportTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedTransportTest {

    private fun command(transport: SimulatedTransport, text: String): String {
        transport.resetInputBuffer()
        transport.write((text + "\r").toByteArray(Charsets.US_ASCII))
        return String(
            transport.readUntil("ch>".toByteArray(), 1.0),
            Charsets.US_ASCII,
        ).replace("ch>", "")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    @Test
    fun identifiesAsSimulator() {
        val transport = SimulatedTransport()
        transport.open()
        val info = command(transport, "info")
        assertTrue(info.contains("NanoVNA (simulado)"))
        assertTrue(info.contains("50k ~ 1.5GHz"))
        assertEquals("1.2.44-sim", command(transport, "version"))
        assertTrue(command(transport, "help").contains("scan"))
        assertTrue(command(transport, "help").contains("sd_list"))
        assertEquals("SIM0001", command(transport, "SN"))
    }

    @Test
    fun respondsToSweepFrequenciesAndData() {
        val transport = SimulatedTransport()
        transport.open()
        assertEquals("", command(transport, "sweep 3000000 30000000 11"))
        val frequencies = command(transport, "frequencies").split("\n")
        assertEquals(11, frequencies.size)
        assertEquals("3000000", frequencies.first())
        assertEquals("30000000", frequencies.last())
        val data = command(transport, "data 0").split("\n")
        assertEquals(11, data.size)
    }

    @Test
    fun calibrationStateMachine() {
        val transport = SimulatedTransport()
        transport.open()
        assertEquals("load Es Er Et cal'ed", command(transport, "cal"))
        assertTrue(command(transport, "cal reset").contains("reset"))
        assertEquals("", command(transport, "cal"))
        assertTrue(command(transport, "cal open").contains("Open"))
        assertEquals("open", command(transport, "cal"))
        assertTrue(command(transport, "cal short").contains("Short"))
        assertEquals("open short", command(transport, "cal"))
        assertTrue(command(transport, "cal load").contains("Load"))
        assertEquals("load open short", command(transport, "cal"))
        assertTrue(command(transport, "cal thru").contains("Thru"))
        assertTrue(command(transport, "cal isoln").contains("Isolation"))
        assertEquals("load open short thru isoln", command(transport, "cal"))
        assertTrue(command(transport, "cal done").contains("cal'ed"))
        assertTrue(command(transport, "cal").contains("Es"))
        assertTrue(command(transport, "cal").contains("Et"))
        assertTrue(command(transport, "cal on").contains("enabled"))
        assertTrue(command(transport, "cal off").contains("disabled"))
        assertTrue(command(transport, "cal").contains("cal'ed") == false)
        assertEquals("Command not recognised.", command(transport, "cal inventado"))
        assertEquals("4123mV", command(transport, "vbat"))
    }

    @Test
    fun sdCommandsListAndDelete() {
        val transport = SimulatedTransport()
        transport.open()
        val list = command(transport, "sd_list")
        assertTrue(list.contains("cal_fm.cal 13"))
        assertTrue(list.contains("medicao_fm.s2p "))
        assertEquals("delete: cal_fm.cal OK", command(transport, "sd_delete cal_fm.cal"))
        assertFalse(command(transport, "sd_list").contains("cal_fm.cal"))
        assertTrue(command(transport, "sd_delete cal_fm.cal").contains("err"))
        assertTrue(command(transport, "sd_read falta.cal").contains("err: no file"))
    }

    @Test
    fun saveAndRecallValidateSlots() {
        val transport = SimulatedTransport()
        transport.open()
        assertTrue(command(transport, "save 0").contains("slot 0"))
        assertTrue(command(transport, "recall 0").contains("slot 0"))
        assertEquals("Save slot must be 0-4.", command(transport, "save 5"))
        assertEquals("Recall slot must be 0-4.", command(transport, "recall 9"))
        assertEquals("Command not recognised.", command(transport, "save abc"))
    }

    @Test
    fun closedTransportRejectsCommands() {
        val transport = SimulatedTransport()
        assertThrows(TransportException::class.java) {
            transport.write("info\r".toByteArray())
        }
        transport.open()
        transport.simulateDisconnect()
        assertFalse(transport.isOpen)
        assertThrows(TransportException::class.java) {
            transport.readUntil("ch>".toByteArray(), 1.0)
        }
    }

    @Test
    fun injectedTimeoutAndCustomErrorsWork() {
        val failing = SimulatedTransport(failCommands = listOf("info"))
        failing.open()
        assertThrows(TransportTimeout::class.java) {
            command(failing, "info")
        }
        val erroring = SimulatedTransport(errorCommands = mapOf("info" to "Falha simulada"))
        erroring.open()
        assertEquals("Falha simulada", command(erroring, "info"))
    }

    @Test
    fun scanRejectsOutOfRangePoints() {
        val transport = SimulatedTransport()
        transport.open()
        assertEquals(
            "sweep points exceeds range 11 -201",
            command(transport, "scan 1000000 2000000 5 7"),
        )
        val lines = command(transport, "scan 1000000 2000000 11 7").split("\n")
        assertEquals(11, lines.size)
        assertEquals(5, lines.first().split(" ").size)
    }
}
