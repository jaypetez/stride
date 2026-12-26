import XCTest

/// Plan (IOS-046) on the simulator the scheme runs on, in demo mode on a pinned day: the builder form makes a plan
/// from the demo season, the plan can be deleted, and both the form and the plan pass the accessibility audit on the
/// iPhone and the iPad.
final class PlanUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// The demo database keeps a plan between launches on the same day: delete it so the form shows. The form is
    /// known by its plan-type picker, the plan by its summary sentence.
    @MainActor
    private func showForm(in app: XCUIApplication) {
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        let form = element("plan.kind", in: app)
        let content = element("plan.summary", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if content.exists {
            deletePlan(in: app)
        }
        XCTAssertTrue(form.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func createPlan(in app: XCUIApplication) {
        let create = element("plan.create", in: app)
        scrollTo(create, in: app)
        create.tap()
        XCTAssertTrue(element("plan.summary", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func deletePlan(in app: XCUIApplication) {
        let delete = app.buttons["plan.delete"].firstMatch
        XCTAssertTrue(delete.waitForExistence(timeout: Self.timeout))
        delete.tap()
        let confirm = app.buttons["Delete"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        confirm.tap()
    }

    /// Lets the sidebar's selection animation finish: mid-animation, its highlight passes under the rows between the
    /// old and the new selection, and the audit would measure them against it.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    private func scrollTo(_ target: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
    }

    @MainActor
    func testTheFormMakesAPlanThatCanBeDeleted() {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        deletePlan(in: app)
        XCTAssertTrue(element("plan.kind", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheFormPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        // The last tap was on the sidebar, which keeps its focus there: tap the already selected plan type so the
        // form, not the sidebar row, is what the audit sees focused.
        element("plan.kind", in: app).buttons.firstMatch.tap()
        settle()
        try AuditRules.audit(app)
    }

    /// The adaptive plan (IOS-047): the plan-changes banner opens the illness check-in, whose answer and result pass
    /// the audit; nothing is saved, and Close returns to the plan.
    @MainActor
    func testTheCheckInPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        let open = element("plan.checkIn", in: app)
        scrollTo(open, in: app)
        settle()
        open.tap()
        let headCold = element("plan.checkIn.ABOVE_NECK", in: app)
        XCTAssertTrue(headCold.waitForExistence(timeout: Self.timeout))
        headCold.tap()
        element("plan.checkIn.submit", in: app).tap()
        XCTAssertTrue(app.staticTexts["What changed and why"].firstMatch.waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app)
        let close = element("plan.checkIn.close", in: app)
        scrollTo(close, in: app)
        settle()
        close.tap()
        XCTAssertTrue(element("plan.summary", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// IOS-049: the saved plan offers its `.ics` through the share sheet and "Add to a calendar". Neither is opened:
    /// the share sheet and the calendar prompt are the system's.
    @MainActor
    func testThePlanOffersTheCalendarExport() {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        let menu = app.buttons["plan.export"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: Self.timeout))
        menu.tap()
        XCTAssertTrue(app.buttons["Share calendar file"].firstMatch.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.buttons["Add to a calendar…"].firstMatch.exists)
        XCTAssertTrue(app.buttons["plan.watch"].firstMatch.exists)
    }

    @MainActor
    private func openWatchSheet(in app: XCUIApplication) {
        let menu = app.buttons["plan.export"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: Self.timeout))
        menu.tap()
        let watch = app.buttons["plan.watch"].firstMatch
        if !watch.waitForExistence(timeout: 5) {
            // The first tap after launch can be lost on CI: open the menu again.
            menu.tap()
        }
        XCTAssertTrue(watch.waitForExistence(timeout: Self.timeout))
        watch.tap()
        XCTAssertTrue(app.staticTexts["This week on Apple Watch"].firstMatch.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func closeWatchSheet(in app: XCUIApplication) {
        app.buttons["watch.close"].firstMatch.tap()
        XCTAssertTrue(element("plan.summary", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// IOS-091: "Send to Apple Watch" in the export menu opens the coming week's workouts, which pass the audit.
    /// Send is not tapped: the permission prompt and the scheduler are the system's. A plan to build fitness starts
    /// on the Monday after the pinned Thursday, so the next seven days always hold runs.
    @MainActor
    func testSendToAppleWatchShowsTheWeek() throws {
        let app = launch()
        showForm(in: app)
        element("plan.kind", in: app).buttons["Build fitness"].firstMatch.tap()
        createPlan(in: app)
        openWatchSheet(in: app)
        XCTAssertTrue(app.buttons["watch.send"].firstMatch.waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("watch.empty", in: app).exists)
        settle()
        try AuditRules.audit(app)
        closeWatchSheet(in: app)
    }

    /// The form's own race plan ends on a Thursday, so it starts eight days after the pinned day: the next seven
    /// days hold no run, and the sheet says so and offers nothing to send. Its text is the plan's body text, whose
    /// audit is the test above.
    @MainActor
    func testSendToAppleWatchSaysWhenTheWeekHoldsNoRun() {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        openWatchSheet(in: app)
        XCTAssertTrue(element("watch.empty", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["watch.send"].firstMatch.exists)
        closeWatchSheet(in: app)
    }

    @MainActor
    func testThePlanPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        settle()
        // Every check, each on its own: all at once take 15 to 20 seconds on iPad, where the week agenda and the
        // day's steps show together, and the audit gives up at about that point (run 49773792250). The two that
        // grow the text go last, as they re-lay out the page.
        let checks: [XCUIAccessibilityAuditType] = [
            .contrast, .elementDetection, .hitRegion, .sufficientElementDescription, .trait, .textClipped,
            .dynamicType,
        ]
        for check in checks {
            try AuditRules.audit(app, for: check)
        }
    }
}
