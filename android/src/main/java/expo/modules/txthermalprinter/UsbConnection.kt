package expo.modules.txthermalprinter

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val PERMISSION_TIMEOUT_MS = 30000L
private const val WRITE_TIMEOUT_MS = 5000
private const val MAX_CHUNK_BYTES = 16384
private const val ACTION_USB_PERMISSION = "expo.modules.txthermalprinter.USB_PERMISSION"

data class UsbPrinterChannel(val usbInterface: UsbInterface, val endpoint: UsbEndpoint)

object UsbPrinters {
  fun manager(context: Context): UsbManager? =
    context.getSystemService(Context.USB_SERVICE) as? UsbManager

  fun addressOf(device: UsbDevice): String = "%04X:%04X".format(device.vendorId, device.productId)

  fun findChannel(device: UsbDevice): UsbPrinterChannel? {
    val interfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
    val ordered = interfaces.sortedBy { if (it.interfaceClass == UsbConstants.USB_CLASS_PRINTER) 0 else 1 }
    for (usbInterface in ordered) {
      val endpoint = (0 until usbInterface.endpointCount)
        .map { usbInterface.getEndpoint(it) }
        .firstOrNull {
          it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT
        }
      if (endpoint != null) return UsbPrinterChannel(usbInterface, endpoint)
    }
    return null
  }

  fun find(context: Context, address: String): UsbDevice? =
    manager(context)?.deviceList?.values?.firstOrNull { addressOf(it).equals(address, ignoreCase = true) }

  fun scan(context: Context, connectedAddress: String?): List<DiscoveredPrinter> {
    val usbManager = manager(context) ?: return emptyList()
    return usbManager.deviceList.values
      .filter { findChannel(it) != null }
      .map { device ->
        val address = addressOf(device)
        val label = listOfNotNull(device.manufacturerName, device.productName)
          .joinToString(" ")
          .trim()
          .ifEmpty { "USB printer ($address)" }
        DiscoveredPrinter(
          name = label,
          transport = Transport.USB,
          address = address,
          isPaired = usbManager.hasPermission(device),
          isConnected = address == connectedAddress
        )
      }
  }
}

class UsbConnection(
  private val context: Context,
  override val address: String,
  private val onDropped: (UsbConnection) -> Unit
) : PrinterConnection {
  @Volatile
  private var connection: UsbDeviceConnection? = null

  @Volatile
  private var channel: UsbPrinterChannel? = null

  @Volatile
  private var device: UsbDevice? = null

  @Volatile
  private var isClosed = false

  private var detachRegistered = false

  private val detachReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      val detached = deviceFrom(intent) ?: return
      if (UsbPrinters.addressOf(detached) != address || isClosed) return
      val wasOpen = connection != null
      release()
      if (wasOpen) onDropped(this@UsbConnection)
    }
  }

  override suspend fun open() {
    isClosed = false
    val usbManager = UsbPrinters.manager(context) ?: throw PrinterErrors.usbUnsupported()
    val target = UsbPrinters.find(context, address) ?: throw PrinterErrors.notFound(address)
    val printerChannel = UsbPrinters.findChannel(target) ?: throw PrinterErrors.noWriteCharacteristic()

    if (!usbManager.hasPermission(target)) requestPermission(usbManager, target)

    withContext(Dispatchers.IO) {
      val opened = usbManager.openDevice(target) ?: throw PrinterErrors.connect(null)
      if (!opened.claimInterface(printerChannel.usbInterface, true)) {
        opened.close()
        throw PrinterErrors.connect(null)
      }
      device = target
      channel = printerChannel
      connection = opened
    }
    registerDetach()
  }

  override suspend fun write(bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
    val active = connection ?: throw PrinterErrors.notConnected()
    val endpoint = channel?.endpoint ?: throw PrinterErrors.notConnected()
    var offset = 0
    while (offset < bytes.size) {
      val length = minOf(MAX_CHUNK_BYTES, bytes.size - offset)
      val chunk = if (offset == 0 && length == bytes.size) bytes else bytes.copyOfRange(offset, offset + length)
      val sent = active.bulkTransfer(endpoint, chunk, chunk.size, WRITE_TIMEOUT_MS)
      if (sent < 0) throw PrinterErrors.notConnected()
      offset += sent.coerceAtLeast(1)
    }
  }

  override fun close() {
    isClosed = true
    release()
  }

  private fun release() {
    if (detachRegistered) {
      runCatching { context.unregisterReceiver(detachReceiver) }
      detachRegistered = false
    }
    val active = connection
    val printerChannel = channel
    connection = null
    channel = null
    device = null
    if (active != null) {
      printerChannel?.let { runCatching { active.releaseInterface(it.usbInterface) } }
      runCatching { active.close() }
    }
  }

  private fun registerDetach() {
    ContextCompat.registerReceiver(
      context,
      detachReceiver,
      IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
      ContextCompat.RECEIVER_EXPORTED
    )
    detachRegistered = true
  }

  private suspend fun requestPermission(usbManager: UsbManager, target: UsbDevice) {
    val result = CompletableDeferred<Boolean>()
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_USB_PERMISSION) return
        result.complete(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
      }
    }
    ContextCompat.registerReceiver(
      context,
      receiver,
      IntentFilter(ACTION_USB_PERMISSION),
      ContextCompat.RECEIVER_NOT_EXPORTED
    )
    try {
      val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
      val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
      usbManager.requestPermission(target, PendingIntent.getBroadcast(context, 0, intent, flags))
      val granted = try {
        withTimeout(PERMISSION_TIMEOUT_MS) { result.await() }
      } catch (error: TimeoutCancellationException) {
        false
      }
      if (!granted) throw PrinterErrors.usbPermission()
    } finally {
      runCatching { context.unregisterReceiver(receiver) }
    }
  }

  @Suppress("DEPRECATION")
  private fun deviceFrom(intent: Intent): UsbDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
      intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }
}
