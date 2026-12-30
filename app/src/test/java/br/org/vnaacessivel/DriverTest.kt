package br.org.vnaacessivel

import br.org.vnaacessivel.device.DeviceException
import br.org.vnaacessivel.device.DeviceIdentityHint
import br.org.vnaacessivel.device.NanoVna
import br.org.vnaacessivel.device.OperationCancelledException
import br.org.vnaacessivel.device.SimulatedTransport
import br.org.vnaacessivel.device.Transport
import br.org.vnaacessivel.device.syntheticS11
import br.org.vnaacessivel.device.syntheticS21
import br.org.vnaacessivel.device.TransportException
import br.org.vnaacessivel.device.TransportTimeout
import br.org.vnaacessivel.domain.SweepConfig
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverTest {

    @Test
    fun connectIdentifiesSimulatedDevice() {
        val driver = NanoVna(SimulatedTransport())
        val info = driver.connect()
        assertEquals("NanoVNA (simulado)", info.model)
        assertEquals("1.2.44-sim", info.firmware)
        assertEquals("SIM0001", info.serial)
        assertTrue(info.identified)
        val caps = driver.capabilities
        assertEquals(50_000L, caps.minFrequencyHz)
        assertEquals(1_500_000_000L, caps.maxFrequencyHz)
        assertEquals(11, caps.minPoints)
        assertEquals(201, caps.maxPoints)
        assertTrue(caps.supportsScan)
        assertTrue(caps.supportsS21)
        assertTrue(caps.supportsCalStatus)
        assertTrue(caps.supportsSdCard)
        assertFalse(caps.validated)
        assertTrue(caps.notes.isNotEmpty())
        val battery = driver.readBatteryStatus()
        assertEquals(4123, battery.voltageMv)
        assertTrue(battery.supported)
        driver.disconnect()
    }

    @Test
    fun scanReturnsPointsAndResonance() {
        val transport = SimulatedTransport()
        val driver = NanoVna(transport)
        driver.connect()
        val config = SweepConfig(3_000_000, 30_000_000, 21)
        val progress = mutableListOf<String>()
        val points = driver.scan(config, { progress.add(it) })
        assertEquals(21, points.size)
        assertEquals(3_000_000L, points.first().frequencyHz)
        assertEquals(30_000_000L, points.last().frequencyHz)
        assertTrue(points.all { it.s21 != null })
        assertTrue(points.zipWithNext().all { it.first.frequencyHz <= it.second.frequencyHz })
        assertTrue(progress.isNotEmpty())
        assertTrue(transport.calls.any { it.startsWith("scan 3000000 30000000 21 7") })
    }

    @Test
    fun scanFallsBackToSweepAndData() {
        val transport = SimulatedTransport(
            errorCommands = mapOf("scan " to "Command not recognised.")
        )
        val driver = NanoVna(transport)
        driver.connect()
        val points = driver.scan(SweepConfig(3_000_000, 30_000_000, 11))
        assertEquals(11, points.size)
        assertTrue(transport.calls.contains("sweep 3000000 30000000 11"))
        assertTrue(transport.calls.contains("frequencies"))
        assertTrue(transport.calls.contains("data 0"))
        assertTrue(transport.calls.contains("data 1"))
        assertTrue(points.all { it.s21 != null })
    }

    @Test
    fun connectsAndScansOriginalNanoVnaF() {
        val transport = NanoVnaFTransport()
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        val info = driver.connect()
        assertEquals("NanoVNA-F", info.model)
        assertEquals("original (sem comando version)", info.firmware)
        assertEquals("", info.serial)
        assertEquals("", info.infoText)
        assertTrue(info.helpText.contains("pause"))
        assertTrue(info.helpText.contains("sweep"))
        assertTrue(info.identified)
        val caps = driver.capabilities
        assertFalse(caps.supportsScan)
        assertFalse(caps.supportsSweepPoints)
        assertTrue(caps.supportsS21)
        assertTrue(caps.supportsCalStatus)
        assertFalse(caps.supportsSdCard)
        assertEquals(101, caps.minPoints)
        assertEquals(101, caps.maxPoints)
        assertTrue(caps.notes.any { it.contains("101 pontos fixos") })

        val points = driver.scan(SweepConfig(87_500_000, 108_000_000, 101))
        assertEquals(101, points.size)
        assertEquals(87_500_000L, points.first().frequencyHz)
        assertEquals(108_000_000L, points.last().frequencyHz)
        assertEquals(syntheticS11(87_500_000L).re, points.first().s11.re, 1e-4)
        assertTrue(points.all { it.s21 != null })
        assertTrue(transport.calls.contains("sweep 87500000 108000000"))
        assertFalse(transport.calls.contains("sweep 87500000 108000000 101"))
        assertTrue(transport.calls.contains("pause"))
        assertTrue(transport.calls.contains("resume"))
        assertTrue(transport.calls.contains("frequencies"))
        assertTrue(transport.calls.contains("data 0"))
        assertTrue(transport.calls.contains("data 1"))
        val pauseIndex = transport.calls.indexOfLast { it == "pause" }
        assertTrue(pauseIndex > 0)
        assertTrue(transport.calls.indexOf("data 0") > pauseIndex)
        assertTrue(transport.calls.indexOf("data 1") > pauseIndex)

        val applied = driver.applySweepConfig(SweepConfig(3_000_000, 30_000_000, 101))
        assertEquals("", applied)
        assertTrue(transport.calls.contains("sweep 3000000 30000000"))
        assertFalse(transport.calls.contains("sweep 3000000 30000000 101"))
        val error = assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(87_500_000, 108_000_000, 201))
        }
        assertTrue(error.message!!.contains("101"))
        assertTrue(error.message!!.contains("fixa"))
        driver.disconnect()
    }

    @Test
    fun recognizesOriginalNanoVnaFByProtocolEvenWithGenericUsbModel() {
        val transport = NanoVnaFTransport("USB Serial Device (COM5)")
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        val info = driver.connect()
        assertEquals("NanoVNA-F", info.model)
        assertEquals("original (sem comando version)", info.firmware)
        assertFalse(driver.capabilities.supportsSweepPoints)
        assertEquals(101, driver.capabilities.minPoints)
        assertEquals(101, driver.capabilities.maxPoints)
        driver.disconnect()
    }

    @Test
    fun calibrationSequenceOnOriginalNanoVnaFReadsFreshSweep() {
        val transport = NanoVnaFTransport()
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        driver.connect()
        driver.applySweepConfig(SweepConfig(87_500_000, 108_000_000, 101))
        driver.calReset()
        assertEquals("", driver.readCalStatus())
        driver.calOpen()
        assertEquals(true, transport.lastCalFresh)
        assertEquals("open", driver.readCalStatus())
        driver.calShort()
        assertEquals("open short", driver.readCalStatus())
        driver.calLoad()
        assertEquals("load open short", driver.readCalStatus())
        driver.calDone()
        assertEquals("load Es Er cal'ed", driver.readCalStatus())
        driver.calOff()
        assertEquals("load Es Er", driver.readCalStatus())
        driver.calOn()
        assertEquals("load Es Er cal'ed", driver.readCalStatus())
        driver.saveCalibration(4)
        driver.loadCalibration(4)
        assertTrue(transport.calls.contains("save 4"))
        assertTrue(transport.calls.contains("recall 4"))
        val points = driver.scan(SweepConfig(87_500_000, 108_000_000, 101))
        assertEquals(101, points.size)
        assertTrue(points.all { it.s21 != null })
        driver.disconnect()
    }

    @Test
    fun listsReadsAndDeletesSdFiles() {
        val driver = NanoVna(SimulatedTransport())
        driver.connect()
        val files = driver.listSdFiles()
        assertEquals(2, files.size)
        val cal = files.first { it.name == SimulatedTransport.SIM_SD_CAL }
        assertEquals(13L, cal.sizeBytes)
        val data = driver.readSdFile(cal.name)
        assertTrue(data.contentEquals(SimulatedTransport.defaultSdFiles().getValue(cal.name)))
        // O conteúdo contém a sequência \r\nch>, que não pode encerrar a leitura antes da hora.
        assertEquals(13, data.size)
        val s2p = String(driver.readSdFile(SimulatedTransport.SIM_SD_S2P), Charsets.US_ASCII)
        assertTrue(s2p.contains("# Hz S RI R 50"))
        val result = driver.deleteSdFile(cal.name)
        assertTrue(result.contains("delete: cal_fm.cal OK"))
        assertEquals(1, driver.listSdFiles().size)
        val missing = assertThrows(DeviceException::class.java) { driver.readSdFile(cal.name) }
        assertTrue(missing.message!!.contains("não encontrado"))
        val deleteMissing = assertThrows(DeviceException::class.java) { driver.deleteSdFile(cal.name) }
        assertTrue(deleteMissing.message!!.contains("Não foi possível excluir"))
        driver.disconnect()
    }

    @Test
    fun sdCardAbsentAndInvalidNames() {
        val noCard = NanoVna(SimulatedTransport(sdCardPresent = false))
        noCard.connect()
        val listError = assertThrows(DeviceException::class.java) { noCard.listSdFiles() }
        assertTrue(listError.message!!.contains("Cartão microSD não encontrado"))
        val readError = assertThrows(DeviceException::class.java) {
            noCard.readSdFile(SimulatedTransport.SIM_SD_CAL)
        }
        assertTrue(readError.message!!.contains("Cartão microSD não encontrado"))
        val deleteError = assertThrows(DeviceException::class.java) {
            noCard.deleteSdFile(SimulatedTransport.SIM_SD_CAL)
        }
        assertTrue(deleteError.message!!.contains("Cartão microSD não encontrado"))

        val driver = NanoVna(SimulatedTransport())
        driver.connect()
        assertThrows(DeviceException::class.java) { driver.readSdFile("arquivo com espaco.cal") }
        assertThrows(DeviceException::class.java) { driver.readSdFile("aspas\"cal.cal") }
        assertThrows(DeviceException::class.java) { driver.deleteSdFile("arquivo com espaco.cal") }
        driver.disconnect()
    }

    @Test
    fun scanWithoutConnectionFails() {
        val driver = NanoVna(SimulatedTransport())
        val error = assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(3_000_000, 30_000_000, 11))
        }
        assertTrue(error.message!!.contains("Conecte o equipamento"))
    }

    @Test
    fun scanCanBeCancelledBeforeStart() {
        val driver = NanoVna(SimulatedTransport())
        driver.connect()
        val cancel = AtomicBoolean(true)
        assertThrows(OperationCancelledException::class.java) {
            driver.scan(SweepConfig(3_000_000, 30_000_000, 11), null, cancel)
        }
    }

    @Test
    fun scanRejectsPointsOutsideCapabilities() {
        val driver = NanoVna(SimulatedTransport())
        driver.connect()
        assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(3_000_000, 30_000_000, 10))
        }
        assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(3_000_000, 30_000_000, 202))
        }
        assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(10, 30_000, 11))
        }
        assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(30_000_000, 2_000_000_000, 11))
        }
    }

    @Test
    fun scanRejectsIncompleteOrInvalidResponses() {
        val incomplete = ScriptedTransport(
            responses = mutableListOf(
                "info" to "Model: NanoVNA-H4\nFrequency: 50k ~ 1.5GHz",
                "version" to "1.2.44",
                "help" to "scan sweep cal",
                "sweep" to "",
                "SN" to "1",
                "scan 1000000 2000000 3 7" to "1000000 0.1 0.0\n2000000 0.2 0.0",
            )
        )
        val driver = NanoVna(incomplete)
        driver.connect()
        val error = assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(1_000_000, 2_000_000, 3))
        }
        assertTrue(error.message!!.contains("Varredura incompleta"))

        val malformed = ScriptedTransport(
            responses = mutableListOf(
                "info" to "Model: NanoVNA-H4",
                "version" to "1.2.44",
                "help" to "scan",
                "sweep" to "",
                "SN" to "1",
                "scan 1000000 2000000 2 7" to "texto invalido",
            )
        )
        val driver2 = NanoVna(malformed)
        driver2.connect()
        val error2 = assertThrows(DeviceException::class.java) {
            driver2.scan(SweepConfig(1_000_000, 2_000_000, 2))
        }
        assertTrue(error2.message!!.contains("varredura"))
    }

    @Test
    fun connectTimeoutOnAllCommandsRaisesDeviceError() {
        val transport = SimulatedTransport(failCommands = listOf(""))
        val driver = NanoVna(transport)
        val error = assertThrows(DeviceException::class.java) { driver.connect() }
        assertTrue(error.message!!.contains("NanoVNA compatível"))
        assertFalse(transport.isOpen)
    }

    @Test
    fun calibrationSequenceWorks() {
        val transport = SimulatedTransport()
        val driver = NanoVna(transport)
        driver.connect()
        assertTrue(driver.readCalStatus().contains("cal'ed"))
        assertTrue(driver.calReset().contains("reset", ignoreCase = true))
        assertTrue(driver.calOpen().contains("Open", ignoreCase = true))
        assertTrue(driver.calShort().contains("Short", ignoreCase = true))
        assertTrue(driver.calLoad().contains("Load", ignoreCase = true))
        assertTrue(driver.calThru().contains("Thru", ignoreCase = true))
        assertTrue(driver.calIsolation().contains("Isolation", ignoreCase = true))
        val done = driver.calDone()
        assertTrue(done.contains("cal'ed"))
        assertTrue(driver.calOn().contains("enabled", ignoreCase = true))
        assertTrue(driver.calOff().contains("disabled", ignoreCase = true))
        assertTrue(driver.saveCalibration(0).contains("slot 0"))
        assertTrue(driver.loadCalibration(0).contains("slot 0"))
        val calls = transport.calls
        assertTrue(calls.containsAll(listOf(
            "cal", "cal reset", "cal open", "cal short", "cal load",
            "cal thru", "cal isoln", "cal done", "cal on", "cal off",
            "save 0", "recall 0",
        )))
    }

    @Test
    fun calibrationRejectsInvalidSlots() {
        val driver = NanoVna(SimulatedTransport())
        driver.connect()
        assertThrows(DeviceException::class.java) { driver.saveCalibration(-1) }
        assertThrows(DeviceException::class.java) { driver.saveCalibration(5) }
        assertThrows(DeviceException::class.java) { driver.loadCalibration(99) }
    }

    @Test
    fun applySweepConfigWorksAndValidates() {
        val transport = SimulatedTransport()
        val driver = NanoVna(transport)
        assertThrows(DeviceException::class.java) {
            driver.applySweepConfig(SweepConfig(3_000_000, 30_000_000, 11))
        }
        driver.connect()
        driver.applySweepConfig(SweepConfig(3_000_000, 30_000_000, 11))
        assertTrue(transport.calls.contains("sweep 3000000 30000000 11"))
        assertThrows(DeviceException::class.java) {
            driver.applySweepConfig(SweepConfig(3_000_000, 2_000_000_000, 11))
        }
    }

    @Test
    fun driverParsesInfoTexts() {
        assertEquals("NanoVNA-H 4", NanoVna.parseModel("Model: NanoVNA-H 4"))
        assertEquals("H4", NanoVna.parseModel("Board: H4"))
        assertNull(NanoVna.parseModel("sem modelo"))
        assertEquals("NanoVNA-F", NanoVna.cleanModelName("NanoVNA-F Virtual COMPort"))
        assertEquals("NanoVNA-H", NanoVna.cleanModelName("NanoVNA-H"))
        assertNull(NanoVna.cleanModelName("USB Serial"))
        assertNull(NanoVna.cleanModelName("Virtual COMPort"))
        assertEquals(Triple(50_000L, 1_500_000_000L, 101),
            NanoVna.parseSweepTriplet("50000 1500000000 101"))
        assertEquals("", NanoVna.cleanProbeText("Command not recognised."))
        assertEquals("", NanoVna.cleanProbeText("usage: data [array]"))
        assertEquals("Model: NanoVNA-H4", NanoVna.cleanProbeText("Model: NanoVNA-H4"))
        assertTrue(NanoVna.isFixed101Console("", "", "50000 1000000000 101", "desconhecido"))
        assertTrue(NanoVna.isFixed101Console(
            "",
            NANO_VNA_F_HELP,
            "50000 1000000000 101",
            "desconhecido",
        ))
        assertFalse(NanoVna.isFixed101Console(
            "Model: NanoVNA-F_V2\nFrequency: 50k ~ 3GHz",
            "scan sweep cal data",
            "50000 3000000000 101",
            "NanoVNA-F_V2",
        ))

        assertEquals(50_000L to 1_500_000_000L,
            NanoVna.parseFrequencyRange("Frequency: 50k ~ 1.5GHz"))
        assertEquals(50_000L to 1_500_000_000L,
            NanoVna.parseFrequencyRange("Frequency: 50k-1.5GHz"))
        assertEquals(50_000L to 1_500_000_000L,
            NanoVna.parseFrequencyRange("Frequency: 50k to 1.5GHz"))
        assertEquals(50_000L to 1_500_000_000L,
            NanoVna.parseFrequencyRange("Frequency: 50 kHz a 1.5 GHz"))
        assertEquals(null to null,
            NanoVna.parseFrequencyRange("Model: algo"))

        assertEquals("", NanoVna.parseSerial("Command not recognised."))
        assertEquals("ABC123", NanoVna.parseSerial("SN: ABC123"))
    }

    @Test
    fun deviceWithoutNanoVnaAnswersIsRejected() {
        val transport = ScriptedTransport(
            responses = mutableListOf(
                "info" to "",
                "version" to "",
                "help" to "",
                "sweep" to "",
                "SN" to "",
            )
        )
        val driver = NanoVna(transport)
        val error = assertThrows(DeviceException::class.java) { driver.connect() }
        assertTrue(error.message!!.contains("NanoVNA compatível"))
    }

    @Test
    fun identifyUsesUsbModelFallbackAndToleratesMissingInfo() {
        val simulated = SimulatedTransport(
            errorCommands = mapOf("info" to "Command not recognised."),
        )
        val transport = object : Transport by simulated, DeviceIdentityHint {
            override val fallbackModel: String = "NanoVNA-H"
        }
        val driver = NanoVna(transport)
        val info = driver.connect()
        assertEquals("NanoVNA-H", info.model)
        assertEquals("1.2.44-sim", info.firmware)
        assertTrue(info.identified)
        driver.disconnect()
    }

    @Test
    fun identifyFailsWhenDeviceDoesNotAnswerNanoVnaCommands() {
        val transport = object : Transport {
            override var isOpen: Boolean = false
            override fun open() { isOpen = true }
            override fun close() { isOpen = false }
            override fun write(data: ByteArray) {}
            override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray =
                "ch>".toByteArray(Charsets.US_ASCII)
            override fun resetInputBuffer() {}
        }
        val driver = NanoVna(transport)
        val error = assertThrows(DeviceException::class.java) { driver.connect() }
        assertTrue(error.message!!.contains("NanoVNA compatível"))
        assertFalse(driver.capabilities.validated)
    }

    @Test
    fun serializedOperationsRunInOrder() {
        val transport = SimulatedTransport()
        val driver = NanoVna(transport)
        driver.connect()
        val threads = (1..4).map { index ->
            Thread {
                runCatching { driver.saveCalibration(index % 5) }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        val saves = transport.calls.filter { it.startsWith("save ") }
        assertEquals(4, saves.size)
    }

    @Test
    fun diagnosticCommandIsReadOnly() {
        val transport = SimulatedTransport()
        val driver = NanoVna(transport)
        driver.connect()
        assertNotNull(driver.diagnosticCommand("cal"))
        assertTrue(transport.calls.contains("cal"))
    }

    @Test
    fun transportErrorDuringCommandMarksDisconnected() {
        val transport = object : Transport {
            override var isOpen: Boolean = true
            override fun open() {}
            override fun close() { isOpen = false }
            override fun write(data: ByteArray) {
                if (String(data).startsWith("cal")) {
                    throw TransportException("Equipamento desconectado.")
                }
            }
            override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray =
                "Model: NanoVNA-H4\r\nch>".toByteArray()

            override fun resetInputBuffer() {}
        }
        val driver = NanoVna(transport)
        driver.connect()
        assertThrows(DeviceException::class.java) { driver.calReset() }
        assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(1_000_000, 2_000_000, 2))
        }
    }

    @Test
    fun connectsAndCalibratesNanoVnaFFirmware102FromRealReport() {
        val transport = NanoVnaFV102Transport()
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        val info = driver.connect()
        assertEquals("NanoVNA-F", info.model)
        assertEquals("1.0.2", info.firmware)
        val caps = driver.capabilities
        assertTrue(caps.supportsScan)
        assertTrue(caps.supportsSweepPoints)
        assertEquals(101, caps.maxPoints)
        assertEquals(2, caps.minPoints)
        driver.applySweepConfig(SweepConfig(136_000_000, 174_000_000, 101))
        driver.calReset()
        assertEquals("", driver.readCalStatus())
        transport.calls.clear()
        driver.calOpen()
        assertEquals("cal open", transport.calls.last())
        assertEquals("pause", transport.calls[transport.calls.size - 2])
        assertEquals("open", driver.readCalStatus())
        assertEquals("resume", transport.calls.last())
        driver.calShort()
        assertEquals("open short", driver.readCalStatus())
        driver.calLoad()
        assertEquals("load open short", driver.readCalStatus())
        driver.calDone()
        assertTrue(driver.readCalStatus().contains("cal'ed"))
        assertTrue(transport.calls.contains("pause"))
        assertTrue(transport.calls.contains("resume"))
        driver.disconnect()
    }

    @Test
    fun verifyScanOnNanoVnaFFirmware102PausesContinuousSweep() {
        val transport = NanoVnaFV102Transport(
            sweepStart = 136_000_000L,
            sweepStop = 174_000_000L,
            sweepPoints = 101,
            busySweep = true,
        )
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        driver.connect()
        val config = SweepConfig(136_000_000, 174_000_000, 101)
        driver.calReset()
        driver.calOpen()
        driver.calShort()
        driver.calLoad()
        driver.calDone()
        driver.calOn()
        assertTrue(driver.readCalStatus().contains("cal'ed"))
        transport.calls.clear()
        val points = driver.scan(config)
        assertEquals(101, points.size)
        assertEquals("pause", transport.calls.first())
        assertEquals("resume", transport.calls.last())
        assertFalse(transport.paused)
        assertTrue(transport.calls.any { it.startsWith("scan ") })
        driver.disconnect()
    }

    @Test
    fun verifyFallbackOnNanoVnaFFirmware102UsesFreshPointsSweep() {
        val transport = NanoVnaFV102Transport(
            sweepStart = 136_000_000L,
            sweepStop = 174_000_000L,
            sweepPoints = 101,
            busySweep = true,
            scanError = true,
        )
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        driver.connect()
        driver.readCalStatus()
        val points = driver.scan(SweepConfig(136_000_000, 174_000_000, 101))
        assertEquals(101, points.size)
        assertTrue(transport.calls.any { it.startsWith("sweep 136000001 174000000 101") })
        assertTrue(transport.calls.any { it.startsWith("sweep 136000000 174000000 101") })
        assertEquals("resume", transport.calls.last())
        driver.disconnect()
    }

    @Test
    fun scanTimeoutMessageHasNoDoublePunctuation() {
        val transport = NanoVnaFV102Transport(
            sweepStart = 136_000_000L,
            sweepStop = 174_000_000L,
            sweepPoints = 101,
            rejectScanSweep = true,
        )
        val driver = NanoVna(transport, fixedSweepWaitMs = 10L)
        driver.connect()
        driver.readCalStatus()
        val error = assertThrows(DeviceException::class.java) {
            driver.scan(SweepConfig(136_000_000, 174_000_000, 101))
        }
        val message = error.message ?: ""
        assertFalse(message.contains(".;"))
        assertTrue(message.endsWith("."))
        driver.disconnect()
    }

    private class NanoVnaFV102Transport(
        private var sweepStart: Long = 143000L,
        private var sweepStop: Long = 149000L,
        private var sweepPoints: Int = 301,
        private val busySweep: Boolean = false,
        private val scanError: Boolean = false,
        private val rejectScanSweep: Boolean = false,
    ) : Transport {
        private var open = false
        private var pending = ByteArray(0)
        private var lastFrequencies: List<Long> = emptyList()
        private val calFlags = linkedSetOf<String>()
        var paused = false
        val calls = mutableListOf<String>()

        override val isOpen: Boolean
            get() = open

        override fun open() {
            open = true
            pending = ByteArray(0)
        }

        override fun close() {
            open = false
        }

        override fun resetInputBuffer() {
            pending = ByteArray(0)
        }

        private fun frequencies(start: Long, stop: Long, points: Int): List<Long> {
            if (points <= 1) return listOf(start)
            return (0 until points).map { index ->
                start + ((stop - start) * index / (points - 1))
            }
        }

        override fun write(data: ByteArray) {
            if (!open) throw TransportException("Equipamento desconectado.")
            val command = String(data, Charsets.US_ASCII).trim()
            calls.add(command)
            val isScanOrSweep = command.startsWith("scan ") || command.startsWith("sweep ")
            if (rejectScanSweep && isScanOrSweep) {
                pending = ByteArray(0)
                return
            }
            if (busySweep && !paused && isScanOrSweep) {
                pending = ByteArray(0)
                return
            }
            if (scanError && command.startsWith("scan ")) {
                pending = "usage: scan\r\nch> ".toByteArray(Charsets.US_ASCII)
                return
            }
            val response = when {
                command == "info" -> "NanoVNA Shell"
                command == "version" ->
                    ":      NanoVNA-F 4.3\" HW2.3 HW3.1 Version:    Firmware 1.0.2 by BH5HNU " +
                        "Build time: May 22 2021 - 18:14:12 CST Project:    https://github.com/flyoob/NanoVNA-F"
                command == "help" ->
                    "Commands: scan scan_bin data frequencies freq sweep power offset bandwidth " +
                        "saveconfig clearconfig test touchcal touchtest pause resume cal save recall " +
                        "trace marker edelay capture vbat reset vbat_offset transform threshold help info version"
                command == "SN" -> "SN?"
                command == "sweep" -> "$sweepStart $sweepStop $sweepPoints"
                command.startsWith("sweep ") -> {
                    val parts = command.split(Regex("\\s+"))
                    if (parts.size >= 4) {
                        sweepStart = parts[1].toLong()
                        sweepStop = parts[2].toLong()
                        sweepPoints = parts[3].toInt()
                    }
                    ""
                }
                command.startsWith("scan ") -> {
                    val parts = command.split(Regex("\\s+"))
                    val start = parts[1].toLong()
                    val stop = parts[2].toLong()
                    val points = if (parts.size >= 4) parts[3].toInt() else 101
                    frequencies(start, stop, points).joinToString("\r\n") { frequency ->
                        val s11 = syntheticS11(frequency)
                        val s21 = syntheticS21(frequency)
                        String.format(
                            java.util.Locale.US,
                            "%d %.6f %.6f %.6f %.6f",
                            frequency, s11.re, s11.im, s21.re, s21.im,
                        )
                    }
                }
                command == "frequencies" -> {
                    lastFrequencies = frequencies(sweepStart, sweepStop, sweepPoints)
                    lastFrequencies.joinToString("\r\n")
                }
                command == "data 0" || command == "data 1" -> {
                    val values = lastFrequencies.ifEmpty {
                        frequencies(sweepStart, sweepStop, sweepPoints)
                    }
                    values.joinToString("\r\n") { frequency ->
                        val value = if (command == "data 0") {
                            syntheticS11(frequency)
                        } else {
                            syntheticS21(frequency)
                        }
                        String.format(java.util.Locale.US, "%.6f %.6f", value.re, value.im)
                    }
                }
                command == "pause" -> {
                    paused = true
                    ""
                }
                command == "resume" -> {
                    paused = false
                    ""
                }
                command == "cal" -> {
                    val order = listOf(
                        "load" to "load", "open" to "open", "short" to "short",
                        "thru" to "thru", "isoln" to "isoln", "es" to "Es",
                        "er" to "Er", "et" to "Et", "caled" to "cal'ed",
                    )
                    order.filter { it.first in calFlags }.joinToString(" ") { it.second }
                }
                command.startsWith("cal ") -> {
                    val sub = command.split(Regex("\\s+"))[1]
                    when (sub) {
                        "open", "short", "load", "thru", "isoln" -> calFlags.add(sub)
                        "done" -> {
                            if ("open" in calFlags && "short" in calFlags) {
                                calFlags.remove("open")
                                calFlags.remove("short")
                                calFlags.add("es")
                                calFlags.add("er")
                            }
                            if ("thru" in calFlags) {
                                calFlags.remove("thru")
                                calFlags.add("et")
                            }
                            calFlags.add("caled")
                        }
                        "reset" -> calFlags.clear()
                        "on" -> calFlags.add("caled")
                        "off" -> calFlags.remove("caled")
                    }
                    ""
                }
                command == "vbat" -> "4192 mV"
                else -> "Command not recognised."
            }
            pending = (response + "\r\nch> ").toByteArray(Charsets.US_ASCII)
        }

        override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray {
            if (!open) throw TransportException("Equipamento desconectado.")
            if (pending.isEmpty()) throw TransportTimeout("Tempo esgotado.")
            val result = pending
            pending = ByteArray(0)
            return result
        }
    }

    /**
     * Reproduz o console do NanoVNA-F original conforme o firmware flyoob:
     * info/version/SN respondem "Command not recognised.", help não imprime
     * nada, sweep imprime usage ao aplicar a faixa e os dados só ficam novos
     * depois que a varredura em segundo plano termina.
     */
    companion object {
        // Lista real resumida do firmware original: tem pause/resume/sweep,
        // mas não tem scan; help não é vazio.
        private const val NANO_VNA_F_HELP =
            "There are all commands\r\n" +
                "data: usage: data [array]\r\n" +
                "sweep: usage: sweep {start(Hz)} [stop] [points]\r\n" +
                "pause: usage: pause\r\n" +
                "resume: usage: resume\r\n" +
                "cal: usage: cal [load|open|short|thru|isoln|done|reset|on|off|in]\r\n" +
                "save: usage: save {id}\r\n" +
                "recall: usage: recall {id}\r\n"
    }

    private class NanoVnaFTransport(
        override val fallbackModel: String = "NanoVNA-F Virtual COMPort",
    ) : Transport, DeviceIdentityHint {
        var open = false
        private var pending = ByteArray(0)
        private var sweepStart = 50_000L
        private var sweepStop = 1_000_000_000L
        private var measuredStart = sweepStart
        private var measuredStop = sweepStop
        private var pendingStart = sweepStart
        private var pendingStop = sweepStop
        private var sweepStartedAtNanos = 0L
        private val calFlags = linkedSetOf<String>()
        var lastCalFresh: Boolean? = null
        val calls = mutableListOf<String>()

        override val isOpen: Boolean
            get() = open

        override fun open() {
            open = true
            pending = ByteArray(0)
        }

        override fun close() {
            open = false
        }

        override fun resetInputBuffer() {
            pending = ByteArray(0)
        }

        override fun write(data: ByteArray) {
            if (!open) throw TransportException("Equipamento desconectado.")
            val command = String(data, Charsets.US_ASCII).trim()
            calls.add(command)
            val response = when {
                command == "info" || command == "version" || command == "SN" ->
                    "Command not recognised."
                command == "help" -> NANO_VNA_F_HELP
                command == "sweep" -> "$sweepStart $sweepStop 101"
                command.startsWith("sweep ") -> {
                    val parts = command.split(Regex("\\s+"))
                    if (parts.size >= 3) {
                        sweepStart = parts[1].toLong()
                        sweepStop = parts[2].toLong()
                        pendingStart = sweepStart
                        pendingStop = sweepStop
                        sweepStartedAtNanos = System.nanoTime()
                    }
                    "usage: sweep {start(Hz)} [stop(Hz)]\r\n\tsweep {start|stop|center|span|cw} {freq(Hz)}"
                }
                command == "pause" -> ""
                command == "resume" -> {
                    pendingStart = sweepStart
                    pendingStop = sweepStop
                    sweepStartedAtNanos = System.nanoTime()
                    ""
                }
                command == "frequencies" -> frequencies(sweepStart, sweepStop).joinToString("\r\n")
                command == "data 0" -> {
                    val (start, stop) = freshMeasuredRange()
                    frequencies(start, stop).joinToString("\r\n") { frequency ->
                        val s11 = syntheticS11(frequency)
                        String.format(java.util.Locale.US, "%.6f %.6f", s11.re, s11.im)
                    }
                }
                command == "data 1" -> {
                    val (start, stop) = freshMeasuredRange()
                    frequencies(start, stop).joinToString("\r\n") { frequency ->
                        val s21 = syntheticS21(frequency)
                        String.format(java.util.Locale.US, "%.6f %.6f", s21.re, s21.im)
                    }
                }
                command == "cal" -> calStatusText()
                command.startsWith("cal ") -> calCommand(command)
                command.startsWith("save ") || command.startsWith("recall ") -> ""
                else -> "Command not recognised."
            }
            // O NanoVNA-F original ecoa o comando digitado antes de responder.
            pending = (command + "\r\n" + response + "\r\nch> ").toByteArray(Charsets.US_ASCII)
        }

        override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray {
            if (!open) throw TransportException("Equipamento desconectado.")
            if (pending.isEmpty()) throw TransportTimeout("Tempo esgotado.")
            val result = pending
            pending = ByteArray(0)
            return result
        }

        private fun freshMeasuredRange(): Pair<Long, Long> {
            if (System.nanoTime() - sweepStartedAtNanos >= 5_000_000L) {
                measuredStart = pendingStart
                measuredStop = pendingStop
            }
            return measuredStart to measuredStop
        }

        private fun calCommand(command: String): String {
            val sub = command.split(Regex("\\s+")).getOrNull(1) ?: return ""
            when (sub) {
                "open", "short", "load", "thru", "isoln" -> {
                    freshMeasuredRange()
                    lastCalFresh = System.nanoTime() - sweepStartedAtNanos >= 5_000_000L
                    calFlags.add(sub)
                }
                "done" -> {
                    if ("open" in calFlags && "short" in calFlags) {
                        calFlags.remove("open")
                        calFlags.remove("short")
                        calFlags.add("es")
                        calFlags.add("er")
                    }
                    if ("thru" in calFlags) {
                        calFlags.remove("thru")
                        calFlags.add("et")
                    }
                    calFlags.add("caled")
                }
                "reset" -> calFlags.clear()
                "on" -> calFlags.add("caled")
                "off" -> calFlags.remove("caled")
            }
            return ""
        }

        private fun calStatusText(): String {
            val order = listOf(
                "load" to "load", "open" to "open", "short" to "short",
                "thru" to "thru", "isoln" to "isoln", "es" to "Es", "er" to "Er",
                "et" to "Et", "caled" to "cal'ed",
            )
            return order.filter { it.first in calFlags }.joinToString(" ") { it.second }
        }

        private fun frequencies(start: Long, stop: Long): List<Long> =
            (0 until 101).map { start + ((stop - start) * it) / 100 }
    }

    private class ScriptedTransport(
        val responses: MutableList<Pair<String, String>>,
    ) : Transport {
        private var open = false
        private var pending = ByteArray(0)
        override val isOpen: Boolean
            get() = open

        override fun open() {
            open = true
            pending = "ch>".toByteArray()
        }

        override fun close() {
            open = false
        }

        override fun write(data: ByteArray) {
            if (!open) throw TransportException("Equipamento desconectado.")
            val command = String(data).trim()
            val index = responses.indexOfFirst { it.first == command }
            val response = if (index >= 0) responses.removeAt(index).second else ""
            pending = (response + "\r\nch>").toByteArray(Charsets.US_ASCII)
        }

        override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray {
            if (pending.isEmpty()) throw TransportTimeout("Tempo esgotado aguardando resposta simulada.")
            val result = pending
            pending = ByteArray(0)
            return result
        }

        override fun resetInputBuffer() {
            pending = ByteArray(0)
        }
    }
}
