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
        settle()
        // The top screenful, the one place the Dynamic Type check runs (see `pageChecks`).
        try AuditRules.audit(app, for: Self.pageChecks)
        try AuditRules.audit(app, for: .dynamicType)
        // Then each screenful down to the zones at the bottom, once the scroll has come to rest.
        for _ in 0..<7 {
            app.swipeUp()
            settle()
            try AuditRules.audit(app, for: Self.pageChecks)
        }
    }

    /// Every check but Dynamic Type, for the screenfuls below the top.
    ///
    /// The Dynamic Type check grows the text and shrinks it back. Run near the end of this long page, it leaves the
    /// scroll view about 170 pt short of its end, and every audit at the end after it failed on text that the
    /// screenshot shows dark on white at the reported frames, which the same audit passed higher up the page:
    /// contrast on the calendar's title and subtitle, the streak tiles' labels and counts and the zones'
    /// 'Threshold', and "Potentially inaccessible text (no element)" for the heatmap's month, weekday and Less/More
    /// words, eleven per audit. Those audits measured the page at another scroll position than the one they reported.
    /// The run's screen recording shows why: each audit started at the end of the page, with the calendar's title
    /// under the navigation bar's glass, then scrolled the page itself and left it about 170 pt higher, where the
    /// element frames and the screenshot are read. `AuditRules` now also judges each issue by the frames it snapshots
    /// before the audit (`Layout.framesBefore`). The Dynamic Type check still runs once, on the top screenful before
    /// any scroll, where it passes; `FitnessSnapshotTests` covers every card at the largest accessibility size on
    /// iPhone and iPad.
    private static let pageChecks = XCUIAccessibilityAuditType.all.subtracting(.dynamicType)

    /// Lets a scroll come to rest: mid-scroll the audit measures text against the moving blur of the bars.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }
}
