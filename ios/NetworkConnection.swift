import Foundation
import Network

private let connectTimeoutSeconds: TimeInterval = 5
private let writeTimeoutSeconds: TimeInterval = 15

final class NetworkConnection: PrinterConnection {
  let address: String
  private let port: Int
  private let queue = DispatchQueue(label: "expo.modules.txthermalprinter.network")
  private let onDropped: (NetworkConnection) -> Void
  private var connection: NWConnection?
  private var isReady = false
  private var isClosed = false

  init(host: String, port: Int, onDropped: @escaping (NetworkConnection) -> Void) {
    self.address = host
    self.port = port
    self.onDropped = onDropped
  }

  func open() async throws {
    guard let endpointPort = NWEndpoint.Port(rawValue: UInt16(clamping: port)), port > 0 else {
      throw PrinterErrors.invalidTarget("Invalid network printer port \(port)")
    }
    let candidate = NWConnection(host: NWEndpoint.Host(address), port: endpointPort, using: .tcp)
    connection = candidate

    try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
      let once = OnceFlag()

      candidate.stateUpdateHandler = { [weak self] state in
        switch state {
        case .ready:
          self?.isReady = true
          if once.claim() { continuation.resume() }
        case .failed(let error), .waiting(let error):
          if once.claim() {
            candidate.cancel()
            continuation.resume(throwing: PrinterErrors.connect(error))
          } else {
            self?.handleDropped()
          }
        case .cancelled:
          if once.claim() { continuation.resume(throwing: PrinterErrors.notConnected()) }
        default:
          break
        }
      }

      candidate.start(queue: queue)

      queue.asyncAfter(deadline: .now() + connectTimeoutSeconds) {
        if once.claim() {
          candidate.cancel()
          continuation.resume(throwing: PrinterErrors.connectTimeout())
        }
      }
    }
  }

  func write(_ data: Data) async throws {
    guard let active = connection, isReady else { throw PrinterErrors.notConnected() }
    try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
      let once = OnceFlag()
      active.send(content: data, completion: .contentProcessed { error in
        guard once.claim() else { return }
        if error == nil {
          continuation.resume()
        } else {
          continuation.resume(throwing: PrinterErrors.notConnected())
        }
      })
      queue.asyncAfter(deadline: .now() + writeTimeoutSeconds) {
        guard once.claim() else { return }
        active.cancel()
        continuation.resume(throwing: PrinterErrors.writeTimeout())
      }
    }
  }

  func close() {
    queue.async { [self] in
      isClosed = true
      isReady = false
      connection?.stateUpdateHandler = nil
      connection?.cancel()
      connection = nil
    }
  }

  private func handleDropped() {
    guard isReady, !isClosed else { return }
    isReady = false
    onDropped(self)
  }
}
