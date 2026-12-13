import XCTest

/// Today (IOS-041) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day: every
/// card appears, the last run opens the run, and the accessibility audit passes on each part of the screen (iPhone and
/// iPad runs).
final class TodayUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        let tab = app.tabBars.buttons["Today"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.today"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Today")
            row.tap()
        }
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// Swipes up until `element` exists, at most a dozen times.
    @MainActor
    private func scroll(to element: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !element.exists && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
    }

    @MainActor
    func testDemoSeasonShowsEveryCard() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["today.readiness", "today.nextWorkout", "today.lastRun", "today.week", "today.wellness"] {
            let card = element(id, in: app)
            scroll(to: card, in: app)
            XCTAssertTrue(card.exists, id)
        }
    }

    @MainActor
    func testLastRunOpensTheRun() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        let lastRun = element("today.lastRun", in: app)
        scroll(to: lastRun, in: app)
        XCTAssertTrue(lastRun.exists)
        lastRun.tap()
        XCTAssertTrue(element("screen.run", in: app).waitForExistence(timeout: 30))
    }

    /// Audits each screenful from the sync status at the top to wellness at the bottom with the shared feature
    /// rules (`AuditRules`), once each scroll has come to rest.
    @MainActor
    func testTodayPassesTheAccessibilityAudit() throws {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        for _ in 0..<6 {
            // Dynamic Type on its own: Today's cards re-lay out at every size it tries, and in one audit with the
            // other checks that runs past the audit's time limit ("Audit failed to complete in time").
            try AuditRules.audit(app, for: XCUIAccessibilityAuditType.all.subtracting(.dynamicType))
            try AuditRules.audit(app, for: .dynamicType)
            app.swipeUp()
            settle()
        }
    }

    /// Lets a swipe's scroll come to rest: an audit started while the content still coasts never completes ("Audit
    /// failed to complete in time").
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }
}
