import ExpoModulesCore

enum Transport {
  static let classic = "bluetooth-classic"
  static let ble = "ble"
  static let network = "network"
  static let usb = "usb"
}

enum ConnectionStates {
  static let disconnected = "disconnected"
  static let connecting = "connecting"
  static let connected = "connected"
}

struct PrinterTarget: Record {
  @Field var transport: String = ""
  @Field var address: String = ""
  @Field var port: Int?
}

struct DiscoveredPrinter {
  let name: String
  let transport: String
  let address: String
  var port: Int? = nil
  var isPaired = false
  var isConnected = false

  var dictionary: [String: Any] {
    var result: [String: Any] = [
      "id": address,
      "name": name,
      "transport": transport,
      "address": address,
      "isPaired": isPaired,
      "isConnected": isConnected
    ]
    if let port {
      result["id"] = "\(address):\(port)"
      result["port"] = port
    }
    return result
  }
}

protocol PrinterConnection: AnyObject {
  var address: String { get }
  func open() async throws
  func write(_ data: Data) async throws
  func close()
}

final class OnceFlag: @unchecked Sendable {
  private let lock = NSLock()
  private var claimed = false

  func claim() -> Bool {
    lock.lock()
    defer { lock.unlock() }
    if claimed { return false }
    claimed = true
    return true
  }
}

enum PrinterErrors {
  static func bluetoothOff() -> Exception {
    make("ERR_BLUETOOTH_OFF", "Bluetooth is turned off")
  }

  static func permission() -> Exception {
    make("ERR_PERMISSION", "Bluetooth permission was not granted")
  }

  static func unsupported() -> Exception {
    make("ERR_UNSUPPORTED", "Bluetooth is not available on this device")
  }

  static func classicUnsupported() -> Exception {
    make("ERR_UNSUPPORTED", "Bluetooth Classic printers are not supported on iOS. Use a BLE or network printer.")
  }

  static func usbUnsupported() -> Exception {
    make("ERR_UNSUPPORTED", "USB printers are not supported on iOS. Use a BLE or network printer.")
  }

  static func notFound(_ address: String) -> Exception {
    make("ERR_NOT_FOUND", "Printer \(address) was not found. Scan again and keep the printer nearby.")
  }

  static func notConnected() -> Exception {
    make("ERR_NOT_CONNECTED", "Printer is not connected")
  }

  static func connectTimeout() -> Exception {
    make("ERR_CONNECT_TIMEOUT", "Timed out connecting to the printer")
  }

  static func connect(_ error: Error?) -> Exception {
    make("ERR_CONNECT", error?.localizedDescription ?? "Could not connect to the printer")
  }

  static func writeTimeout() -> Exception {
    make("ERR_WRITE_TIMEOUT", "Timed out sending data to the printer. Check that it is on and has paper.")
  }

  static func write(_ error: Error?) -> Exception {
    make("ERR_WRITE", error?.localizedDescription ?? "Could not send data to the printer")
  }

  static func noWriteCharacteristic() -> Exception {
    make("ERR_NO_WRITE_CHARACTERISTIC", "This Bluetooth device does not accept print data")
  }

  static func invalidTarget(_ reason: String) -> Exception {
    make("ERR_INVALID_TARGET", reason)
  }

  static func image(_ reason: String) -> Exception {
    make("ERR_IMAGE", reason)
  }

  static func code(of error: Error) -> String? {
    (error as? Exception)?.code
  }

  private static func make(_ code: String, _ message: String) -> Exception {
    Exception(name: "PrinterError", description: message, code: code)
  }
}
