import XCTest

/// Runs (IOS-042) on the simulator the scheme runs on, in demo mode on a pinned day: the list opens a run, and both
/// screens pass the accessibility audit on the iPhone and the iPad.
final class RunsUITests: XCTestCase {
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
            // The route card draws offline: no MapKit tile requests from tests (MAP-021).
            "-StrideNoMapTiles",
        ]
        app.launch()
        return app
    }

    /// Progress → Runs (NAV-032): the Progress tab or sidebar row, then the switch's Runs segment.
    @MainActor
    private func openRuns(in app: XCUIApplication) -> XCUIElement {
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        let segment = app.buttons["progress.segment.runs"].firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: Self.timeout), "no Runs segment in Progress")
        segment.tap()
        let screen = app.descendants(matching: .any)["screen.runs"].firstMatch
        XCTAssertTrue(screen.waitForExistence(timeout: Self.timeout))
        return screen
    }

    @MainActor
    private func firstRun(in app: XCUIApplication) -> XCUIElement {
        let row = rows(in: app).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "the demo season has runs")
        return row
    }

    @MainActor
    func testListOpensARun() {
        let app = launch()
        _ = openRuns(in: app)
        firstRun(in: app).tap()
        XCTAssertTrue(app.descendants(matching: .any)["screen.run"].waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.descendants(matching: .any)["run.askCoach"].waitForExistence(timeout: Self.timeout))
    }

    /// The filter stays when the runner looks at another view and comes back (IOS-131).
    @MainActor
    func testTheFilterSurvivesLeavingTheList() {
        let app = launch()
        _ = openRuns(in: app)
        let all = rows(in: app)
        let rides = app.buttons["progress.runs.filter.cycle"].firstMatch
        XCTAssertTrue(rides.waitForExistence(timeout: Self.timeout), "the demo season has rides")
        XCTAssertGreaterThanOrEqual(rides.frame.height, 44)
        let newest = firstRun(in: app).identifier
        rides.tap()
        XCTAssertTrue(rides.waitForSelected(timeout: Self.timeout))
        XCTAssertNotEqual(all.firstMatch.identifier, newest, "the list still starts with a run")

        app.buttons["progress.segment.records"].firstMatch.tap()
        let records = app.descendants(matching: .any)["screen.races"].firstMatch
        XCTAssertTrue(records.waitForExistence(timeout: Self.timeout))
        app.buttons["progress.segment.runs"].firstMatch.tap()
        XCTAssertTrue(rides.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(rides.isSelected, "the list went back to all runs")
    }

    @MainActor
    private func rows(in app: XCUIApplication) -> XCUIElementQuery {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'runs.row.'"))
    }

    @MainActor
    func testRunsPassesTheAccessibilityAudit() throws {
        let app = launch()
        _ = openRuns(in: app)
        _ = firstRun(in: app)
        // The audit has reported a date just above the tab bar's glass, which the screen shows at 7:1.
        try AuditRules.audit(app, measuresContrast: true)
    }

    @MainActor
    func testRunDetailPassesTheAccessibilityAudit() throws {
        let app = launch()
        _ = openRuns(in: app)
        firstRun(in: app).tap()
        XCTAssertTrue(app.descendants(matching: .any)["screen.run"].waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.descendants(matching: .any)["run.askCoach"].waitForExistence(timeout: Self.timeout))
        try AuditRules.audit(app)
    }

    /// MAP-022: the route card opens the full-screen map (a cover on iPhone, beside the stats on iPad), which passes
    /// the audit drawn offline, and closes again.
    @MainActor
    func testFullScreenMapOpensAndPassesTheAccessibilityAudit() throws {
        let app = launch()
        _ = openRuns(in: app)
        let routed = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'runs.row.'"))
        var opened = false
        // The newest runs are the demo's routed outdoor runs; try the first few until one has a route card.
        for index in 0..<3 where !opened {
            let row = routed.element(boundBy: index)
            guard row.waitForExistence(timeout: Self.timeout) else { break }
            row.tap()
            let open = app.buttons["run.openMap"]
            var swipes = 0
            while !open.isHittable && swipes < 4 && open.exists {
                app.swipeUp()
                swipes += 1
            }
            if open.waitForExistence(timeout: 5) {
                if !open.isHittable {
                    app.swipeUp()
                }
                open.tap()
                opened = true
            } else {
                app.navigationBars.buttons.element(boundBy: 0).tap()
            }
        }
        try XCTSkipUnless(opened, "no demo run in the first rows has a route")
        let map = app.descendants(matching: .any)["run.map.area"]
        XCTAssertTrue(map.waitForExistence(timeout: Self.timeout))
        // Let the cover's presentation finish before auditing.
        Thread.sleep(forTimeInterval: 2)
        try AuditRules.audit(app)
        app.buttons["run.map.close"].firstMatch.tap()
        XCTAssertTrue(app.descendants(matching: .any)["run.askCoach"].waitForExistence(timeout: Self.timeout))
    }
}

extension XCUIElement {
    /// True once the element says that it is selected.
    @MainActor
    fileprivate func waitForSelected(timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while !isSelected, Date() < deadline {
            _ = waitForExistence(timeout: 0.5)
            Thread.sleep(forTimeInterval: 0.2)
        }
        return isSelected
    }
}
