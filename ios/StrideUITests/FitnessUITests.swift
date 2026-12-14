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
        let top = element("fitness.pmc", in: app)
        XCTAssertTrue(top.waitForExistence(timeout: Self.timeout))
        settle()
        try auditScreenful(app)
        // The Dynamic Type check on the top screenful only (see `restingChecks`).
        try AuditRules.audit(app, for: .dynamicType)
        // Then each screenful down to the zones at the bottom, once the scroll has come to rest. A swipe that no
        // longer moves the top card means the page is at its end, which has already been audited.
        var position = top.frame.minY
        for _ in 0..<Self.maxSwipes {
            app.swipeUp()
            settle()
            let next = top.frame.minY
            guard next < position - 1 else { break }
            position = next
            try auditScreenful(app)
        }
    }

    /// Audits the screenful at rest: first every check that leaves the page where it is, then the clipped-text check,
    /// which grows the page's text and shrinks it back, and so can leave the page scrolled elsewhere.
    @MainActor
    private func auditScreenful(_ app: XCUIApplication) throws {
        try AuditRules.audit(app, for: Self.restingChecks)
        try AuditRules.audit(app, for: .textClipped)
    }

    /// More swipes than the page has screenfuls, so the loop ends on a swipe that no longer moves the page.
    private static let maxSwipes = 12

    /// Every check but the two that grow the text: Dynamic Type and clipped text.
    ///
    /// Both grow the text and shrink it back, re-laying out the whole page as they go, and the page scrolls with it.
    /// Run 49211456892's screen recording shows it: in a mix of every check but Dynamic Type, the text grew to
    /// accessibility sizes mid-audit; higher up the page it came back to where it started, but at the end of the
    /// page it came back about 170 pt short of the end. The other checks in the same audit then measured a page that
    /// was moving or had moved, and failed on text that the screenshot shows dark on white: contrast on the
    /// calendar's title, its streak counts and the zones' 'Threshold', and "Potentially inaccessible text (no
    /// element)" for the heatmap's month, weekday and Less/More words, which the same checks passed at rest higher up
    /// the page. So those checks run first, on their own, on a page at rest, and the clipped-text check runs after
    /// them; the end of the page is audited once, as the next swipe would land there again. The Dynamic Type check
    /// runs once, on the top screenful before any scroll, where it passes; `FitnessSnapshotTests` covers every card
    /// at the largest accessibility size on iPhone and iPad.
    private static let restingChecks = XCUIAccessibilityAuditType.all.subtracting([.dynamicType, .textClipped])

    /// Lets a scroll come to rest: mid-scroll the audit measures text against the moving blur of the bars.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }
}
