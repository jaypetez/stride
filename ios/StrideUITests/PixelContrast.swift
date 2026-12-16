import UIKit
import XCTest

/// Measures a label's contrast from a screenshot, for a place where the audit's own contrast check is unreliable.
enum PixelContrast {
    /// WCAG AA for body text.
    static let minimum = 4.5

    /// The WCAG contrast ratio (1...21) between the text and the background in `frame`, or nil when the screenshot
    /// has no pixels there. The background is the median luminance, because a label covers less than half of its
    /// frame; the text is the first or last percentile, whichever is further from it.
    static func ratio(in image: UIImage, at frame: CGRect, windowWidth: CGFloat) -> Double? {
        guard let full = image.cgImage, windowWidth > 0 else { return nil }
        let scale = CGFloat(full.width) / windowWidth
        let box = CGRect(
            x: frame.minX * scale, y: frame.minY * scale, width: frame.width * scale, height: frame.height * scale)
        guard let label = full.cropping(to: box.integral), let pixels = rgba(label) else { return nil }
        let luminances = Swift.stride(from: 0, to: pixels.count, by: 4).map { index in
            luminance(red: pixels[index], green: pixels[index + 1], blue: pixels[index + 2])
        }
        .sorted()
        let count = luminances.count
        let background = luminances[count / 2]
        let darkest = contrast(luminances[count / 100], background)
        let lightest = contrast(luminances[count - 1 - count / 100], background)
        return max(darkest, lightest)
    }

    private static func rgba(_ image: CGImage) -> [UInt8]? {
        guard let space = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        var pixels = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            let context = CGContext(
                data: buffer.baseAddress, width: image.width, height: image.height, bitsPerComponent: 8,
                bytesPerRow: image.width * 4, space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            guard let context else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
            return true
        }
        return drawn && !pixels.isEmpty ? pixels : nil
    }

    private static func contrast(_ first: Double, _ second: Double) -> Double {
        (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    /// WCAG 2.x relative luminance of sRGB channels.
    private static func luminance(red: UInt8, green: UInt8, blue: UInt8) -> Double {
        0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)
    }

    private static func linear(_ channel: UInt8) -> Double {
        let value = Double(channel) / 255
        // engine-guard: allow WCAG relative luminance in an accessibility test, not training maths
        return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
    }
}
