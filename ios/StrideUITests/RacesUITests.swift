import XCTest

/// Races & records (IOS-043) on the simulator the scheme runs on, in demo mode on a pinned day: Progress's Records view
/// (NAV-032) opens the screen, a race's "Not a race" stores the user's verdict and "Undo my choice" gives it back, and
/// the screen passes the accessibility audit on the iPhone and the iPad.
final class RacesUITests: XCTestCase {
    private static let timeout: TimeInterval = 30
    private static let maxSwipes = 12

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func openRaces(in app: XCUIApplication) {
        let tab = app.tabBars.buttons["Progress"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.progress"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no tab or sidebar row for Progress")
            row.tap()
        }
        let segment = app.buttons["progress.segment.records"].firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: Self.timeout), "no Records segment in Progress")
        segment.tap()
        let content = app.descendants(matching: .any)["races.content"].firstMatch
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout), "the demo season has races and records")
    }

    @MainActor
    func testRejectingARaceCanBeUndone() {
        let app = launch()
        openRaces(in: app)
        let reject = app.buttons["Not a race"].firstMatch
        XCTAssertTrue(reject.waitForExistence(timeout: Self.timeout), "the demo season has a detected race")
        // The records come first: scroll the first race's button clear of the tab bar, which covers it otherwise.
        scrollIntoClearArea(reject, in: app)
        let identifier = reject.identifier
        reject.tap()
        let undo = app.buttons[identifier].firstMatch
        XCTAssertTrue(undo.waitForExistence(timeout: Self.timeout))
        let undone = NSPredicate(format: "label == %@", "Undo my choice")
        expectation(for: undone, evaluatedWith: undo)
        waitForExpectations(timeout: Self.timeout)
        scrollIntoClearArea(undo, in: app)
        undo.tap()
        let again = NSPredicate(format: "label == %@", "Not a race")
        expectation(for: again, evaluatedWith: app.buttons[identifier].firstMatch)
        waitForExpectations(timeout: Self.timeout)
    }

    /// Drags the content up, a third of the window at a time, until `element` lies wholly above the tab bar (or the
    /// window's bottom edge on iPad): `isHittable` is already true under the tab bar, where a tap selects a tab.
    @MainActor
    private func scrollIntoClearArea(_ element: XCUIElement, in app: XCUIApplication) {
        let window = app.windows.firstMatch.frame
        let tabBar = app.tabBars.firstMatch
        let bottom = (tabBar.exists ? tabBar.frame.minY : window.maxY - AuditRules.bottomEdge) - AuditRules.edgeEffect
        let start = app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
        let end = app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3))
        for _ in 0..<Self.maxSwipes where element.frame.maxY > bottom {
            start.press(forDuration: 0.1, thenDragTo: end)
        }
        XCTAssertLessThanOrEqual(element.frame.maxY, bottom, "\(element.identifier) is still under the tab bar")
    }

    @MainActor
    func testRacesPassesTheAccessibilityAudit() throws {
        let app = launch()
        openRaces(in: app)
        try AuditRules.audit(app)
    }
}
