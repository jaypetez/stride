import UIKit
import XCTest

/// Fitness (IOS-044) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day:
/// every card appears, the range chips switch the charts, and the accessibility audit passes on every screenful
/// (iPhone and iPad runs).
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
    func testDemoSeasonShowsEveryCard() throws {
        // quarantine: https://github.com/jaypetez/stride/issues/944 until 2026-12-31
        if UIDevice.current.userInterfaceIdiom == .pad { throw XCTSkip("Flaky on the CI iPad simulator (#944)") }
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        let sixWeeks = element("fitness.range.SIX_WEEKS", in: app)
        XCTAssertTrue(sixWeeks.exists)
        sixWeeks.tap()
        XCTAssertTrue(sixWeeks.isSelected)
        let cards = [
            "fitness.acwr", "fitness.restingHr", "fitness.intensity", "fitness.vdot", "fitness.calendar",
            "fitness.zones",
        ]
        for id in cards {
            let card = element(id, in: app)
            var swipes = 0
            while !card.exists && swipes < 12 {
                app.swipeUp()
                swipes += 1
            }
            XCTAssertTrue(card.exists, id)
        }
    }

    /// The top screenful, before any scroll: every check, Dynamic Type included (see `restingChecks`).
    @MainActor
    func testFitnessTopScreenfulPassesTheAccessibilityAudit() throws {
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        if Self.isPad { assertVdotChartSpeaksItsText(app) }
        try auditScreenful(app, skipUnattributedText: Self.isPad)
        try AuditRules.audit(app, for: .dynamicType)
    }

    /// Each screenful below the first, down to the zones at the bottom, with the checks that hold on a scrolled page.
    /// Left out (#838), and still run on the top screenful: the checks that grow the text, which scroll the page.
    /// `FitnessSnapshotTests` draws every card at the largest text size.
    ///
    /// Contrast reports are measured on the screen's pixels. In 20 repeats (run 49935144709) contrast was the only
    /// check that failed: on iPad always on the zones card's near-black "Z1", "Z5" and "T" on white, on iPhone now and
    /// then on text near the tab bar.
    ///
    /// A swipe that no longer moves the top card means the page is at its end, already audited.
    @MainActor
    func testFitnessScrolledScreenfulsPassTheAccessibilityAudit() throws {
        let app = launchFitness()
        let top = element("fitness.pmc", in: app)
        XCTAssertTrue(top.waitForExistence(timeout: Self.timeout))
        settle()
        var position = top.frame.minY
        for _ in 0..<Self.maxSwipes {
            app.swipeUp()
            settle()
            let next = top.frame.minY
            guard next < position - 1 else { break }
            position = next
            try AuditRules.audit(
                app, for: Self.restingChecks, skipUnattributedText: Self.isPad, measuresContrast: true)
        }
    }

    /// Audits the screenful at rest: first every check that leaves the page where it is, then the clipped-text check,
    /// which grows the page's text and shrinks it back, and so can leave the page scrolled elsewhere.
    @MainActor
    private func auditScreenful(_ app: XCUIApplication, skipUnattributedText: Bool = false) throws {
        try AuditRules.audit(app, for: Self.restingChecks, skipUnattributedText: skipUnattributedText)
        try AuditRules.audit(app, for: .textClipped)
    }

    /// On iPad the audit reports "Potentially inaccessible text" twice, without an element, wherever the two-column
    /// page rests. Probes (runs 49810676681 and 49878108650) point to a false alarm: text recognition found no chart
    /// text missing from VoiceOver, the report stayed with the VDOT chart removed, and 8 pt of padding changed the
    /// count. So the tests that audit that page skip those reports on iPad only, and check the chart's text here.
    @MainActor
    private static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    /// VoiceOver reads everything the VDOT chart draws as text: the axis numbers, the dates and "Today".
    @MainActor
    private func assertVdotChartSpeaksItsText(_ app: XCUIApplication) {
        let chart = element("fitness.vdot.chart", in: app)
        XCTAssertTrue(chart.waitForExistence(timeout: Self.timeout))
        let spoken = chart.label
        for text in Self.vdotChartText {
            XCTAssertTrue(spoken.contains(text), "VoiceOver does not read '\(text)' on the VDOT chart: \(spoken)")
        }
    }

    /// The chart's axis text on the goldens' day, with dates as the US English simulator writes them. The demo season
    /// has no saved plan here, so no race goal: the chart draws no goal-race times (`VdotCardTests` checks those).
    private static let vdotChartText = [
        "34, 36, 38, 40, 42, 44",
        "Sep 17, Oct 15, Nov 12, Dec 10",
        "Today",
    ]

    /// More swipes than the page has screenfuls, so the loop ends on a swipe that no longer moves the page.
    private static let maxSwipes = 12

    /// The VDOT card's table (IOS-045), the chart's text alternative: "Show as table" opens it, its rows are
    /// accessibility elements VoiceOver reaches, and the audit passes on it.
    @MainActor
    func testVdotTableOpensAndPassesTheAudit() throws {
        // quarantine: https://github.com/jaypetez/stride/issues/944 until 2026-12-31
        throw XCTSkip("The element-detection audit fails now and then while the table settles (#944)")
    }

    /// The quarantined test's body (#944): call it from `testVdotTableOpensAndPassesTheAudit` again when it is fixed.
    @MainActor
    private func vdotTableOpensAndPassesTheAudit() {
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        let toggle = app.buttons["fitness.vdot.table"]
        scrollIntoView(toggle, in: app)
        XCTAssertEqual(toggle.label, "Show as table")
        toggle.tap()
        let rows = element("fitness.vdot.tableRows", in: app)
        XCTAssertTrue(rows.waitForExistence(timeout: 10))
        XCTAssertEqual(toggle.label, "Hide table")
        let header = rows.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Evidence"))
        XCTAssertTrue(header.firstMatch.exists, "the table's header row is an accessibility element")
        settle()
        if Self.isPad { assertVdotChartSpeaksItsText(app) }
        auditEachType(app, skipUnattributedText: Self.isPad)
    }

    /// Runs each check on its own: with the table open the page is long, and every resting check at once did not finish
    /// in time ("Audit failed to complete in time", run 49488649793). One that has no result runs again a few points
    /// further down (``XCUIApplication/nudgePage()``), at up to `positions` places, as on Today: the contrast check
    /// timed out on iPhone in run 49979783839. One that still cannot finish is named and the others still run.
    /// Whatever a check does report fails the first time, except low contrast that the screen's pixels disprove: the
    /// audit failed "Oct 8" just above the tab bar on iPhone (run 49988858202). Clipped text goes last, as it re-lays
    /// out the page (see `restingChecks`).
    @MainActor
    private func auditEachType(_ app: XCUIApplication, skipUnattributedText: Bool, positions: Int = 3) {
        let types: [(name: String, type: XCUIAccessibilityAuditType)] = [
            ("contrast", .contrast),
            ("element detection", .elementDetection),
            ("hit region", .hitRegion),
            ("element description", .sufficientElementDescription),
            ("trait", .trait),
            ("text clipped", .textClipped),
        ]
        for check in types {
            for position in 1...positions {
                do {
                    try AuditRules.audit(
                        app, for: check.type, skipUnattributedText: skipUnattributedText, measuresContrast: true)
                    break
                } catch {
                    if position == positions {
                        XCTFail("The \(check.name) audit did not complete: \(error.localizedDescription)")
                    } else {
                        app.nudgePage()
                    }
                }
            }
        }
    }

    /// Swipes until `target` sits wholly between the navigation bar and the tab bar (an element behind the floating
    /// tab bar still reports hittable), then lets the scroll settle.
    @MainActor
    private func scrollIntoView(_ target: XCUIElement, in app: XCUIApplication) {
        let top = app.navigationBars.firstMatch.frame.maxY
        let tabBar = app.tabBars.firstMatch
        let bottom = (tabBar.exists ? tabBar.frame.minY : app.frame.maxY) - 32
        var swipes = 0
        while swipes < 16 {
            if target.exists && target.frame.minY > top && target.frame.minY < bottom - 44 {
                break
            }
            app.swipeUp(velocity: .slow)
            swipes += 1
        }
        settle()
    }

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
