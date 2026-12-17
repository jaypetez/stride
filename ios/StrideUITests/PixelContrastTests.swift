import UIKit
import XCTest

/// `PixelContrast` decides whether a low-contrast report is a false alarm, so pale text has to measure as pale.
final class PixelContrastTests: XCTestCase {
    private static let frame = CGRect(x: 20, y: 10, width: 60, height: 16)
    private static let size = CGSize(width: 100, height: 40)

    /// The ratio of "This week" drawn in `color` on white.
    @MainActor
    private func ratio(_ color: UIColor) -> Double? {
        let image = UIGraphicsImageRenderer(size: Self.size).image { context in
            UIColor.white.setFill()
            context.fill(CGRect(origin: .zero, size: Self.size))
            let font = UIFont.systemFont(ofSize: 12, weight: .semibold)
            ("This week" as NSString).draw(
                at: Self.frame.origin, withAttributes: [.font: font, .foregroundColor: color])
        }
        return PixelContrast.ratio(in: image, at: Self.frame, windowWidth: Self.size.width)
    }

    @MainActor
    func testDarkTextOnWhitePasses() throws {
        XCTAssertGreaterThan(try XCTUnwrap(ratio(.black)), 12)
    }

    /// #999999 on white is 2.8:1.
    @MainActor
    func testPaleTextOnWhiteFails() throws {
        XCTAssertLessThan(try XCTUnwrap(ratio(UIColor(white: 0.6, alpha: 1))), PixelContrast.minimum)
    }

    /// No pixels, no verdict: the caller keeps the audit's report.
    @MainActor
    func testTextOffTheScreenIsNotMeasured() {
        let image = UIGraphicsImageRenderer(size: Self.size).image { _ in }
        let below = CGRect(x: 0, y: 500, width: 10, height: 10)
        XCTAssertNil(PixelContrast.ratio(in: image, at: below, windowWidth: Self.size.width))
    }
}
