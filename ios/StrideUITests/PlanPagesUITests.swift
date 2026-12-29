import XCTest

/// Moving through the plan (IOS-124) in demo mode on a pinned day: a swipe turns the week and opens no session, and on a
/// wide iPad a day picked in the agenda opens in This week from any view, with its week's distance and a way to the page of
/// its session.
final class PlanPagesUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch(_ extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES", "-navigation", "<data></data>", "-StrideDemo", "-StrideNow",
            "2026-12-10T12:00:00Z",
        ]
        app.launchArguments += extra
        app.launch()
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication) {
        let detail = element("plan.detail", in: app)
        let page = detail.exists ? detail : app
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            page.swipeUp()
            swipes += 1
        }
    }

    /// The demo keeps a plan between launches; without one the form makes it.
    @MainActor
    private func showPlan(in app: XCUIApplication) {
        let form = element("plan.kind", in: app)
        let content = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if form.exists {
            let create = element("plan.create", in: app)
            scroll(to: create, in: app)
            create.tap()
        }
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    private func session(in app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'plan.session.'")).firstMatch
    }

    /// Taps a day of the agenda where a finger can: the list runs on under the sidebar, and the middle of a row is there.
    @MainActor
    private func tapDay(_ day: XCUIElement) {
        day.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)).tap()
    }

    @MainActor
    func testASwipeAcrossASessionTurnsTheWeekAndOpensNothing() throws {
        let app = launch()
        showPlan(in: app)
        try XCTSkipIf(element("plan.detail", in: app).exists, "The agenda beside the page picks the week.")
        let shown = try XCTUnwrap((1...30).first { element("plan.week.\($0)", in: app).exists })
        let row = session(in: app)
        scroll(to: row, in: app)
        row.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: row.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.5)))
        XCTAssertTrue(element("plan.week.\(shown + 1)", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("session.hero", in: app).waitForExistence(timeout: 3), "The swipe opened a session.")
        let back = session(in: app)
        scroll(to: back, in: app)
        back.tap()
        XCTAssertTrue(element("session.hero", in: app).waitForExistence(timeout: Self.timeout), "A tap opens it.")
    }

    @MainActor
    func testTheAgendaOpensADayFromAnyViewAndItsSession() throws {
        try openDays(launch())
    }

    @MainActor
    func testTheAgendaWithAGestureToo() throws {
        try openDays(launch(["-AgendaGesture"]))
    }

    @MainActor
    private func openDays(_ app: XCUIApplication) throws {
        showPlan(in: app)
        try XCTSkipUnless(element("plan.detail", in: app).exists, "Only a wide iPad has the agenda.")
        // The list has its days, and shows the one the page is on. That is today, or the first day of a plan that has
        // not started: the form counts whole weeks back from the race, so the demo's starts on 18 December.
        let shown = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'plan.agenda.' AND selected == true")).firstMatch
        XCTAssertTrue(shown.waitForExistence(timeout: Self.timeout), "the shown day's row in the agenda")
        XCTAssertTrue(app.windows.firstMatch.frame.contains(CGPoint(x: shown.frame.maxX - 1, y: shown.frame.midY)))
        for view in ["season", "paces"] {
            element("plan.segment.\(view)", in: app).tap()
            XCTAssertTrue(element("plan.hero", in: app).waitForNonExistence(timeout: Self.timeout))
            let day = app.descendants(matching: .any)
                .matching(NSPredicate(format: "identifier BEGINSWITH 'plan.agenda.'")).element(boundBy: 1)
            XCTAssertTrue(day.waitForExistence(timeout: Self.timeout))
            tapDay(day)
            XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout), "from \(view)")
        }
        XCTAssertTrue(element("plan.week.totals", in: app).exists)
        // The first day of the week that is not a rest day.
        let days = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'plan.agenda.'"))
        for place in 0..<7 where !session(in: app).exists {
            tapDay(days.element(boundBy: place))
            _ = session(in: app).waitForExistence(timeout: 3)
        }
        let row = session(in: app)
        scroll(to: row, in: app)
        row.tap()
        XCTAssertTrue(element("session.hero", in: app).waitForExistence(timeout: Self.timeout))
    }
}
