package expo.modules.txthermalprinter

interface PrinterConnection {
  val address: String

  suspend fun open()

  suspend fun write(bytes: ByteArray)

  fun close()
}
