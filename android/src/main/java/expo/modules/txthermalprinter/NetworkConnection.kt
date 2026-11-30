package expo.modules.txthermalprinter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

private const val CONNECT_TIMEOUT_MS = 5000
private const val READ_TIMEOUT_MS = 10000
private const val WRITE_TIMEOUT_MS = 15000L

class NetworkConnection(
  private val host: String,
  private val port: Int
) : PrinterConnection {
  @Volatile
  private var socket: Socket? = null

  override val address: String = host

  override suspend fun open(): Unit = withContext(Dispatchers.IO) {
    val candidate = Socket()
    try {
      candidate.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
      candidate.soTimeout = READ_TIMEOUT_MS
      candidate.tcpNoDelay = true
      socket = candidate
    } catch (error: SocketTimeoutException) {
      runCatching { candidate.close() }
      throw PrinterErrors.connectTimeout()
    } catch (error: IOException) {
      runCatching { candidate.close() }
      throw PrinterErrors.connect(error)
    }
  }

  override suspend fun write(bytes: ByteArray) {
    val active = socket ?: throw PrinterErrors.notConnected()
    try {
      withBlockingDeadline(WRITE_TIMEOUT_MS, abort = { active.close() }) {
        active.getOutputStream().write(bytes)
        active.getOutputStream().flush()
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
