package expo.modules.txthermalprinter

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private const val CONNECT_TIMEOUT_MS = 10000L
private const val MTU_TIMEOUT_MS = 3000L
private const val SERVICES_TIMEOUT_MS = 8000L
private const val WRITE_TIMEOUT_MS = 5000L
private const val REQUESTED_MTU = 512
private const val ATT_HEADER_BYTES = 3
private const val DEFAULT_CHUNK_BYTES = 20

private data class WriteChannel(val service: UUID, val characteristic: UUID)

private val KNOWN_WRITE_CHANNELS = listOf(
  WriteChannel(
    UUID.fromString("000018F0-0000-1000-8000-00805F9B34FB"),
    UUID.fromString("00002AF1-0000-1000-8000-00805F9B34FB")
  ),
  WriteChannel(
    UUID.fromString("E7810A71-73AE-499D-8C15-FAA9AEF0C3F2"),
    UUID.fromString("BEF8D6C9-9C21-4C9E-B632-BD58C1009F9F")
  ),
  WriteChannel(
    UUID.fromString("49535343-FE7D-4AE5-8FA9-9FAFD205E455"),
    UUID.fromString("49535343-8841-43F4-A8D4-ECBE34729BB3")
  )
)

private const val WRITABLE_PROPERTIES =
  BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE

@SuppressLint("MissingPermission")
class BleConnection(
  private val context: Context,
  private val device: BluetoothDevice,
  private val onDropped: (BleConnection) -> Unit
) : PrinterConnection {
  @Volatile
  private var gatt: BluetoothGatt? = null

  @Volatile
  private var characteristic: BluetoothGattCharacteristic? = null

  @Volatile
  private var chunkSize = DEFAULT_CHUNK_BYTES

  @Volatile
  private var connected = CompletableDeferred<Unit>()

  @Volatile
  private var mtuChanged = CompletableDeferred<Unit>()

  @Volatile
  private var servicesDiscovered = CompletableDeferred<Unit>()

  @Volatile
  private var pendingWrite: CompletableDeferred<Unit>? = null

  @Volatile
  private var isClosedByUs = false

  override val address: String = device.address

  private val callback = object : BluetoothGattCallback() {
    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
      if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
        connected.complete(Unit)
        return
      }
      if (newState == BluetoothProfile.STATE_DISCONNECTED) {
        handleDisconnected()
      }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
      if (status == BluetoothGatt.GATT_SUCCESS) {
        chunkSize = (mtu - ATT_HEADER_BYTES).coerceAtLeast(DEFAULT_CHUNK_BYTES)
      }
      mtuChanged.complete(Unit)
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
      if (status == BluetoothGatt.GATT_SUCCESS) {
        servicesDiscovered.complete(Unit)
      } else {
        servicesDiscovered.completeExceptionally(PrinterErrors.connect(null))
      }
    }

    override fun onCharacteristicWrite(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      status: Int
    ) {
      val write = pendingWrite ?: return
      if (status == BluetoothGatt.GATT_SUCCESS) {
        write.complete(Unit)
      } else {
        write.completeExceptionally(PrinterErrors.write(null))
      }
    }
  }

  override suspend fun open() {
    isClosedByUs = false
    connected = CompletableDeferred()
    mtuChanged = CompletableDeferred()
    servicesDiscovered = CompletableDeferred()

    val newGatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
      ?: throw PrinterErrors.connect(null)
    gatt = newGatt

    try {
      withTimeout(CONNECT_TIMEOUT_MS) { connected.await() }
      if (newGatt.requestMtu(REQUESTED_MTU)) {
        withTimeoutOrNull(MTU_TIMEOUT_MS) { mtuChanged.await() }
      }
      if (!newGatt.discoverServices()) throw PrinterErrors.connect(null)
      withTimeout(SERVICES_TIMEOUT_MS) { servicesDiscovered.await() }
    } catch (error: TimeoutCancellationException) {
      close()
      throw PrinterErrors.connectTimeout()
    } catch (error: Throwable) {
      close()
      throw error as? PrinterException ?: PrinterErrors.connect(error)
    }

    characteristic = findWriteCharacteristic(newGatt) ?: run {
      close()
      throw PrinterErrors.noWriteCharacteristic()
    }
  }

  override suspend fun write(bytes: ByteArray) {
    val activeGatt = gatt ?: throw PrinterErrors.notConnected()
    val target = characteristic ?: throw PrinterErrors.notConnected()
    val writeType =
      if (target.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
      } else {
        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
      }

    var offset = 0
    while (offset < bytes.size) {
      val end = minOf(offset + chunkSize, bytes.size)
      writeChunk(activeGatt, target, bytes.copyOfRange(offset, end), writeType)
      offset = end
    }
  }

  override fun close() {
    isClosedByUs = true
    pendingWrite?.completeExceptionally(PrinterErrors.notConnected())
    pendingWrite = null
    gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
    gatt = null
    characteristic = null
  }

  private suspend fun writeChunk(
    activeGatt: BluetoothGatt,
    target: BluetoothGattCharacteristic,
    chunk: ByteArray,
    writeType: Int
  ) {
    val write = CompletableDeferred<Unit>()
    pendingWrite = write

    val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      activeGatt.writeCharacteristic(target, chunk, writeType) == BluetoothStatusCodes.SUCCESS
    } else {
      writeCharacteristicLegacy(activeGatt, target, chunk, writeType)
    }

    if (!accepted) {
      pendingWrite = null
      throw PrinterErrors.write(null)
    }

    try {
      withTimeout(WRITE_TIMEOUT_MS) { write.await() }
    } catch (error: TimeoutCancellationException) {
      throw PrinterErrors.write(error)
    } finally {
      pendingWrite = null
    }
  }

  @Suppress("DEPRECATION")
  private fun writeCharacteristicLegacy(
    activeGatt: BluetoothGatt,
    target: BluetoothGattCharacteristic,
    chunk: ByteArray,
    writeType: Int
  ): Boolean {
    target.writeType = writeType
    target.value = chunk
    return activeGatt.writeCharacteristic(target)
  }

  private fun findWriteCharacteristic(activeGatt: BluetoothGatt): BluetoothGattCharacteristic? {
    KNOWN_WRITE_CHANNELS.forEach { channel ->
      val known = activeGatt.getService(channel.service)?.getCharacteristic(channel.characteristic)
      if (known != null && known.properties and WRITABLE_PROPERTIES != 0) return known
    }
    return activeGatt.services
      .flatMap { it.characteristics }
      .firstOrNull { it.properties and WRITABLE_PROPERTIES != 0 }
  }

  private fun handleDisconnected() {
    connected.completeExceptionally(PrinterErrors.connect(null))
    servicesDiscovered.completeExceptionally(PrinterErrors.connect(null))
    pendingWrite?.completeExceptionally(PrinterErrors.notConnected())
    val wasReady = characteristic != null
    if (isClosedByUs) return
    gatt?.let { runCatching { it.close() } }
    gatt = null
    characteristic = null
    if (wasReady) onDropped(this)
  }
}
