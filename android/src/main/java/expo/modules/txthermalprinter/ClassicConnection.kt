package expo.modules.txthermalprinter

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.util.UUID

private val SERIAL_PORT_PROFILE: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
private const val CONNECT_ATTEMPT_TIMEOUT_MS = 6000L
private const val WRITE_TIMEOUT_MS = 15000L

@SuppressLint("MissingPermission")
class ClassicConnection(
  private val adapter: BluetoothAdapter,
  private val device: BluetoothDevice
) : PrinterConnection {
  @Volatile
  private var socket: BluetoothSocket? = null

  override val address: String = device.address

  private val socketFactories: List<() -> BluetoothSocket> = listOf(
    { device.createRfcommSocketToServiceRecord(SERIAL_PORT_PROFILE) },
    { device.createInsecureRfcommSocketToServiceRecord(SERIAL_PORT_PROFILE) }
  )

  override suspend fun open() {
    runCatching { adapter.cancelDiscovery() }
    var lastError: Throwable? = null
    for (createSocket in socketFactories) {
      val candidate = try {
        createSocket()
      } catch (error: IOException) {
        lastError = error
        continue
      }
      try {
        withBlockingDeadline(CONNECT_ATTEMPT_TIMEOUT_MS, abort = { candidate.close() }) { candidate.connect() }
        socket = candidate
        return
      } catch (error: DeadlineExceeded) {
        runCatching { candidate.close() }
        lastError = PrinterErrors.connectTimeout()
      } catch (error: IOException) {
        runCatching { candidate.close() }
        lastError = error
      }
    }
    throw lastError as? PrinterException ?: PrinterErrors.connect(lastError)
  }

  override suspend fun write(bytes: ByteArray) {
    val active = socket ?: throw PrinterErrors.notConnected()
    try {
      withBlockingDeadline(WRITE_TIMEOUT_MS, abort = { active.close() }) {
        active.outputStream.write(bytes)
        active.outputStream.flush()
      }
    } catch (error: DeadlineExceeded) {
      throw PrinterErrors.writeTimeout()
    } catch (error: IOException) {
      throw PrinterErrors.notConnected(error)
    }
  }

  override fun close() {
    runCatching { socket?.close() }
    socket = null
  }
}
