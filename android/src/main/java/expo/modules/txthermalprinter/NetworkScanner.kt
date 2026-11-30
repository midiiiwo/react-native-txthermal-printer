package expo.modules.txthermalprinter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

private const val MAX_CONCURRENT_PROBES = 32
private val PREFERRED_INTERFACE_PREFIXES = listOf("wlan", "eth", "ap")

object NetworkScanner {
  suspend fun scan(port: Int, timeoutMs: Int, connectedAddress: String?): List<DiscoveredPrinter> =
    withContext(Dispatchers.IO) {
      val localAddress = findLocalIpv4() ?: return@withContext emptyList()
      val prefix = localAddress.substringBeforeLast('.')
      val semaphore = Semaphore(MAX_CONCURRENT_PROBES)

      coroutineScope {
        (1..254)
          .map { "$prefix.$it" }
          .filter { it != localAddress }
          .map { host -> async { semaphore.withPermit { host.takeIf { isPortOpen(it, port, timeoutMs) } } } }
          .awaitAll()
          .filterNotNull()
          .map { host ->
            DiscoveredPrinter(
              name = "Network printer ($host)",
              transport = Transport.NETWORK,
              address = host,
              port = port,
              isConnected = host == connectedAddress
            )
          }
      }
    }

  private fun isPortOpen(host: String, port: Int, timeoutMs: Int): Boolean =
    runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) } }.isSuccess

  private fun findLocalIpv4(): String? {
    val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
      .filter { it.isUp && !it.isLoopback && !it.isVirtual }
      .flatMap { networkInterface ->
        networkInterface.inetAddresses.toList()
          .filterIsInstance<Inet4Address>()
          .filter { it.isSiteLocalAddress }
          .map { networkInterface.name to it.hostAddress }
      }
    return candidates
      .sortedBy { (name, _) ->
        PREFERRED_INTERFACE_PREFIXES.indexOfFirst { name.startsWith(it) }.let { if (it < 0) Int.MAX_VALUE else it }
      }
      .firstNotNullOfOrNull { (_, address) -> address }
  }
}
