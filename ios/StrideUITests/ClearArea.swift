import XCTest

extension XCUIApplication {
    /// How much of the lower edge the home indicator takes in a window without a tab bar.
    private static let homeIndicator: CGFloat = 24

    /// Drags the content up, a third of the window at a time, until `element` lies clear of the tab bar (or of the
    /// window's lower edge on iPad): `isHittable` is already true under the tab bar, where a tap selects a tab. `page`
    /// is the column to drag when it does not reach the middle of the window.
    ///
    /// The last button of a page rests closer to the bar than the bar's edge effect, and cannot scroll higher. That is
    /// enough for a tap, so this fails only for an element that is still under the bar. Not for one in a sheet.
    @MainActor
    func scrollIntoClearArea(
        _ element: XCUIElement, on page: XCUIElement? = nil, file: StaticString = #filePath, line: UInt = #line
    ) {
        let window = windows.firstMatch
        let area = window.frame
        let tabBar = tabBars.firstMatch
        let edge = tabBar.exists ? tabBar.frame.minY : area.maxY - Self.homeIndicator
        let clear = tabBar.exists ? edge - AuditRules.edgeEffect : edge
        let column = (page?.frame.midX ?? area.midX) - area.minX
        let origin = window.coordinate(withNormalizedOffset: .zero)
        let start = origin.withOffset(CGVector(dx: column, dy: area.height * 0.6))
        let end = origin.withOffset(CGVector(dx: column, dy: area.height * 0.3))
        for _ in 0..<12 where element.frame.maxY > clear {
            let before = element.frame.maxY
            start.press(forDuration: 0.1, thenDragTo: end)
            if element.frame.maxY == before { break }
        }
        XCTAssertLessThanOrEqual(
            element.frame.maxY, edge, "\(element.identifier) is still under the lower edge", file: file, line: line)
    }
}
