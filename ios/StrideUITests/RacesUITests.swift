import XCTest

/// Races & records (IOS-043) on the simulator the scheme runs on, in demo mode on a pinned day: Progress's Records view
/// (NAV-032) opens the screen, a race's "Not a race" stores the user's verdict and "Undo my choice" gives it back, an
/// answer brings the next question, and the screen passes the accessibility audit on the iPhone and the iPad.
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
        let page = app.descendants(matching: .any)["races.content"].firstMatch
        // The question and the records come first; the races further down are drawn once they are near.
        let actions = page.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'races.action.'"))
        for _ in 0..<Self.maxSwipes where !actions.firstMatch.exists {
            app.swipeUp()
        }
        let reject = actions.firstMatch
        XCTAssertTrue(reject.waitForExistence(timeout: Self.timeout), "the demo season has a detected race")
        XCTAssertTrue(reject.label.hasPrefix("Not a race"), reject.label)
        scrollIntoClearArea(reject, in: app)
        let identifier = reject.identifier
        reject.tap()
        // It moves under the button that shows what the runner said were no races.
        let toggle = app.buttons["progress.records.rejected"].firstMatch
        for _ in 0..<Self.maxSwipes where !toggle.exists {
            app.swipeUp()
        }
        XCTAssertTrue(toggle.waitForExistence(timeout: Self.timeout))
        scrollIntoClearArea(toggle, in: app)
        toggle.tap()
        let undo = app.buttons[identifier].firstMatch
        for _ in 0..<Self.maxSwipes where !undo.exists {
            app.swipeUp()
        }
        XCTAssertTrue(undo.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(undo.label.hasPrefix("Undo my choice"), undo.label)
        scrollIntoClearArea(undo, in: app)
        undo.tap()
        // Only this run: another test's "Not a race" may still be under the button, because the demo keeps it.
        let marked = app.buttons.matching(
            NSPredicate(format: "identifier == %@ AND label BEGINSWITH 'Undo my choice'", identifier))
        XCTAssertTrue(
            marked.firstMatch.waitForNonExistence(timeout: Self.timeout), "the run is still marked as not a race")
    }

    /// Answering "Was this a race?" brings the next question (IOS-131).
    @MainActor
    func testAnsweringBringsTheNextQuestion() {
        let app = launch()
        openRaces(in: app)
        let answer = app.buttons["progress.records.confirm.no"].firstMatch
        XCTAssertTrue(answer.waitForExistence(timeout: Self.timeout), "the demo season has runs to check")
        let count = app.staticTexts.matching(NSPredicate(format: "label ENDSWITH 'to check'")).firstMatch
        XCTAssertTrue(count.waitForExistence(timeout: Self.timeout))
        let before = count.label
        scrollIntoClearArea(answer, in: app)
        XCTAssertGreaterThanOrEqual(answer.frame.height, 44)
        answer.tap()
        expectation(for: NSPredicate(format: "label != %@", before), evaluatedWith: count)
        waitForExpectations(timeout: Self.timeout)
        XCTAssertTrue(answer.exists, "no next question")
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
