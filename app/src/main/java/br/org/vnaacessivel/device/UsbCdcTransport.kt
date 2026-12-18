package br.org.vnaacessivel.device

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Descoberta de NanoVNAs por USB OTG. Aceita qualquer equipamento serial CDC ACM,
 * não apenas o VID/PID do NanoVNA-H4, e prioriza nomes que contenham "NanoVNA".
 */
object NanoVnaUsb {
    const val VENDOR_ID = 0x0483
    const val PRODUCT_ID = 0x5740

    private val KNOWN_IDS = setOf(
        VENDOR_ID to PRODUCT_ID, // Virtual COM Port STM32 (NanoVNA-H, H4, V2 e clones)
        0x1D50 to 0x6017, // identificação alternativa usada por alguns clones/adaptações
    )

    fun findDevices(manager: UsbManager): List<UsbDevice> =
        manager.deviceList.values
            .filter { isSupported(it) }
            .sortedByDescending { hasNanoVnaName(it) }

    fun isSupported(device: UsbDevice): Boolean {
        if ((device.vendorId to device.productId) in KNOWN_IDS) return true
        return hasCdcAcmInterface(device)
    }

    private fun hasCdcAcmInterface(device: UsbDevice): Boolean {
        for (index in 0 until device.interfaceCount) {
            val intf = try {
                device.getInterface(index)
            } catch (_: Exception) {
                continue
            }
            val isCdc = intf.interfaceClass == UsbConstants.USB_CLASS_COMM ||
                intf.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA
            if (!isCdc) continue
            var bulkIn = false
            var bulkOut = false
            for (epIndex in 0 until intf.endpointCount) {
                val endpoint = intf.getEndpoint(epIndex)
                if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (endpoint.direction == UsbConstants.USB_DIR_IN) bulkIn = true
                if (endpoint.direction == UsbConstants.USB_DIR_OUT) bulkOut = true
            }
            if (bulkIn && bulkOut) return true
        }
        return false
    }

    private fun hasNanoVnaName(device: UsbDevice): Boolean {
        val text = listOfNotNull(
            runCatching { device.productName }.getOrNull(),
            runCatching { device.manufacturerName }.getOrNull(),
        ).joinToString(" ").lowercase()
        return "nanovna" in text || "s-a-a" in text || "vna" in text
    }

    fun describe(device: UsbDevice): String {
        val product = runCatching { device.productName }.getOrNull()?.trim().orEmpty()
        val prefix = if (product.isNotEmpty()) "$product - " else ""
        return "${prefix}${device.deviceName} (VID ${device.vendorId.toString(16)} PID " +
            "${device.productId.toString(16)})"
    }
}

/**
 * Transporte serial sobre USB OTG para dispositivos CDC ACM (NanoVNA e compatíveis).
 * Toda a chamada é bloqueante e deve rodar fora da thread principal.
 */
class UsbCdcTransport(
    private val context: Context,
    val device: UsbDevice,
) : Transport, DeviceIdentityHint {

    override val fallbackModel: String?
        get() {
            val product = runCatching { device.productName }.getOrNull()?.trim().orEmpty()
            val manufacturer = runCatching { device.manufacturerName }.getOrNull()?.trim().orEmpty()
            val generic = listOf("virtual com port", "usb serial", "chibios")
            if (product.isNotEmpty() && generic.none { product.contains(it, ignoreCase = true) }) {
                return product
            }
            if (manufacturer.isNotEmpty() && !manufacturer.equals("stmicroelectronics", ignoreCase = true)) {
                return manufacturer
            }
            return product.ifEmpty { null }
        }

    private var connection: UsbDeviceConnection? = null
    private var endpointIn: UsbEndpoint? = null
    private var endpointOut: UsbEndpoint? = null
    private var claimedInterfaces: List<UsbInterface> = emptyList()
    private var readBuffer = ByteArray(0)
    private var opened = false

    override val isOpen: Boolean
        get() = opened && connection != null

    override fun open() {
        if (opened) return
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!manager.hasPermission(device)) {
            throw TransportException("Permissão de acesso ao USB não concedida.")
        }
        val conn = manager.openDevice(device)
            ?: throw TransportException("Não foi possível abrir o dispositivo USB.")
        var commInterface: UsbInterface? = null
        var dataInterface: UsbInterface? = null
        var bulkIn: UsbEndpoint? = null
        var bulkOut: UsbEndpoint? = null
        for (index in 0 until device.interfaceCount) {
            val intf = device.getInterface(index)
            var inEndpoint: UsbEndpoint? = null
            var outEndpoint: UsbEndpoint? = null
            for (epIndex in 0 until intf.endpointCount) {
                val endpoint = intf.getEndpoint(epIndex)
                if (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (endpoint.direction == UsbConstants.USB_DIR_IN) {
                        inEndpoint = endpoint
                    } else {
                        outEndpoint = endpoint
                    }
                }
            }
            if (intf.interfaceClass == UsbConstants.USB_CLASS_COMM) {
                commInterface = intf
            }
            if (inEndpoint != null && outEndpoint != null && dataInterface == null) {
                dataInterface = intf
                bulkIn = inEndpoint
                bulkOut = outEndpoint
            }
        }
        if (dataInterface == null || bulkIn == null || bulkOut == null) {
            conn.close()
            throw TransportException(
                "O dispositivo USB não tem uma interface serial CDC compatível."
            )
        }
        val toClaim = mutableListOf<UsbInterface>()
        if (commInterface != null && commInterface.id != dataInterface.id) {
            toClaim.add(commInterface)
        }
        toClaim.add(dataInterface)
        for (intf in toClaim) {
            if (!conn.claimInterface(intf, true)) {
                toClaim.forEach { claimed ->
                    try {
                        conn.releaseInterface(claimed)
                    } catch (_: Exception) {
                    }
                }
                conn.close()
                throw TransportException("Não foi possível reservar a interface serial USB.")
            }
        }
        val controlInterfaceId = commInterface?.id ?: 0
        configureLineCoding(conn, controlInterfaceId)
        connection = conn
        endpointIn = bulkIn
        endpointOut = bulkOut
        claimedInterfaces = toClaim
        readBuffer = ByteArray(0)
        opened = true
    }

    private fun configureLineCoding(conn: UsbDeviceConnection, interfaceId: Int) {
        // 115200 baud, 1 stop bit, sem paridade, 8 bits de dados.
        val lineCoding = byteArrayOf(
            0x00, 0xC2.toByte(), 0x01, 0x00,
            0x00,
            0x00,
            0x08,
        )
        try {
            conn.controlTransfer(
                0x21,
                0x20,
                0,
                interfaceId,
                lineCoding,
                lineCoding.size,
                1000,
            )
            conn.controlTransfer(0x21, 0x22, 0x03, interfaceId, null, 0, 1000)
        } catch (_: Exception) {
            // Alguns dispositivos CDC não aceitam a configuração de linha; a
            // comunicação em massa ainda pode funcionar.
        }
    }

    override fun close() {
        opened = false
        readBuffer = ByteArray(0)
        val conn = connection ?: return
        for (intf in claimedInterfaces) {
            try {
                conn.releaseInterface(intf)
            } catch (_: Exception) {
            }
        }
        try {
            conn.close()
        } catch (_: Exception) {
        }
        connection = null
        endpointIn = null
        endpointOut = null
        claimedInterfaces = emptyList()
    }

    override fun write(data: ByteArray) {
        val conn = connection
        val endpoint = endpointOut
        if (!opened || conn == null || endpoint == null) {
            throw TransportException("A porta serial USB não está aberta.")
        }
        var offset = 0
        while (offset < data.size) {
            val chunk = data.copyOfRange(offset, min(offset + MAX_PACKET, data.size))
            val sent = try {
                conn.bulkTransfer(endpoint, chunk, chunk.size, WRITE_TIMEOUT_MS)
            } catch (exc: Exception) {
                throw TransportException("Falha ao escrever na porta serial USB: ${exc.message}")
            }
            if (sent < 0) {
                throw TransportException("Falha ao escrever na porta serial USB.")
            }
            offset += if (sent == 0) chunk.size else sent
        }
    }

    override fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray {
        val conn = connection
        val endpoint = endpointIn
        if (!opened || conn == null || endpoint == null) {
            throw TransportException("A porta serial USB não está aberta.")
        }
        val deadline = System.nanoTime() + (timeoutSeconds * 1_000_000_000.0).toLong()
        val chunk = ByteArray(MAX_PACKET)
        while (true) {
            val found = findMarker(readBuffer, marker)
            if (found >= 0) {
                val end = found + marker.size
                val result = readBuffer.copyOfRange(0, end)
                readBuffer = readBuffer.copyOfRange(end, readBuffer.size)
                return result
            }
            val remainingMs = ((deadline - System.nanoTime()) / 1_000_000L)
            if (remainingMs <= 0) break
            val waitMs = min(remainingMs, POLL_TIMEOUT_MS.toLong()).toInt().coerceAtLeast(1)
            val received = try {
                conn.bulkTransfer(endpoint, chunk, chunk.size, waitMs)
            } catch (exc: Exception) {
                throw TransportException("Falha ao ler da porta serial USB: ${exc.message}")
            }
            if (received > 0) {
                val output = ByteArrayOutputStream()
                output.write(readBuffer)
                output.write(chunk, 0, received)
                readBuffer = output.toByteArray()
            }
        }
        throw TransportTimeout("Tempo esgotado aguardando resposta do equipamento.")
    }

    override fun readExact(count: Int, timeoutSeconds: Double): ByteArray {
        val conn = connection
        val endpoint = endpointIn
        if (!opened || conn == null || endpoint == null) {
            throw TransportException("A porta serial USB não está aberta.")
        }
        if (count <= 0) return ByteArray(0)
        val deadline = System.nanoTime() + (timeoutSeconds * 1_000_000_000.0).toLong()
        val output = ByteArrayOutputStream()
        if (readBuffer.isNotEmpty()) {
            val take = min(count, readBuffer.size)
            output.write(readBuffer, 0, take)
            readBuffer = if (take == readBuffer.size) {
                ByteArray(0)
            } else {
                readBuffer.copyOfRange(take, readBuffer.size)
            }
        }
        val chunk = ByteArray(MAX_PACKET)
        while (output.size() < count) {
            val remainingMs = ((deadline - System.nanoTime()) / 1_000_000L)
            if (remainingMs <= 0) break
            val waitMs = min(remainingMs, POLL_TIMEOUT_MS.toLong()).toInt().coerceAtLeast(1)
            val received = try {
                conn.bulkTransfer(endpoint, chunk, chunk.size, waitMs)
            } catch (exc: Exception) {
                throw TransportException("Falha ao ler da porta serial USB: ${exc.message}")
            }
            if (received > 0) {
                val need = count - output.size()
                val take = min(need, received)
                output.write(chunk, 0, take)
                if (received > take) {
                    val leftover = chunk.copyOfRange(take, received)
                    readBuffer = leftover + readBuffer
                }
            }
        }
        if (output.size() < count) {
            throw TransportTimeout("Tempo esgotado aguardando resposta do equipamento.")
        }
        return output.toByteArray()
    }

    override fun resetInputBuffer() {
        readBuffer = ByteArray(0)
        val conn = connection
        val endpoint = endpointIn
        if (!opened || conn == null || endpoint == null) return
        val chunk = ByteArray(MAX_PACKET)
        try {
            var loops = 0
            while (loops < 16) {
                val received = conn.bulkTransfer(endpoint, chunk, chunk.size, 1)
                if (received <= 0) break
                loops++
            }
        } catch (_: Exception) {
        }
    }

    private fun findMarker(data: ByteArray, marker: ByteArray): Int {
        if (marker.isEmpty() || data.size < marker.size) return -1
        outer@ for (index in 0..data.size - marker.size) {
            for (offset in marker.indices) {
                if (data[index + offset] != marker[offset]) continue@outer
            }
            return index
        }
        return -1
    }

    companion object {
        private const val MAX_PACKET = 4096
        private const val POLL_TIMEOUT_MS = 50
        private const val WRITE_TIMEOUT_MS = 2000
    }
}
