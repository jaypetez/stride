import XCTest

/// Race pacing (IOS-142) on the simulator the scheme runs on, in demo mode on a pinned day, with a new half-marathon
/// plan: the race page leads to it, the target, the way to run it, the forecast and "ready" are kept, a stop leaves
/// only the stop, and it passes the accessibility audit on the iPhone and the iPad. The course file comes from the
/// system's file picker: `PacingTests` has it.
final class RacePacingUITests: XCTestCase {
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
    private func openPacing(in app: XCUIApplication) throws {
        app.open(try XCTUnwrap(URL(string: "stride://plan/race")))
        let open = element("race.open.pacing", in: app)
        XCTAssertTrue(open.waitForExistence(timeout: Self.timeout))
        tapOnPage(open, in: app)
        XCTAssertTrue(element("pacing.target", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func waitUntil(_ element: XCUIElement, _ format: String, _ value: String) {
        let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: format, value), object: element)
        XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: Self.timeout), .completed, element.label)
    }

    @MainActor
    func testTheTargetTheSplitsAndTheForecastCanBeChanged() throws {
        let app = launchPlan()
        try openPacing(in: app)
        let less = element("pacing.target.less", in: app)
        XCTAssertEqual(less.label, "One minute faster")
        tapOnPage(less, in: app)
        let own = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'the time you set'")).firstMatch
        XCTAssertTrue(own.waitForExistence(timeout: Self.timeout))
        let negative = element("pacing.strategy.negative", in: app)
        tapOnPage(negative, in: app)
        let isSelected = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "isSelected == true"), object: negative)
        XCTAssertEqual(XCTWaiter.wait(for: [isSelected], timeout: Self.timeout), .completed)

        tapOnPage(element("pacing.weather.add", in: app), in: app)
        let remove = element("pacing.weather.remove", in: app)
        XCTAssertTrue(remove.waitForExistence(timeout: Self.timeout))

        let ready = element("pacing.save", in: app)
        tapOnPage(ready, in: app)
        waitUntil(ready, "label == %@", "Splits ready")
        XCTAssertTrue(element("pacing.share.image", in: app).exists)
        XCTAssertTrue(element("pacing.share.text", in: app).exists)
    }

    @MainActor
    func testPacingPassesTheAccessibilityAudit() throws {
        let app = launchPlan()
        try openPacing(in: app)
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        for id in ["pacing.save", "pacing.share.text"] {
            scroll(to: element(id, in: app), in: app)
            settle()
            try AuditRules.audit(app, measuresContrast: true)
        }
    }

    /// A warning sign leaves only the stop, also on the page that was left open.
    @MainActor
    func testAStopIsAllThatIsLeft() throws {
        let app = launchPlan()
        try openPacing(in: app)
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
        // The race page has no way in to pacing under a stop, and no link opens it: the page left open turns into one.
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        XCTAssertTrue(element("race.stop", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["pacing.target", "pacing.splits", "pacing.band", "pacing.share.image", "pacing.share.text"] {
            XCTAssertFalse(element(id, in: app).exists, id)
        }
        settle()
        try AuditRules.audit(app, measuresContrast: true)
    }
}
