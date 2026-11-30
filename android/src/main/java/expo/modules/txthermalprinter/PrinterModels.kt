package expo.modules.txthermalprinter

import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.records.Field
import expo.modules.kotlin.records.Record

object Transport {
  const val CLASSIC = "bluetooth-classic"
  const val BLE = "ble"
  const val NETWORK = "network"
  const val USB = "usb"
}

object ConnectionStates {
  const val DISCONNECTED = "disconnected"
  const val CONNECTING = "connecting"
  const val CONNECTED = "connected"
}

class PrinterTarget : Record {
  @Field
  val transport: String = ""

  @Field
  val address: String = ""

  @Field
  val port: Int? = null
}

data class DiscoveredPrinter(
  val name: String,
  val transport: String,
  val address: String,
  val port: Int? = null,
  val isPaired: Boolean = false,
  val isConnected: Boolean = false
) {
  fun toMap(): Map<String, Any?> = buildMap {
    put("id", if (port == null) address else "$address:$port")
    put("name", name)
    put("transport", transport)
    put("address", address)
    if (port != null) put("port", port)
    put("isPaired", isPaired)
    put("isConnected", isConnected)
  }
}

class PrinterException(code: String, message: String, cause: Throwable? = null) :
  CodedException(code, message, cause)

object PrinterErrors {
  fun bluetoothOff() = PrinterException("ERR_BLUETOOTH_OFF", "Bluetooth is turned off")
  fun permission(cause: Throwable? = null) =
    PrinterException("ERR_PERMISSION", "Bluetooth permission was not granted", cause)
  fun unsupported() = PrinterException("ERR_UNSUPPORTED", "Bluetooth is not available on this device")
  fun notFound(address: String) = PrinterException("ERR_NOT_FOUND", "Printer $address was not found")
  fun notConnected(cause: Throwable? = null) =
    PrinterException("ERR_NOT_CONNECTED", "Printer is not connected", cause)
  fun connectTimeout() = PrinterException("ERR_CONNECT_TIMEOUT", "Timed out connecting to the printer")
  fun connect(cause: Throwable?) =
    PrinterException("ERR_CONNECT", cause?.message ?: "Could not connect to the printer", cause)
  fun writeTimeout() =
    PrinterException("ERR_WRITE_TIMEOUT", "Timed out sending data to the printer. Check that it is on and has paper.")
  fun write(cause: Throwable?) =
    PrinterException("ERR_WRITE", cause?.message ?: "Could not send data to the printer", cause)
  fun noWriteCharacteristic() =
    PrinterException("ERR_NO_WRITE_CHARACTERISTIC", "This Bluetooth device does not accept print data")
  fun invalidTarget(reason: String) = PrinterException("ERR_INVALID_TARGET", reason)
  fun usbUnsupported() = PrinterException("ERR_UNSUPPORTED", "USB printing is not available on this device")
  fun usbPermission() = PrinterException("ERR_PERMISSION", "USB permission was not granted for this printer")
  fun image(reason: String, cause: Throwable? = null) = PrinterException("ERR_IMAGE", reason, cause)
}
