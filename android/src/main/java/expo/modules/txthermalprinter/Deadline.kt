package expo.modules.txthermalprinter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class DeadlineExceeded : Exception()

suspend fun <T> withBlockingDeadline(timeoutMs: Long, abort: () -> Unit, block: () -> T): T =
  withContext(Dispatchers.IO) {
    val expired = AtomicBoolean(false)
    val watchdog = launch {
      delay(timeoutMs)
      expired.set(true)
      runCatching(abort)
    }
    try {
      block()
    } catch (error: Throwable) {
      if (expired.get()) throw DeadlineExceeded()
      throw error
    } finally {
      watchdog.cancel()
    }
  }
