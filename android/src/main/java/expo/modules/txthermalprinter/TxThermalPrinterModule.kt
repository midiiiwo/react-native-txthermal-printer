package expo.modules.txthermalprinter

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val EVENT_PRINTER_FOUND = "onPrinterFound"
private const val EVENT_SCAN_FINISHED = "onScanFinished"
private const val EVENT_CONNECTION_CHANGED = "onConnectionChanged"
private val LINK_BREAKING_ERRORS = setOf("ERR_NOT_CONNECTED", "ERR_WRITE_TIMEOUT")

class TxThermalPrinterModule : Module() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val connectionLock = Mutex()

  @Volatile
  private var connection: PrinterConnection? = null

  @Volatile
  private var connectionState = ConnectionStates.DISCONNECTED

  @Volatile
  private var connectionAddress: String? = null

  private var scanner: BluetoothScanner? = null

  private val context: Context
    get() = appContext.reactContext ?: throw Exceptions.ReactContextLost()

  private val bluetoothAdapter: BluetoothAdapter?
    get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

  override fun definition() = ModuleDefinition {
    Name("TxThermalPrinter")

    Events(EVENT_PRINTER_FOUND, EVENT_SCAN_FINISHED, EVENT_CONNECTION_CHANGED)

    AsyncFunction("getBluetoothState") {
      val adapter = bluetoothAdapter
      when {
        adapter == null -> "unsupported"
        !hasBluetoothPermissions() -> "unauthorized"
        adapter.isEnabled -> "on"
        else -> "off"
      }
    }

    AsyncFunction("startBluetoothScan") Coroutine { timeoutMs: Int ->
      val adapter = requireBluetooth()
      scanner?.stop(notify = false)
      val next = BluetoothScanner(
        context = context,
        adapter = adapter,
        connectedAddress = { connectionAddress.takeIf { connectionState == ConnectionStates.CONNECTED } },
        onFound = { sendEvent(EVENT_PRINTER_FOUND, it.toMap()) },
        onFinished = { error -> sendEvent(EVENT_SCAN_FINISHED, mapOf("error" to error)) }
      )
      scanner = next
      try {
        next.start(timeoutMs.toLong())
      } catch (error: SecurityException) {
        if (scanner === next) scanner = null
        throw PrinterErrors.permission(error)
      }
    }

    Function("stopBluetoothScan") {
      scanner?.stop()
      scanner = null
    }

    AsyncFunction("scanNetwork") Coroutine { port: Int, timeoutMs: Int ->
      NetworkScanner.scan(port, timeoutMs, connectionAddress).map { it.toMap() }
    }

    AsyncFunction("scanUsb") {
      UsbPrinters.scan(
        context,
        connectionAddress.takeIf { connectionState == ConnectionStates.CONNECTED }
      ).map { it.toMap() }
    }

    AsyncFunction("connect") Coroutine { target: PrinterTarget ->
      connectionLock.withLock { openConnection(target) }
    }

    AsyncFunction("write") Coroutine { bytes: ByteArray ->
      connectionLock.withLock { writeToConnection(bytes) }
    }

    AsyncFunction("disconnect") Coroutine { ->
      connectionLock.withLock { closeConnection(null) }
    }

    AsyncFunction("loadGrayscaleImage") Coroutine { uri: String, maxWidth: Int, maxHeight: Int ->
      GrayscaleImageLoader.load(context, uri, maxWidth, maxHeight)
    }

    Function("getConnectionState") {
      mapOf("state" to connectionState, "address" to connectionAddress)
    }

    OnDestroy {
      scanner?.stop()
      scanner = null
      connection?.close()
      connection = null
      scope.cancel()
    }
  }

  private fun stopScanBeforeConnecting() {
    scanner?.stop()
    scanner = null
  }

  private suspend fun openConnection(target: PrinterTarget) {
    stopScanBeforeConnecting()
    closeConnection(null)
    val candidate = createConnection(target)
    updateState(ConnectionStates.CONNECTING, candidate.address)
    try {
      candidate.open()
    } catch (error: Throwable) {
      candidate.close()
      val mapped = when (error) {
        is PrinterException -> error
        is SecurityException -> PrinterErrors.permission(error)
        else -> PrinterErrors.connect(error)
      }
      updateState(ConnectionStates.DISCONNECTED, null, mapped.message)
      throw mapped
    }
    connection = candidate
    updateState(ConnectionStates.CONNECTED, candidate.address)
  }

  private suspend fun writeToConnection(bytes: ByteArray) {
    val active = connection ?: throw PrinterErrors.notConnected()
    try {
      active.write(bytes)
    } catch (error: Throwable) {
      val mapped = error as? PrinterException ?: PrinterErrors.write(error)
      if (mapped.code in LINK_BREAKING_ERRORS) closeConnection(mapped.message)
      throw mapped
    }
  }

  private fun closeConnection(error: String?) {
    val active = connection
    connection = null
    active?.close()
    if (connectionState != ConnectionStates.DISCONNECTED) {
      updateState(ConnectionStates.DISCONNECTED, null, error)
    }
  }

  private fun createConnection(target: PrinterTarget): PrinterConnection {
    if (target.address.isBlank()) throw PrinterErrors.invalidTarget("Printer address is missing")
    return when (target.transport) {
      Transport.NETWORK -> NetworkConnection(
        host = target.address,
        port = target.port ?: throw PrinterErrors.invalidTarget("Network printer port is missing")
      )
      Transport.CLASSIC -> classicWithBleFallback(remoteDevice(target.address))
      Transport.BLE -> bleConnection(remoteDevice(target.address))
      Transport.USB -> UsbConnection(context, target.address) { dropped -> dropWhenActive(dropped) }
      else -> throw PrinterErrors.invalidTarget("Unknown transport ${target.transport}")
    }
  }

  private fun classicWithBleFallback(device: BluetoothDevice): PrinterConnection {
    val deviceType = runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
    return when (deviceType) {
      BluetoothDevice.DEVICE_TYPE_LE -> bleConnection(device)
      BluetoothDevice.DEVICE_TYPE_CLASSIC -> ClassicConnection(requireBluetooth(), device)
      else -> FallbackConnection(ClassicConnection(requireBluetooth(), device), bleConnection(device))
    }
  }

  private fun bleConnection(device: BluetoothDevice): PrinterConnection =
    BleConnection(context, device) { dropped -> dropWhenActive(dropped) }

  private fun dropWhenActive(dropped: PrinterConnection) {
    scope.launch {
      connectionLock.withLock {
        val active = connection
        val isActive = active === dropped || (active as? FallbackConnection)?.wraps(dropped) == true
        if (isActive) closeConnection("Printer disconnected")
      }
    }
  }

  private fun remoteDevice(address: String) = try {
    requireBluetooth().getRemoteDevice(address)
  } catch (error: IllegalArgumentException) {
    throw PrinterErrors.notFound(address)
  }

  private fun requireBluetooth(): BluetoothAdapter {
    val adapter = bluetoothAdapter ?: throw PrinterErrors.unsupported()
    if (!hasBluetoothPermissions()) throw PrinterErrors.permission()
    if (!adapter.isEnabled) throw PrinterErrors.bluetoothOff()
    return adapter
  }

  private fun hasBluetoothPermissions(): Boolean {
    val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
      listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    return required.all {
      ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
  }

  private fun updateState(state: String, address: String?, error: String? = null) {
    connectionState = state
    connectionAddress = address
    sendEvent(
      EVENT_CONNECTION_CHANGED,
      mapOf("state" to state, "address" to address, "error" to error)
    )
  }
}
