import UIKit
import XCTest

/// Fitness as the Progress hub (NAV-031) on the simulator the scheme runs on, in demo mode with the clock pinned to the
/// goldens' day: every metric appears with one spoken label, picking a day on the hero moves its numbers, a tile opens
/// its metric's page (pushed on iPhone, beside the hub on a wide iPad window) whose range switch and related tiles
/// work, and the accessibility audit passes on the hub and on a page (iPhone and iPad runs). The audit of the hub's
/// screenfuls below the first is quarantined (#838).
final class FitnessUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    /// The hero's three numbers, in its order.
    private static let heroNumbers = ["fitness", "fatigue", "form"]

    /// Every metric's identifier, in hub order: the hero's, then the tiles under it.
    private static let tiles =
        heroNumbers + [
            "loadRatio", "restingHr", "hrv", "sleep", "vdot", "racePrediction", "trainingPaces", "weeklyVolume",
            "intensity", "streak",
        ]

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
        // Progress opens on its Overview, the hub, in a fresh window (NAV-032).
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// The hub's tile of `metric`. On iPad the page beside the hub repeats some tiles as related ones, so the tile is
    /// looked up in the hub. On iPhone the hub is the screen's only element and takes the screen's identifier
    /// (`screen.fitness`) instead of `progress.hub`; a pushed page covers the hub there, so the screen will do.
    @MainActor
    private func hubTile(_ metric: String, in app: XCUIApplication) -> XCUIElement {
        let hub = element(Self.isPad ? "progress.hub" : "screen.fitness", in: app)
        return hub.descendants(matching: .any)["progress.tile.\(metric)"].firstMatch
    }

    /// Opens `metric`'s page from the hub and waits for it.
    @MainActor
    private func openPage(_ metric: String, in app: XCUIApplication) -> XCUIElement {
        let tile = hubTile(metric, in: app)
        XCTAssertTrue(tile.waitForExistence(timeout: Self.timeout), "no tile for \(metric)")
        scrollIntoView(tile, in: app)
        tile.tap()
        let range = element("metric.\(metric).range.3m", in: app)
        XCTAssertTrue(range.waitForExistence(timeout: 30), "\(metric)'s page did not open")
        return range
    }

    @MainActor
    func testDemoHubShowsEveryTile() throws {
        let app = launchFitness()
        XCTAssertTrue(hubTile("form", in: app).waitForExistence(timeout: Self.timeout))
        for id in Self.tiles {
            let tile = hubTile(id, in: app)
            var swipes = 0
            while !tile.exists && swipes < 12 {
                app.swipeUp()
                swipes += 1
            }
            XCTAssertTrue(tile.exists, id)
            // One control, one label: its name, value, status and change, never empty.
            XCTAssertFalse(tile.label.isEmpty, id)
        }
    }

    /// A tap on the hero's chart moves all three numbers to that day; a tap on the same day again brings today back.
    @MainActor
    func testPickingADayOnTheHeroMovesItsNumbers() {
        let app = launchFitness()
        XCTAssertTrue(hubTile("form", in: app).waitForExistence(timeout: Self.timeout))
        let chart = element("progress.hero.chart", in: app)
        XCTAssertTrue(chart.waitForExistence(timeout: 10))
        settle()
        func labels() -> [String] { Self.heroNumbers.map { hubTile($0, in: app).label } }
        let today = labels()
        let earlier = chart.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.4))
        earlier.tap()
        settle()
        for (before, now) in zip(today, labels()) {
            XCTAssertNotEqual(before, now)
        }
        earlier.tap()
        settle()
        XCTAssertEqual(labels(), today)
    }

    /// A tile opens its page; the range switch marks the chosen range; a related tile opens its own page.
    @MainActor
    func testTileOpensItsPageWithRangesAndRelatedTiles() {
        let app = launchFitness()
        let threeMonths = openPage("form", in: app)
        XCTAssertTrue(threeMonths.isSelected, "the page opens on 3 months")
        let fourWeeks = element("metric.form.range.4w", in: app)
        fourWeeks.tap()
        XCTAssertTrue(fourWeeks.isSelected)
        XCTAssertFalse(threeMonths.isSelected)

        let related = element("metric.form.related", in: app)
        scrollIntoView(related, in: app)
        let fitness = related.descendants(matching: .any)["progress.tile.fitness"].firstMatch
        XCTAssertTrue(fitness.exists, "Form's related tiles include Fitness")
        fitness.tap()
        XCTAssertTrue(element("metric.fitness.range.3m", in: app).waitForExistence(timeout: 30))
    }

    /// The top screenful, before any scroll: every check, Dynamic Type included (see `restingChecks`).
    @MainActor
    func testFitnessTopScreenfulPassesTheAccessibilityAudit() throws {
        let app = launchFitness()
        XCTAssertTrue(hubTile("form", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        try auditScreenful(app, skipUnattributedText: Self.isPad)
        try AuditRules.audit(app, for: .dynamicType)
    }

    /// A metric page's top screenful: the headline, the range switch and the chart. Contrast reports are measured: the
    /// audit failed the axis label "1.5" on the iPad, which its screenshot shows at 6.8:1 (run 52240229667).
    @MainActor
    func testMetricPagePassesTheAccessibilityAudit() throws {
        let app = launchFitness()
        _ = openPage("loadRatio", in: app)
        settle()
        try auditScreenful(app, skipUnattributedText: Self.isPad, measuresContrast: true)
    }

    /// IOS-129: the last tile opens the weeks on plan, a page without a range to look back over or a coach button.
    @MainActor
    func testWeeksOnPlanPassTheAccessibilityAudit() throws {
        let app = launchFitness()
        let tile = hubTile("streak", in: app)
        XCTAssertTrue(hubTile("form", in: app).waitForExistence(timeout: Self.timeout))
        scrollIntoView(tile, in: app)
        XCTAssertTrue(tile.label.hasPrefix("Weeks on plan, "), tile.label)
        tile.tap()
        XCTAssertTrue(element("metric.streak.methods", in: app).waitForExistence(timeout: 30))
        XCTAssertFalse(element("metric.streak.range.3m", in: app).exists)
        XCTAssertFalse(element("metric.streak.askCoach", in: app).exists)
        settle()
        try auditScreenful(app, skipUnattributedText: Self.isPad, measuresContrast: true)
    }

    /// Each screenful below the first, down to the last group of tiles, with the checks that hold on a scrolled page
    /// (as #842 restored them for the cards, #838): contrast reports are measured against the screen's pixels, and the
    /// checks that grow the text run on the top screenful only. A swipe that no longer moves the top tile means the
    /// page is at its end, already audited.
    @MainActor
    func testFitnessScrolledScreenfulsPassTheAccessibilityAudit() {
        let app = launchFitness()
        let top = hubTile("form", in: app)
        XCTAssertTrue(top.waitForExistence(timeout: Self.timeout))
        settle()
        var position = top.frame.minY
        for _ in 0..<Self.maxSwipes {
            app.swipeUp()
            settle()
            let next = top.frame.minY
            guard next < position - 1 else { break }
            auditRestingScreenful(app)
            position = top.frame.minY
        }
    }

    /// Audits a scrolled screenful's resting checks. At a few exact scroll positions an audit never finishes ("Audit
    /// failed to complete in time", PR #980's run 51045033083 on the hub), so one with no result runs again a few points
    /// further down (``XCUIApplication/nudgePage()``), at up to `positions` places, as ``auditEachType`` does.
    @MainActor
    private func auditRestingScreenful(_ app: XCUIApplication, positions: Int = 3) {
        for position in 1...positions {
            do {
                try AuditRules.audit(
                    app, for: Self.restingChecks, skipUnattributedText: Self.isPad, measuresContrast: true)
                return
            } catch {
                if position == positions || !AuditRules.isTimeout(error) {
                    XCTFail("The audit did not complete: \(error.localizedDescription)")
                    return
                } else {
                    app.nudgePage()
                }
            }
        }
    }

    /// Audits the screenful at rest: first every check that leaves the page where it is, then the clipped-text check,
    /// which grows the page's text and shrinks it back, and so can leave the page scrolled elsewhere.
    @MainActor
    private func auditScreenful(
        _ app: XCUIApplication, skipUnattributedText: Bool = false, measuresContrast: Bool = false
    ) throws {
        try AuditRules.audit(
            app, for: Self.restingChecks, skipUnattributedText: skipUnattributedText,
            measuresContrast: measuresContrast)
        try AuditRules.audit(app, for: .textClipped)
    }

    /// On iPad the audit reports "Potentially inaccessible text" without an element wherever a multi-column page
    /// rests; #842's probes (runs 49810676681 and 49878108650) showed it is a false alarm, so the audits skip those
    /// reports on iPad only (the hub reported it too, run 50244258618). The VDOT page's chart text is read back in
    /// `vdotTableOpensAndPassesTheAudit`.
    @MainActor
    private static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    /// More swipes than the page has screenfuls, so the loop ends on a swipe that no longer moves the page.
    private static let maxSwipes = 12

    /// The VDOT card's table (IOS-045) on the VDOT page, the chart's text alternative: "Show as table" opens it, its
    /// rows are accessibility elements VoiceOver reaches, and the audit passes on it.
    @MainActor
    func testVdotTableOpensAndPassesTheAudit() {
        let app = launchFitness()
        _ = openPage("vdot", in: app)
        let toggle = app.buttons["fitness.vdot.table"]
        scrollIntoView(toggle, in: app)
        XCTAssertEqual(toggle.label, "Show as table")
        toggle.tap()
        let rows = element("fitness.vdot.tableRows", in: app)
        XCTAssertTrue(rows.waitForExistence(timeout: 10))
        XCTAssertEqual(toggle.label, "Hide table")
        let header = rows.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Evidence"))
        XCTAssertTrue(header.firstMatch.exists, "the table's header row is an accessibility element")
        // On the iPhone the page's own chart had almost left the screen: only its dates showed, blurred behind the
        // clock, and the audit reported a text without an element (run 52240229667). The chart is one element, with
        // its middle above the screen by then, so it leaves the screen whole. Another test audits a chart at rest.
        let chart = element("metric.vdot.chart", in: app)
        for _ in 0..<8 where !Self.isPad && chart.exists && chart.frame.maxY > 0 {
            app.nudgePage()
        }
        settle()
        auditEachType(app, skipUnattributedText: Self.isPad)
    }

    /// Runs each check on its own: with the table open the page is long, and every resting check at once did not finish
    /// in time ("Audit failed to complete in time", run 49488649793). One that has no result runs again a few points
    /// further down (``XCUIApplication/nudgePage()``), at up to `positions` places. One that still cannot finish is
    /// named and the others still run. Low contrast that the screen's pixels disprove is not a failure (run
    /// 49988858202). Clipped text goes last, as it re-lays out the page (see `restingChecks`).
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
                    if position == positions || !AuditRules.isTimeout(error) {
                        XCTFail("The \(check.name) audit did not complete: \(error.localizedDescription)")
                        break
                    } else {
                        app.nudgePage()
                    }
                }
            }
        }
    }

    /// Swipes until `target` sits wholly between the navigation bar (or, on the hub, the Progress switch under it) and
    /// the tab bar (an element behind the floating tab bar still reports hittable), then lets the scroll settle.
    @MainActor
    private func scrollIntoView(_ target: XCUIElement, in app: XCUIApplication) {
        var top = app.navigationBars.firstMatch.frame.maxY
        let segment = app.buttons["progress.segment.overview"].firstMatch
        if segment.exists && segment.isHittable {
            // The switch's track and padding sit below its segments (NAV-032).
            top = max(top, segment.frame.maxY + 16)
        }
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
    /// was moving or had moved, and failed on text that the screenshot shows dark on white. So those checks run first,
    /// on their own, on a page at rest, and the clipped-text check runs after them. The Dynamic Type check runs once,
    /// on the top screenful before any scroll; `FitnessSnapshotTests` covers the hub and metric pages at the largest
    /// accessibility size on iPhone and iPad.
    private static let restingChecks = XCUIAccessibilityAuditType.all.subtracting([.dynamicType, .textClipped])

    /// Lets a scroll come to rest: mid-scroll the audit measures text against the moving blur of the bars.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }
}
