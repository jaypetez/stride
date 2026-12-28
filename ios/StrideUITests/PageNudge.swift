import XCTest

extension XCUIApplication {
    /// Scrolls the page a few points with a short, slow drag that ends at rest, so it does not coast. At a few exact
    /// scroll positions an audit never finishes ("Audit failed to complete in time"), and a few points further on it
    /// does (runs 49726655324 and 49732001771). On the iPad the drag starts well inside the page: the sidebar covers
    /// the leading margin, and a drag in the trailing one does not scroll (run 49795454217).
    @MainActor
    func nudgePage() {
        let onPhone = tabBars.firstMatch.exists
        let startX = onPhone ? 6 : windows.firstMatch.frame.width * 0.7
        let start = coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: startX, dy: 500))
        let end = start.withOffset(CGVector(dx: 0, dy: onPhone ? -18 : -40))
        start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.3)
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    /// Whether a tap on `target` lands on it. The iPad's check-in sheet ends half way down the screen, and a target
    /// with only its top above that edge still counts as hittable: the tap in its middle lands on the page behind,
    /// which closes the sheet (run 52252008610).
    @MainActor
    func canTap(_ target: XCUIElement) -> Bool {
        guard target.exists, target.isHittable else { return false }
        let sheet = descendants(matching: .any)["checkin.sheet"].firstMatch
        return !sheet.exists || target.frame.midY <= sheet.frame.maxY - 24
    }
}
