@preconcurrency import CoreBluetooth
import ExpoModulesCore

struct WriteChannel {
  let service: CBUUID
  let characteristic: CBUUID
}

let knownWriteChannels: [WriteChannel] = [
  WriteChannel(service: CBUUID(string: "18F0"), characteristic: CBUUID(string: "2AF1")),
  WriteChannel(
    service: CBUUID(string: "E7810A71-73AE-499D-8C15-FAA9AEF0C3F2"),
    characteristic: CBUUID(string: "BEF8D6C9-9C21-4C9E-B632-BD58C1009F9F")
  ),
  WriteChannel(
    service: CBUUID(string: "49535343-FE7D-4AE5-8FA9-9FAFD205E455"),
    characteristic: CBUUID(string: "49535343-8841-43F4-A8D4-ECBE34729BB3")
  )
]

struct ScanHandlers {
  let connectedAddress: String?
  let onFound: (DiscoveredPrinter) -> Void
  let onFinished: (String?) -> Void
}

final class BluetoothCentral: NSObject, CBCentralManagerDelegate, @unchecked Sendable {
  let queue = DispatchQueue(label: "expo.modules.txthermalprinter.bluetooth")
  private var manager: CBCentralManager?
  private var stateWaiters: [CheckedContinuation<CBManagerState, Never>] = []
  private var peripherals: [UUID: CBPeripheral] = [:]
  private var emitted: Set<UUID> = []
  private var scan: ScanHandlers?
  private var scanTimeout: DispatchWorkItem?
  private var connections: [UUID: BleConnection] = [:]

  func currentState() async -> CBManagerState {
    await withCheckedContinuation { continuation in
      queue.async { [self] in
        let active = manager ?? makeManager()
        if active.state == .unknown || active.state == .resetting {
          stateWaiters.append(continuation)
        } else {
          continuation.resume(returning: active.state)
        }
      }
    }
  }

  func requireReady() async throws -> CBCentralManager {
    switch await currentState() {
    case .poweredOn:
      return queue.sync { manager! }
    case .poweredOff:
      throw PrinterErrors.bluetoothOff()
    case .unauthorized:
      throw PrinterErrors.permission()
    default:
      throw PrinterErrors.unsupported()
    }
  }

  func startScan(timeoutMs: Int, handlers: ScanHandlers) async throws {
    let active = try await requireReady()
    queue.async { [self] in
      finishScan(error: nil, notify: false)
      scan = handlers
      emitted.removeAll()

      let serviceUUIDs = knownWriteChannels.map(\.service)
      for peripheral in active.retrieveConnectedPeripherals(withServices: serviceUUIDs) {
        peripherals[peripheral.identifier] = peripheral
        emit(peripheral, name: peripheral.name, isSystemConnected: true)
      }

      active.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])

      let timeout = DispatchWorkItem { [weak self] in self?.finishScan(error: nil) }
      scanTimeout = timeout
      queue.asyncAfter(deadline: .now() + .milliseconds(timeoutMs), execute: timeout)
    }
  }

  func stopScan() {
    queue.async { [self] in finishScan(error: nil) }
  }

  func peripheral(for identifier: UUID) -> CBPeripheral? {
    if let known = peripherals[identifier] { return known }
    let retrieved = manager?.retrievePeripherals(withIdentifiers: [identifier]).first
    if let retrieved { peripherals[identifier] = retrieved }
    return retrieved
  }

  func register(_ connection: BleConnection, for identifier: UUID) {
    connections[identifier] = connection
  }

  func unregister(_ identifier: UUID) {
    connections[identifier] = nil
  }

  func cancel(_ peripheral: CBPeripheral) {
    manager?.cancelPeripheralConnection(peripheral)
  }

  func centralManagerDidUpdateState(_ central: CBCentralManager) {
    if central.state != .unknown && central.state != .resetting {
      let waiters = stateWaiters
      stateWaiters.removeAll()
      waiters.forEach { $0.resume(returning: central.state) }
    }
    if central.state != .poweredOn {
      if scan != nil { finishScan(error: "Bluetooth is not available") }
      connections.values.forEach { $0.didDisconnect(error: nil) }
    }
  }

  func centralManager(
    _ central: CBCentralManager,
    didDiscover peripheral: CBPeripheral,
    advertisementData: [String: Any],
    rssi RSSI: NSNumber
  ) {
    peripherals[peripheral.identifier] = peripheral
    let advertisedName = advertisementData[CBAdvertisementDataLocalNameKey] as? String
    emit(peripheral, name: advertisedName ?? peripheral.name, isSystemConnected: false)
  }

  func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
    connections[peripheral.identifier]?.didConnect()
  }

  func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
    connections[peripheral.identifier]?.didFailToConnect(error: error)
  }

  func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
    let isStaleDisconnectFromPreviousLink = peripheral.state == .connecting || peripheral.state == .connected
    if isStaleDisconnectFromPreviousLink { return }
    connections[peripheral.identifier]?.didDisconnect(error: error)
  }

  private func makeManager() -> CBCentralManager {
    let created = CBCentralManager(delegate: self, queue: queue)
    manager = created
    return created
  }

  private func emit(_ peripheral: CBPeripheral, name: String?, isSystemConnected: Bool) {
    guard let handlers = scan, let name, !name.isEmpty else { return }
    guard emitted.insert(peripheral.identifier).inserted else { return }
    let address = peripheral.identifier.uuidString
    handlers.onFound(
      DiscoveredPrinter(
        name: name,
        transport: Transport.ble,
        address: address,
        isPaired: isSystemConnected,
        isConnected: isSystemConnected || address == handlers.connectedAddress
      )
    )
  }

  private func finishScan(error: String?, notify: Bool = true) {
    guard let handlers = scan else { return }
    scan = nil
    scanTimeout?.cancel()
    scanTimeout = nil
    if manager?.isScanning == true { manager?.stopScan() }
    if notify { handlers.onFinished(error) }
  }
}
