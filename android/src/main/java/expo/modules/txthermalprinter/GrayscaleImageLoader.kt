package expo.modules.txthermalprinter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val NETWORK_TIMEOUT_MS = 10000

object GrayscaleImageLoader {
  suspend fun load(context: Context, uri: String, maxWidth: Int, maxHeight: Int): Map<String, Any> =
    withContext(Dispatchers.IO) {
      if (maxWidth <= 0 || maxHeight <= 0) throw PrinterErrors.image("Image size must be positive")
      val bytes = try {
        openStream(context, uri).use { it.readBytes() }
      } catch (error: PrinterException) {
        throw error
      } catch (error: Throwable) {
        throw PrinterErrors.image("Could not load image: ${error.message}", error)
      }

      val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        ?: throw PrinterErrors.image("Unsupported image format")

      val scale = minOf(
        1.0,
        maxWidth.toDouble() / decoded.width,
        maxHeight.toDouble() / decoded.height
      )
      val width = (decoded.width * scale).toInt().coerceAtLeast(1)
      val height = (decoded.height * scale).toInt().coerceAtLeast(1)
      val scaled = Bitmap.createScaledBitmap(decoded, width, height, true)
      if (scaled !== decoded) decoded.recycle()

      val argb = IntArray(width * height)
      scaled.getPixels(argb, 0, width, 0, 0, width, height)
      scaled.recycle()

      val luminance = ByteArray(argb.size) { index -> luminanceOverWhite(argb[index]).toByte() }

      mapOf(
        "width" to width,
        "height" to height,
        "pixels" to luminance
      )
    }

  private fun openStream(context: Context, uri: String): InputStream {
    val parsed = Uri.parse(uri)
    return when (parsed.scheme?.lowercase()) {
      "http", "https" -> {
        val connection = URL(uri).openConnection() as HttpURLConnection
        connection.connectTimeout = NETWORK_TIMEOUT_MS
        connection.readTimeout = NETWORK_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        if (connection.responseCode !in 200..299) {
          connection.disconnect()
          throw PrinterErrors.image("Image request failed with HTTP ${connection.responseCode}")
        }
        connection.inputStream
      }
      "file", "content" -> context.contentResolver.openInputStream(parsed)
        ?: throw PrinterErrors.image("Could not open $uri")
      else -> throw PrinterErrors.image("Unsupported image location $uri")
    }
  }

  private fun luminanceOverWhite(pixel: Int): Int {
    val alpha = Color.alpha(pixel)
    val gray = (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000
    return (gray * alpha + 255 * (255 - alpha)) / 255
  }
}
