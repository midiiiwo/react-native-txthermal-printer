package expo.modules.txthermalprinter

class FallbackConnection(
  private val primary: PrinterConnection,
  private val secondary: PrinterConnection
) : PrinterConnection {
  @Volatile
  var active: PrinterConnection? = null
    private set

  override val address: String = primary.address

  override suspend fun open() {
    try {
      primary.open()
      active = primary
      return
    } catch (primaryError: Throwable) {
      primary.close()
      if (primaryError is SecurityException || (primaryError as? PrinterException)?.code == "ERR_PERMISSION") {
        throw primaryError
      }
      try {
        secondary.open()
        active = secondary
      } catch (secondaryError: Throwable) {
        secondary.close()
        throw primaryError
      }
    }
  }

  override suspend fun write(bytes: ByteArray) {
    (active ?: throw PrinterErrors.notConnected()).write(bytes)
  }

  override fun close() {
    active = null
    primary.close()
    secondary.close()
  }

  fun wraps(connection: PrinterConnection): Boolean = active === connection
}
