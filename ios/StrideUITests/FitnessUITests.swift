import XCTest

/// Fitness (IOS-044) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day:
/// every card appears, the range chips switch the charts, and the accessibility audit passes on each part of the
/// screen (iPhone and iPad runs).
final class FitnessUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchFitness() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        let tab = app.tabBars.buttons["Fitness"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.fitness"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Fitness")
            row.tap()
        }
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    func testDemoSeasonShowsEveryCard() {
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        let sixWeeks = element("fitness.range.SIX_WEEKS", in: app)
        XCTAssertTrue(sixWeeks.exists)
        sixWeeks.tap()
        XCTAssertTrue(sixWeeks.isSelected)
        for id in ["fitness.acwr", "fitness.restingHr", "fitness.intensity", "fitness.calendar", "fitness.zones"] {
            let card = element(id, in: app)
            var swipes = 0
            while !card.exists && swipes < 12 {
                app.swipeUp()
                swipes += 1
            }
            XCTAssertTrue(card.exists, id)
        }
    }

    @MainActor
    func testFitnessPassesTheAccessibilityAudit() throws {
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        // Audit each screenful from the top to the zones at the bottom, once the scroll has come to rest.
        for _ in 0..<8 {
            settle()
            try auditScreenful(app)
            app.swipeUp()
        }
    }

    /// Audits one screenful, with the Dynamic Type check on its own and last.
    ///
    /// That check grows the text and shrinks it back, and at the end of this long page the scroll view comes back
    /// short of its end (about 170 pt: the zones' last rows stay below the window in every later screenshot, swipe
    /// as the test may). The shared rules read each issue's frame after the audit, so in one combined audit text the
    /// contrast check measured under the navigation bar's glass at the end (the calendar card's title and subtitle,
    /// dark on white) was judged at its moved, clear position and failed. Running the other checks first keeps the
    /// frames where they were measured.
    @MainActor
    private func auditScreenful(_ app: XCUIApplication) throws {
        try AuditRules.audit(app, for: XCUIAccessibilityAuditType.all.subtracting(.dynamicType))
        try AuditRules.audit(app, for: .dynamicType)
    }

    /// Lets a scroll come to rest: mid-scroll the audit measures text against the moving blur of the bars.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }
}
