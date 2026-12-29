import XCTest

/// Race day and the days after it (IOS-144) on the simulator the scheme runs on. The demo starts again on every new day,
/// so this uses the runner's own database, empty but for a new half-marathon plan, and starts the app again on a later
/// pinned day. The plan is deleted at the end. `AfterRaceTests` and `AfterRaceSnapshotTests` have a check-in on these days.
final class RaceRecoveryUITests: XCTestCase {
    private static let timeout: TimeInterval = 90
    /// The form's own race day: twelve weeks after the day the plan is made on.
    private static let raceDay = "2027-03-04"

    @MainActor
    private func launch(on day: String) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            // The app remembers the demo of an earlier test.
            "-demoMode", "NO", "-StrideNow", "\(day)T09:40:00Z", "-StrideNoMapTiles",
        ]
        app.launch()
        return app
    }

    /// Makes a new half-marathon plan, in place of one an earlier test left.
    @MainActor
    private func makePlan(in app: XCUIApplication) {
        let form = element("plan.builder.hero", in: app)
        let content = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if content.exists {
            app.openPlanMenu(to: "plan.delete", timeout: Self.timeout).tap()
            let confirm = app.buttons["Delete"].firstMatch
            XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
            confirm.tap()
        }
        XCTAssertTrue(form.waitForExistence(timeout: Self.timeout))
        let half = element("plan.goal.half", in: app)
        tapOnPage(half, in: app)
        let create = element("plan.create", in: app)
        scroll(to: create, in: app)
        app.scrollIntoClearArea(create)
        app.tapWhenEnabled(create, timeout: Self.timeout)
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
    }

    /// Taps something on a page, clear of the tab bar. A sheet has no bar under it: ``scroll(to:in:)`` is enough there.
    @MainActor
    private func tapOnPage(_ target: XCUIElement, in app: XCUIApplication) {
        scroll(to: target, in: app)
        app.scrollIntoClearArea(target)
        target.tap()
    }

    /// Lets a scroll or a push come to rest: an audit started before that measures moving text.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    private func deletePlan(in app: XCUIApplication) throws {
        // From the race page a tap on the Plan tab only goes back to where it was.
        app.open(try XCTUnwrap(URL(string: "stride://plan")))
        XCTAssertTrue(element("screen.plan", in: app).waitForExistence(timeout: Self.timeout))
        app.openPlanMenu(to: "plan.delete", timeout: Self.timeout).tap()
        let confirm = app.buttons["Delete"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        confirm.tap()
        XCTAssertTrue(element("plan.builder.hero", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// Opens the race page on how the race went. An earlier run of this test may have left an answer for the same day.
    @MainActor
    private func openAsking(in app: XCUIApplication) throws {
        app.open(try XCTUnwrap(URL(string: "stride://race")))
        XCTAssertTrue(element("race.over", in: app).waitForExistence(timeout: Self.timeout))
        let change = element("race.outcome.change", in: app)
        if change.exists { tapOnPage(change, in: app) }
        XCTAssertTrue(element("race.outcome.finished", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheGentleDaysFollowTheAnswer() throws {
        var app = launch(on: "2026-12-10")
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        makePlan(in: app)
        app.terminate()

        app = launch(on: "2027-03-06")
        try openAsking(in: app)
        settle()
        try AuditRules.audit(app, measuresContrast: true)

        tapOnPage(element("race.outcome.finished", in: app), in: app)
        XCTAssertTrue(element("race.recovery", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        let leave = element("race.recovery.off", in: app)
        tapOnPage(leave, in: app)
        let back = element("race.recovery.on", in: app)
        XCTAssertTrue(back.waitForExistence(timeout: Self.timeout))
        tapOnPage(back, in: app)
        XCTAssertTrue(leave.waitForExistence(timeout: Self.timeout))

        let change = element("race.outcome.change", in: app)
        scroll(to: change, in: app)
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        tapOnPage(change, in: app)
        XCTAssertTrue(element("race.outcome.not_started", in: app).waitForExistence(timeout: Self.timeout))
        try deletePlan(in: app)
    }

    /// A finish that was tapped too early is taken back on the race page, and the race clock goes on.
    @MainActor
    func testAWrongFinishIsTakenBack() throws {
        var app = launch(on: "2026-12-10")
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        makePlan(in: app)
        app.terminate()

        app = launch(on: Self.raceDay)
        let day = try XCTUnwrap(URL(string: "stride://plan/race/day"))
        app.open(day)
        let live = element("raceday.live", in: app)
        XCTAssertTrue(live.waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        tapOnPage(element("raceday.start", in: app), in: app)
        let finish = element("raceday.finish", in: app)
        XCTAssertTrue(finish.waitForExistence(timeout: Self.timeout))
        tapOnPage(finish, in: app)
        let confirm = element("raceday.finish.confirm", in: app)
        XCTAssertTrue(confirm.waitForExistence(timeout: 30))
        confirm.tap()

        let change = element("race.outcome.change", in: app)
        XCTAssertTrue(element("race.over", in: app).waitForExistence(timeout: Self.timeout))
        tapOnPage(change, in: app)
        XCTAssertTrue(element("race.hero", in: app).waitForExistence(timeout: Self.timeout))
        app.open(day)
        XCTAssertTrue(live.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(finish.waitForExistence(timeout: Self.timeout))
        try deletePlan(in: app)
    }
}
