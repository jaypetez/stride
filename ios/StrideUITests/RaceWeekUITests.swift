import XCTest

/// Race week (IOS-143) on the simulator the scheme runs on, in demo mode on a pinned day, with a new half-marathon plan:
/// it opens from its link, the start time and the checklist are kept, a stop leaves only the stop, and it passes the
/// accessibility audit on the iPhone and the iPad. The demo starts again on every new day, so its plan never reaches race
/// day: `RaceClockTests` and `RaceWeekSnapshotTests` have the clock.
final class RaceWeekUITests: XCTestCase {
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
    private func openWeek(in app: XCUIApplication) throws {
        app.open(try XCTUnwrap(URL(string: "stride://plan/race/day")))
        XCTAssertTrue(element("raceday.week", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheStartTimeAndTheListAreKept() throws {
        let app = launchPlan()
        try openWeek(in: app)
        tapOnPage(element("raceday.startTime", in: app), in: app)
        let save = element("raceday.startTime.save", in: app)
        XCTAssertTrue(save.waitForExistence(timeout: 30))
        settle()
        // The wheel stays, as it is one touch for one hand and VoiceOver turns it. UIKit fades the hours next to the
        // chosen one and keeps their size, so contrast and Dynamic Type are not judged on this sheet.
        try AuditRules.audit(app, for: TextGrowth.otherChecks.subtracting(.contrast))
        save.tap()
        XCTAssertTrue(save.waitForNonExistence(timeout: 30))
        // The picker opens at nine.
        let start = element("raceday.startTime", in: app)
        let shown = NSPredicate(format: "label CONTAINS '9:00'")
        let isShown = XCTNSPredicateExpectation(predicate: shown, object: start)
        XCTAssertEqual(XCTWaiter.wait(for: [isShown], timeout: Self.timeout), .completed, start.label)

        let item = element("raceday.item.race_details", in: app)
        let before = item.value as? String
        tapOnPage(item, in: app)
        let ticked = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value != %@", before ?? ""), object: item)
        XCTAssertEqual(XCTWaiter.wait(for: [ticked], timeout: Self.timeout), .completed)

        let add = element("raceday.add", in: app)
        tapOnPage(add, in: app)
        let field = element("raceday.item.text", in: app)
        XCTAssertTrue(field.waitForExistence(timeout: 30))
        field.tap()
        field.typeText("Ask Sam for a lift")
        let keep = element("raceday.item.save", in: app)
        scroll(to: keep, in: app)
        keep.tap()
        XCTAssertTrue(field.waitForNonExistence(timeout: 30))
        XCTAssertTrue(app.buttons["Ask Sam for a lift"].firstMatch.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testRaceWeekPassesTheAccessibilityAudit() throws {
        let app = launchPlan()
        try openWeek(in: app)
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        scroll(to: element("raceday.add", in: app), in: app)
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
        app.open(try XCTUnwrap(URL(string: "stride://plan/race/day")))
        XCTAssertTrue(element("race.stop", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["raceday.week", "raceday.live", "raceday.startTime", "raceday.add"] {
            XCTAssertFalse(element(id, in: app).exists, id)
        }
        settle()
        try AuditRules.audit(app, measuresContrast: true)
    }
}
