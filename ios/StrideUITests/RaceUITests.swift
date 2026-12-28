import XCTest

/// The race page (IOS-141) on the simulator the scheme runs on, in demo mode on a pinned day, with a new half-marathon
/// plan: it opens from the plan, from You and from its link, a stop leaves only the stop, and it passes the
/// accessibility audit on the iPhone and the iPad.
final class RaceUITests: XCTestCase {
    private static let timeout: TimeInterval = 90

    /// Launches the demo with a new race plan, on the Plan tab.
    @MainActor
    private func launchPlan() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z", "-StrideNoMapTiles",
        ]
        app.launch()
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        makePlan(in: app)
        return app
    }

    /// The demo keeps a plan between launches on the same day: a new one takes its place, without earlier marks.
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
    func testThePlanAndYouLeadToTheRace() {
        let app = launchPlan()
        let open = element("plan.race", in: app)
        tapOnPage(open, in: app)
        XCTAssertTrue(element("race.hero", in: app).waitForExistence(timeout: Self.timeout))
        let prediction = element("race.prediction", in: app)
        XCTAssertTrue(prediction.label.hasPrefix("You could finish in"), prediction.label)
        // Its page is in the app; those of pacing, race week and fuel are not yet.
        let races = element("race.todo.fitness_check", in: app)
        tapOnPage(races, in: app)
        XCTAssertTrue(element("screen.races", in: app).waitForExistence(timeout: Self.timeout))
        app.openDestination("You", id: "you", timeout: Self.timeout)
        let fromYou = element("you.goal.open", in: app)
        XCTAssertTrue(fromYou.waitForExistence(timeout: Self.timeout))
        tapOnPage(fromYou, in: app)
        XCTAssertTrue(element("race.hero", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheRacePassesTheAccessibilityAudit() throws {
        let app = launchPlan()
        app.open(try XCTUnwrap(URL(string: "stride://plan/race")))
        XCTAssertTrue(element("race.hero", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        let list = element("race.todo.goal_time", in: app)
        scroll(to: list, in: app)
        settle()
        try AuditRules.audit(app, measuresContrast: true)
    }

    /// A warning sign leaves only the stop, also when a link opens the page.
    @MainActor
    func testAStopIsAllThatIsLeft() throws {
        let app = launchPlan()
        app.openDestination("Today", id: "today", timeout: Self.timeout)
        let open = element("today.checkin", in: app)
        XCTAssertTrue(open.waitForExistence(timeout: Self.timeout))
        tapOnPage(open, in: app)
        let cardiac = element("checkin.option.cardiac", in: app)
        XCTAssertTrue(cardiac.waitForExistence(timeout: 30))
        cardiac.tap()
        let submit = element("checkin.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("checkin.hold.cleared", in: app).waitForExistence(timeout: Self.timeout))
        // A page opened under the sheet cannot be read.
        let close = element("checkin.close", in: app)
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 30))
        app.open(try XCTUnwrap(URL(string: "stride://race")))
        XCTAssertTrue(element("race.stop", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["race.hero", "race.prediction", "race.goal", "race.checklist"] {
            XCTAssertFalse(element(id, in: app).exists, id)
        }
        settle()
        try AuditRules.audit(app)
    }
}
