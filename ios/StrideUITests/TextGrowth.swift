import XCTest

/// The Dynamic Type check for a page the audit cannot judge (#1207). On the iPad the audit sometimes fails every text
/// of a sheet at once (runs 51968362955, 52008917751 and 52258363767), while the recordings show them all growing at
/// each size it set. Such a test audits everything else, opens the page at two text sizes and compares its texts here.
enum TextGrowth {
    /// Every audit check but Dynamic Type.
    static let otherChecks: XCUIAccessibilityAuditType = [
        .contrast, .elementDetection, .hitRegion, .sufficientElementDescription, .trait, .textClipped,
    ]

    /// The area of every text and button on the scroll view that holds the button (or `type`) `id`, by label. An area, as a short
    /// text grows both ways and one that wraps grows down. The navigation bar's own texts are the system's.
    @MainActor
    static func areas(
        around id: String, _ type: XCUIElement.ElementType = .button, in app: XCUIApplication
    ) throws -> [String: CGFloat] {
        var areas: [String: CGFloat] = [:]
        func collect(_ element: any XCUIElementSnapshot) {
            let isText = element.elementType == .staticText || element.elementType == .button
            if isText, !element.label.isEmpty {
                // A button and the text in it can share a label: the text, the smaller one, says more.
                let area = element.frame.width * element.frame.height
                areas[element.label] = min(areas[element.label] ?? area, area)
            }
            for child in element.children { collect(child) }
        }
        collect(try app.scrollViews.containing(type, identifier: id).firstMatch.snapshot())
        return areas
    }

    /// Every text of `standard` is larger in `grown`, and the `expected` ones were measured.
    @MainActor
    static func check(_ expected: [String], from standard: [String: CGFloat], to grown: [String: CGFloat]) throws {
        for text in expected {
            XCTAssertTrue(standard.keys.contains { $0.contains(text) }, "'\(text)' was not measured")
        }
        for (label, area) in standard {
            let after = try XCTUnwrap(grown[label], "'\(label)' is missing at the larger text size")
            XCTAssertGreaterThan(after, area * 1.1, "'\(label)' does not grow with the text size")
        }
    }
}
