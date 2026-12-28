import XCTest

/// Races & records (IOS-043) on the simulator the scheme runs on, in demo mode on a pinned day: Progress's Records view
/// (NAV-032) opens the screen, a race's "Not a race" stores the user's verdict and "Undo my choice" gives it back, and
/// the screen passes the accessibility audit on the iPhone and the iPad.
final class RacesUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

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
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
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
        app.scrollIntoClearArea(reject)
        let identifier = reject.identifier
        reject.tap()
        let undo = app.buttons[identifier].firstMatch
        XCTAssertTrue(undo.waitForExistence(timeout: Self.timeout))
        let undone = NSPredicate(format: "label == %@", "Undo my choice")
        expectation(for: undone, evaluatedWith: undo)
        waitForExpectations(timeout: Self.timeout)
        app.scrollIntoClearArea(undo)
        undo.tap()
        let again = NSPredicate(format: "label == %@", "Not a race")
        expectation(for: again, evaluatedWith: app.buttons[identifier].firstMatch)
        waitForExpectations(timeout: Self.timeout)
    }

    @MainActor
    func testRacesPassesTheAccessibilityAudit() throws {
        let app = launch()
        openRaces(in: app)
        try AuditRules.audit(app)
    }
}
