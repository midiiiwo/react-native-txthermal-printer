import CoreBluetooth
import ExpoModulesCore

private let eventPrinterFound = "onPrinterFound"
private let eventScanFinished = "onScanFinished"
private let eventConnectionChanged = "onConnectionChanged"

public class TxThermalPrinterModule: Module {
  private let bluetooth = BluetoothCentral()
  private var session: PrinterSession!

  public func definition() -> ModuleDefinition {
    Name("TxThermalPrinter")

    Events(eventPrinterFound, eventScanFinished, eventConnectionChanged)

    OnCreate {
      self.session = PrinterSession { [weak self] snapshot, error in
        var body = snapshot.dictionary
        if let error { body["error"] = error }
        self?.sendEvent(eventConnectionChanged, body)
      }
    }

    AsyncFunction("getBluetoothState") { () async -> String in
      switch await self.bluetooth.currentState() {
      case .poweredOn: return "on"
      case .poweredOff: return "off"
      case .unauthorized: return "unauthorized"
      default: return "unsupported"
      }
    }

    AsyncFunction("startBluetoothScan") { (timeoutMs: Int) async throws in
      let snapshot = self.session.snapshot
      let handlers = ScanHandlers(
        connectedAddress: snapshot.state == ConnectionStates.connected ? snapshot.address : nil,
        onFound: { [weak self] printer in self?.sendEvent(eventPrinterFound, printer.dictionary) },
        onFinished: { [weak self] error in self?.sendEvent(eventScanFinished, error.map { ["error": $0] } ?? [:]) }
      )
      try await self.bluetooth.startScan(timeoutMs: timeoutMs, handlers: handlers)
    }

    Function("stopBluetoothScan") {
      self.bluetooth.stopScan()
    }

    AsyncFunction("scanNetwork") { (port: Int, timeoutMs: Int) async -> [[String: Any]] in
      await NetworkScanner.scan(port: port, timeoutMs: timeoutMs, connectedAddress: self.session.snapshot.address)
        .map(\.dictionary)
    }

    AsyncFunction("scanUsb") { () -> [[String: Any]] in
      []
    }

    AsyncFunction("connect") { (target: PrinterTarget) async throws in
      self.bluetooth.stopScan()
      try await self.session.connect(try self.makeConnection(for: target))
    }

    AsyncFunction("write") { (data: Data) async throws in
      try await self.session.write(data)
    }

    AsyncFunction("disconnect") { () async in
      await self.session.disconnect()
    }

    AsyncFunction("loadGrayscaleImage") { (uri: String, maxWidth: Int, maxHeight: Int) async throws -> [String: Any] in
      try await GrayscaleImageLoader.load(uri: uri, maxWidth: maxWidth, maxHeight: maxHeight)
    }

    Function("getConnectionState") { () -> [String: Any] in
      self.session.snapshot.dictionary
    }

    OnDestroy {
      self.bluetooth.stopScan()
      let session = self.session
      Task { await session?.disconnect() }
    }
  }

  private func makeConnection(for target: PrinterTarget) throws -> PrinterConnection {
    guard !target.address.isEmpty else {
      throw PrinterErrors.invalidTarget("Printer address is missing")
    }
    let onDropped: (PrinterConnection) -> Void = { [weak self] dropped in
      guard let session = self?.session else { return }
      Task { await session.handleDropped(dropped) }
    }

    switch target.transport {
    case Transport.network:
      guard let port = target.port else {
        throw PrinterErrors.invalidTarget("Network printer port is missing")
      }
      return NetworkConnection(host: target.address, port: port, onDropped: { onDropped($0) })
    case Transport.ble:
      return BleConnection(address: target.address, central: bluetooth, onDropped: { onDropped($0) })
    case Transport.classic:
      throw PrinterErrors.classicUnsupported()
    case Transport.usb:
      throw PrinterErrors.usbUnsupported()
    default:
      throw PrinterErrors.invalidTarget("Unknown transport \(target.transport)")
    }
  }
}
