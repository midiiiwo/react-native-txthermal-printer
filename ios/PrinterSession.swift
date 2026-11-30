import Foundation

private let linkBreakingErrors: Set<String> = ["ERR_NOT_CONNECTED", "ERR_WRITE_TIMEOUT"]

struct ConnectionSnapshot {
  let state: String
  let address: String?

  var dictionary: [String: Any] {
    ["state": state, "address": address ?? NSNull()]
  }
}

final class SnapshotStore: @unchecked Sendable {
  private let lock = NSLock()
  private var current = ConnectionSnapshot(state: ConnectionStates.disconnected, address: nil)

  var value: ConnectionSnapshot {
    lock.lock()
    defer { lock.unlock() }
    return current
  }

  func set(_ next: ConnectionSnapshot) {
    lock.lock()
    current = next
    lock.unlock()
  }
}

actor PrinterSession {
  private var connection: PrinterConnection?
  private var tail: Task<Void, Never>?
  private let store = SnapshotStore()
  private let onStateChange: (ConnectionSnapshot, String?) -> Void

  init(onStateChange: @escaping (ConnectionSnapshot, String?) -> Void) {
    self.onStateChange = onStateChange
  }

  nonisolated var snapshot: ConnectionSnapshot {
    store.value
  }

  func connect(_ candidate: PrinterConnection) async throws {
    try await serialized { try await self.openConnection(candidate) }
  }

  func write(_ data: Data) async throws {
    try await serialized { try await self.writeToConnection(data) }
  }

  func disconnect(error: String? = nil) async {
    try? await serialized { self.closeConnection(error: error) }
  }

  func handleDropped(_ dropped: PrinterConnection) async {
    try? await serialized {
      if self.isActive(dropped) {
        self.closeConnection(error: "Printer disconnected")
      }
    }
  }

  private func serialized<T>(_ operation: @escaping () async throws -> T) async throws -> T {
    let previous = tail
    let task = Task { () async throws -> T in
      await previous?.value
      return try await operation()
    }
    tail = Task { _ = try? await task.value }
    return try await task.value
  }

  private func isActive(_ candidate: PrinterConnection) -> Bool {
    connection === candidate
  }

  private func openConnection(_ candidate: PrinterConnection) async throws {
    closeConnection(error: nil)
    update(ConnectionStates.connecting, address: candidate.address, error: nil)
    do {
      try await candidate.open()
    } catch {
      candidate.close()
      update(ConnectionStates.disconnected, address: nil, error: error.localizedDescription)
      throw error
    }
    connection = candidate
    update(ConnectionStates.connected, address: candidate.address, error: nil)
  }

  private func writeToConnection(_ data: Data) async throws {
    guard let active = connection else { throw PrinterErrors.notConnected() }
    do {
      try await active.write(data)
    } catch {
      if let code = PrinterErrors.code(of: error), linkBreakingErrors.contains(code) {
        closeConnection(error: error.localizedDescription)
      }
      throw error
    }
  }

  private func closeConnection(error: String?) {
    let active = connection
    connection = nil
    active?.close()
    if snapshot.state != ConnectionStates.disconnected {
      update(ConnectionStates.disconnected, address: nil, error: error)
    }
  }

  private func update(_ state: String, address: String?, error: String?) {
    let next = ConnectionSnapshot(state: state, address: address)
    store.set(next)
    onStateChange(next, error)
  }
}
