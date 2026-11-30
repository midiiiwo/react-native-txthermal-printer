@preconcurrency import CoreBluetooth
import ExpoModulesCore

private let connectTimeoutSeconds: TimeInterval = 10
private let discoveryTimeoutSeconds: TimeInterval = 8
private let writeTimeoutSeconds: TimeInterval = 5
private let minimumChunkBytes = 20

final class BleConnection: NSObject, PrinterConnection, CBPeripheralDelegate, @unchecked Sendable {
  let address: String
  private let central: BluetoothCentral
  private let onDropped: (BleConnection) -> Void
  private var peripheral: CBPeripheral?
  private var characteristic: CBCharacteristic?
  private var pending: CheckedContinuation<Void, Error>?
  private var pendingTimeout: DispatchWorkItem?
  private var queuedChunk: Data?
  private var servicesAwaitingCharacteristics = 0
  private var isClosed = false

  init(address: String, central: BluetoothCentral, onDropped: @escaping (BleConnection) -> Void) {
    self.address = address
    self.central = central
    self.onDropped = onDropped
  }

  func open() async throws {
    let manager = try await central.requireReady()
    guard let identifier = UUID(uuidString: address) else {
      throw PrinterErrors.invalidTarget("Invalid Bluetooth identifier \(address)")
    }

    try await perform(timeout: connectTimeoutSeconds, onTimeout: PrinterErrors.connectTimeout()) { [self] in
      guard let target = central.peripheral(for: identifier) else { throw PrinterErrors.notFound(address) }
      isClosed = false
      peripheral = target
      target.delegate = self
      central.register(self, for: identifier)
      manager.connect(target)
    }

    do {
      try await perform(timeout: discoveryTimeoutSeconds, onTimeout: PrinterErrors.connectTimeout()) { [self] in
        guard let target = peripheral else { throw PrinterErrors.notConnected() }
        target.discoverServices(nil)
      }
    } catch {
      close()
      throw error
    }

    let hasCharacteristic = central.queue.sync { characteristic != nil }
    if !hasCharacteristic {
      close()
      throw PrinterErrors.noWriteCharacteristic()
    }
  }

  func write(_ data: Data) async throws {
    let channel: (CBPeripheral, CBCharacteristic)? = central.queue.sync {
      guard let peripheral, let characteristic, peripheral.state == .connected else { return nil }
      return (peripheral, characteristic)
    }
    guard case let (target, writable)? = channel else { throw PrinterErrors.notConnected() }

    let withoutResponse = writable.properties.contains(.writeWithoutResponse)
    let writeType: CBCharacteristicWriteType = withoutResponse ? .withoutResponse : .withResponse
    let chunkSize = max(minimumChunkBytes, target.maximumWriteValueLength(for: writeType))

    var offset = 0
    while offset < data.count {
      let end = min(offset + chunkSize, data.count)
      let chunk = data.subdata(in: offset..<end)
      try await perform(timeout: writeTimeoutSeconds, onTimeout: PrinterErrors.write(nil)) { [self] in
        if !withoutResponse {
          target.writeValue(chunk, for: writable, type: .withResponse)
        } else if target.canSendWriteWithoutResponse {
          target.writeValue(chunk, for: writable, type: .withoutResponse)
          resolvePending(nil)
        } else {
          queuedChunk = chunk
        }
      }
      offset = end
    }
  }

  func close() {
    central.queue.async { [self] in
      isClosed = true
      resolvePending(PrinterErrors.notConnected())
      if let target = peripheral {
        central.unregister(target.identifier)
        central.cancel(target)
      }
      peripheral = nil
      characteristic = nil
    }
  }

  func didConnect() {
    resolvePending(nil)
  }

  func didFailToConnect(error: Error?) {
    resolvePending(PrinterErrors.connect(error))
  }

  func didDisconnect(error: Error?) {
    let wasReady = characteristic != nil
    resolvePending(PrinterErrors.notConnected())
    if let target = peripheral { central.unregister(target.identifier) }
    peripheral = nil
    characteristic = nil
    if wasReady && !isClosed { onDropped(self) }
  }

  func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
    if let error {
      resolvePending(PrinterErrors.connect(error))
      return
    }
    let services = peripheral.services ?? []
    servicesAwaitingCharacteristics = services.count
    if services.isEmpty {
      resolvePending(nil)
      return
    }
    services.forEach { peripheral.discoverCharacteristics(nil, for: $0) }
  }

  func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
    servicesAwaitingCharacteristics -= 1
    guard servicesAwaitingCharacteristics <= 0 else { return }
    characteristic = findWriteCharacteristic(in: peripheral)
    resolvePending(nil)
  }

  func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
    resolvePending(error.map { PrinterErrors.write($0) })
  }

  func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
    guard let chunk = queuedChunk, let writable = characteristic else { return }
    queuedChunk = nil
    peripheral.writeValue(chunk, for: writable, type: .withoutResponse)
    resolvePending(nil)
  }

  private func perform(
    timeout: TimeInterval,
    onTimeout: Exception,
    start: @escaping () throws -> Void
  ) async throws {
    try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
      central.queue.async { [self] in
        resolvePending(PrinterErrors.notConnected())
        pending = continuation
        let timeoutWork = DispatchWorkItem { [weak self] in self?.resolvePending(onTimeout) }
        pendingTimeout = timeoutWork
        central.queue.asyncAfter(deadline: .now() + timeout, execute: timeoutWork)
        do {
          try start()
        } catch {
          resolvePending(error)
        }
      }
    }
  }

  private func resolvePending(_ error: Error?) {
    pendingTimeout?.cancel()
    pendingTimeout = nil
    queuedChunk = nil
    guard let continuation = pending else { return }
    pending = nil
    if let error {
      continuation.resume(throwing: error)
    } else {
      continuation.resume()
    }
  }

  private func findWriteCharacteristic(in peripheral: CBPeripheral) -> CBCharacteristic? {
    let services = peripheral.services ?? []
    let writable: (CBCharacteristic) -> Bool = {
      $0.properties.contains(.write) || $0.properties.contains(.writeWithoutResponse)
    }

    for channel in knownWriteChannels {
      let match = services
        .first { $0.uuid == channel.service }?
        .characteristics?
        .first { $0.uuid == channel.characteristic && writable($0) }
      if let match { return match }
    }

    return services.lazy.compactMap { $0.characteristics?.first(where: writable) }.first
  }
}
