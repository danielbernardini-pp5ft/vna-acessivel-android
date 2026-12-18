package br.org.vnaacessivel.device

import br.org.vnaacessivel.domain.DeviceCapabilities
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SweepPoint
import java.util.concurrent.atomic.AtomicBoolean

open class VnaException(message: String, cause: Throwable? = null) : Exception(message, cause)

open class TransportException(message: String, cause: Throwable? = null) : VnaException(message, cause)

class TransportTimeout(message: String) : TransportException(message)

open class DeviceException(message: String, cause: Throwable? = null) : VnaException(message, cause)

class OperationCancelledException(message: String) : DeviceException(message)

interface Transport {
    val isOpen: Boolean
    fun open()
    fun close()
    fun write(data: ByteArray)
    fun readUntil(marker: ByteArray, timeoutSeconds: Double): ByteArray
    /** Lê exatamente [count] bytes; usado em respostas binárias como `sd_read`. */
    fun readExact(count: Int, timeoutSeconds: Double): ByteArray {
        throw TransportException("Leitura binária não suportada por este transporte.")
    }
    fun resetInputBuffer()
}

interface Device {
    fun connect(): DeviceInfo
    fun disconnect()
    val capabilities: DeviceCapabilities
    val info: DeviceInfo
    fun scan(
        config: SweepConfig,
        progress: ((String) -> Unit)? = null,
        cancel: AtomicBoolean? = null,
    ): List<SweepPoint>
}

interface CapabilitiesHint {
    val capabilitiesHint: DeviceCapabilities
}

/** Nome do equipamento informado pelo descritor USB, usado se o firmware não informar o modelo. */
interface DeviceIdentityHint {
    val fallbackModel: String?
}
