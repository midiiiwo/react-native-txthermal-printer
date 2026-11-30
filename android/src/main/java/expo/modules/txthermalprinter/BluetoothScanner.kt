package expo.modules.txthermalprinter

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.IntentCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val NON_PRINTER_DEVICE_CLASSES = setOf(
  BluetoothClass.Device.Major.AUDIO_VIDEO,
  BluetoothClass.Device.Major.COMPUTER,
  BluetoothClass.Device.Major.PHONE,
  BluetoothClass.Device.Major.WEARABLE,
  BluetoothClass.Device.Major.HEALTH,
  BluetoothClass.Device.Major.TOY
)

@SuppressLint("MissingPermission")
class BluetoothScanner(
  private val context: Context,
  private val adapter: BluetoothAdapter,
  private val connectedAddress: () -> String?,
  private val onFound: (DiscoveredPrinter) -> Unit,
  private val onFinished: (String?) -> Unit
) {
  private val handler = Handler(Looper.getMainLooper())
  private val emittedTransports = mutableMapOf<String, String>()
  private var isRunning = false
  private var receiverRegistered = false

  private val stopRunnable = Runnable { stop() }

  private val classicReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      when (intent.action) {
        BluetoothDevice.ACTION_FOUND -> {
          val device = IntentCompat.getParcelableExtra(
            intent,
            BluetoothDevice.EXTRA_DEVICE,
            BluetoothDevice::class.java
          ) ?: return
          emit(device, Transport.CLASSIC)
        }
      }
    }
  }

  private val bleCallback = object : ScanCallback() {
    override fun onScanResult(callbackType: Int, result: ScanResult) {
      handler.post { emit(result.device, Transport.BLE, result.scanRecord?.deviceName) }
    }

    override fun onScanFailed(errorCode: Int) {
      handler.post { finish("Bluetooth LE scan failed ($errorCode)") }
    }
  }

  suspend fun start(timeoutMs: Long): Unit = suspendCancellableCoroutine { continuation ->
    handler.post {
      try {
        begin(timeoutMs)
        continuation.resume(Unit)
      } catch (error: Throwable) {
        finish(null, notify = false)
        continuation.resumeWithException(error)
      }
    }
  }

  private fun begin(timeoutMs: Long) {
    if (isRunning) finish(null, notify = false)
    isRunning = true
    emittedTransports.clear()

    adapter.bondedDevices.orEmpty().forEach { device ->
      emit(device, transportOf(device), isPaired = true)
    }

    val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.registerReceiver(classicReceiver, filter, Context.RECEIVER_EXPORTED)
    } else {
      context.registerReceiver(classicReceiver, filter)
    }
    receiverRegistered = true

    if (adapter.isDiscovering) adapter.cancelDiscovery()
    adapter.startDiscovery()

    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
    adapter.bluetoothLeScanner?.startScan(null, settings, bleCallback)

    handler.postDelayed(stopRunnable, timeoutMs)
  }

  fun stop(notify: Boolean = true) {
    handler.post { finish(null, notify) }
  }

  private fun finish(error: String?, notify: Boolean = true) {
    if (!isRunning) return
    isRunning = false
    handler.removeCallbacks(stopRunnable)
    if (receiverRegistered) {
      runCatching { context.unregisterReceiver(classicReceiver) }
      receiverRegistered = false
    }
    runCatching { adapter.cancelDiscovery() }
    runCatching { adapter.bluetoothLeScanner?.stopScan(bleCallback) }
    if (notify) onFinished(error)
  }

  private fun emit(
    device: BluetoothDevice,
    transport: String,
    advertisedName: String? = null,
    isPaired: Boolean = device.bondState == BluetoothDevice.BOND_BONDED
  ) {
    if (!isRunning) return
    val name = device.name ?: advertisedName ?: return
    if (device.bluetoothClass?.majorDeviceClass in NON_PRINTER_DEVICE_CLASSES) return

    val previous = emittedTransports[device.address]
    if (previous == transport || previous == Transport.CLASSIC) return
    emittedTransports[device.address] = transport

    onFound(
      DiscoveredPrinter(
        name = name,
        transport = transport,
        address = device.address,
        isPaired = isPaired,
        isConnected = device.address == connectedAddress()
      )
    )
  }

  private fun transportOf(device: BluetoothDevice): String =
    if (device.type == BluetoothDevice.DEVICE_TYPE_LE) Transport.BLE else Transport.CLASSIC
}
