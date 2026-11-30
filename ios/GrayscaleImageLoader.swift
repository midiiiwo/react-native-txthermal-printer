import ExpoModulesCore
import UIKit

private let networkTimeoutSeconds: TimeInterval = 10

enum GrayscaleImageLoader {
  static func load(uri: String, maxWidth: Int, maxHeight: Int) async throws -> [String: Any] {
    guard maxWidth > 0, maxHeight > 0 else { throw PrinterErrors.image("Image size must be positive") }
    guard let url = URL(string: uri) else { throw PrinterErrors.image("Invalid image location \(uri)") }

    let data = try await fetch(url)
    guard let image = UIImage(data: data), image.size.width > 0, image.size.height > 0 else {
      throw PrinterErrors.image("Unsupported image format")
    }

    let pixelWidth = image.size.width * image.scale
    let pixelHeight = image.size.height * image.scale
    let scale = min(1, CGFloat(maxWidth) / pixelWidth, CGFloat(maxHeight) / pixelHeight)
    let width = max(1, Int(pixelWidth * scale))
    let height = max(1, Int(pixelHeight * scale))

    guard let context = CGContext(
      data: nil,
      width: width,
      height: height,
      bitsPerComponent: 8,
      bytesPerRow: width,
      space: CGColorSpaceCreateDeviceGray(),
      bitmapInfo: CGImageAlphaInfo.none.rawValue
    ) else {
      throw PrinterErrors.image("Could not prepare image")
    }

    let bounds = CGRect(x: 0, y: 0, width: width, height: height)
    context.setFillColor(gray: 1, alpha: 1)
    context.fill(bounds)
    context.interpolationQuality = .high
    context.translateBy(x: 0, y: CGFloat(height))
    context.scaleBy(x: 1, y: -1)
    UIGraphicsPushContext(context)
    image.draw(in: bounds)
    UIGraphicsPopContext()

    guard let pixels = context.data else { throw PrinterErrors.image("Could not read image pixels") }
    let luminance = Data(bytes: pixels, count: width * height)

    return [
      "width": width,
      "height": height,
      "pixels": luminance
    ]
  }

  private static func fetch(_ url: URL) async throws -> Data {
    if url.isFileURL {
      do {
        return try Data(contentsOf: url)
      } catch {
        throw PrinterErrors.image("Could not load image: \(error.localizedDescription)")
      }
    }
    guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
      throw PrinterErrors.image("Unsupported image location \(url.absoluteString)")
    }

    var request = URLRequest(url: url)
    request.timeoutInterval = networkTimeoutSeconds
    let (data, response): (Data, URLResponse)
    do {
      (data, response) = try await URLSession.shared.data(for: request)
    } catch {
      throw PrinterErrors.image("Could not load image: \(error.localizedDescription)")
    }
    if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
      throw PrinterErrors.image("Image request failed with HTTP \(http.statusCode)")
    }
    return data
  }
}
