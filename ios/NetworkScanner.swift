import Foundation
import Network

private let maxConcurrentProbes = 32
private let preferredInterfaces = ["en0", "en1", "bridge100"]

enum NetworkScanner {
  static func scan(port: Int, timeoutMs: Int, connectedAddress: String?) async -> [DiscoveredPrinter] {
    guard
      let localAddress = localIPv4Address(),
      let endpointPort = NWEndpoint.Port(rawValue: UInt16(clamping: port))
    else { return [] }

    let prefix = localAddress.split(separator: ".").dropLast().joined(separator: ".")
    let hosts = (1...254).map { "\(prefix).\($0)" }.filter { $0 != localAddress }
    let timeout = TimeInterval(timeoutMs) / 1000
    var openHosts: [String] = []

    for start in stride(from: 0, to: hosts.count, by: maxConcurrentProbes) {
      let batch = hosts[start..<min(start + maxConcurrentProbes, hosts.count)]
      let found = await withTaskGroup(of: String?.self) { group -> [String] in
        for host in batch {
          group.addTask { await isPortOpen(host: host, port: endpointPort, timeout: timeout) ? host : nil }
        }
        var results: [String] = []
        for await host in group {
          if let host { results.append(host) }
        }
        return results
      }
      openHosts.append(contentsOf: found)
    }

    return openHosts
      .sorted { lastOctet($0) < lastOctet($1) }
      .map { host in
        DiscoveredPrinter(
          name: "Network printer (\(host))",
          transport: Transport.network,
          address: host,
          port: port,
          isConnected: host == connectedAddress
        )
      }
  }

  private static func isPortOpen(host: String, port: NWEndpoint.Port, timeout: TimeInterval) async -> Bool {
    await withCheckedContinuation { (continuation: CheckedContinuation<Bool, Never>) in
      let probe = NWConnection(host: NWEndpoint.Host(host), port: port, using: .tcp)
      let once = OnceFlag()
      let finish: (Bool) -> Void = { isOpen in
        guard once.claim() else { return }
        probe.stateUpdateHandler = nil
        probe.cancel()
        continuation.resume(returning: isOpen)
      }

      probe.stateUpdateHandler = { state in
        switch state {
        case .ready: finish(true)
        case .failed, .waiting, .cancelled: finish(false)
        default: break
        }
      }
      probe.start(queue: .global(qos: .userInitiated))
      DispatchQueue.global().asyncAfter(deadline: .now() + timeout) { finish(false) }
    }
  }

  private static func lastOctet(_ host: String) -> Int {
    Int(host.split(separator: ".").last ?? "") ?? 0
  }

  private static func localIPv4Address() -> String? {
    var addresses: [String: String] = [:]
    var interfaces: UnsafeMutablePointer<ifaddrs>?
    guard getifaddrs(&interfaces) == 0, let first = interfaces else { return nil }
    defer { freeifaddrs(interfaces) }

    for pointer in sequence(first: first, next: { $0.pointee.ifa_next }) {
      let entry = pointer.pointee
      guard let socketAddress = entry.ifa_addr, socketAddress.pointee.sa_family == UInt8(AF_INET) else { continue }
      let name = String(cString: entry.ifa_name)
      var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
      let result = getnameinfo(
        socketAddress,
        socklen_t(socketAddress.pointee.sa_len),
        &host,
        socklen_t(host.count),
        nil,
        0,
        NI_NUMERICHOST
      )
      if result == 0 {
        addresses[name] = String(cString: host)
      }
    }

    return preferredInterfaces.lazy.compactMap { addresses[$0] }.first
  }
}
