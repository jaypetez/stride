import XCTest

/// Plan (IOS-046) on the simulator the scheme runs on, in demo mode on a pinned day: the builder form makes a plan
/// from the demo season, the plan can be deleted, and both the form and the plan pass the accessibility audit on the
/// iPhone and the iPad.
final class PlanUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch(textSize: String? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            // No profile either: an earlier test's goal race would fill in the form.
            "-runnerProfile", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        if let textSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", textSize]
        }
        app.launch()
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// The demo database keeps a plan between launches on the same day: delete it so the form shows. The form is
    /// known by its own hero, the plan by its.
    @MainActor
    private func showForm(in app: XCUIApplication) {
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        let form = element("plan.builder.hero", in: app)
        let content = element("plan.hero", in: app)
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
        app.tapWhenEnabled(create, timeout: Self.timeout)
        XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func deletePlan(in app: XCUIApplication) {
        app.openPlanMenu(to: "plan.delete", timeout: Self.timeout).tap()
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
        while !app.canTap(target) && swipes < 12 {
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
        XCTAssertTrue(element("plan.builder.hero", in: app).waitForExistence(timeout: Self.timeout))
        // The way back stays on the form, with no timer.
        let restore = element("plan.restore", in: app)
        XCTAssertTrue(restore.waitForExistence(timeout: Self.timeout))
        restore.tap()
        XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("plan.builder.hero", in: app).exists)
    }

    /// What the plan would be follows the choices, and stands on the form before it is made (IOS-128).
    @MainActor
    func testTheFormShowsThePlanBeforeItIsMade() {
        let app = launch()
        showForm(in: app)
        let marathon = element("plan.goal.marathon", in: app)
        scrollTo(marathon, in: app)
        marathon.tap()
        XCTAssertTrue(element("plan.longRuns", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(element("plan.builder.season", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(element("plan.goalTime", in: app).exists)
        element("plan.goal.none", in: app).tap()
        XCTAssertTrue(element("plan.longRuns", in: app).waitForNonExistence(timeout: Self.timeout))
        XCTAssertFalse(element("plan.goalTime", in: app).exists)
        XCTAssertTrue(element("plan.buildWeeks", in: app).exists)
        createPlan(in: app)
    }

    /// The three pages, and the weeks without a swipe: the arrows, which stop at the first week. A session opens its page.
    @MainActor
    func testThePagesAndTheWeeks() {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        element("plan.segment.season", in: app).tap()
        XCTAssertTrue(element("plan.season.card", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("plan.hero", in: app).exists)
        element("plan.segment.paces", in: app).tap()
        XCTAssertTrue(element("plan.season.card", in: app).waitForNonExistence(timeout: Self.timeout))
        element("plan.segment.week", in: app).tap()
        XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout))
        // On a wide iPad the agenda beside the page picks the day.
        guard !element("plan.detail", in: app).exists else { return }
        let next = app.buttons["plan.week.next"].firstMatch
        scrollTo(next, in: app)
        XCTAssertFalse(app.buttons["plan.week.previous"].firstMatch.isEnabled)
        next.tap()
        XCTAssertTrue(element("plan.week.2", in: app).waitForExistence(timeout: Self.timeout))
        app.buttons["plan.week.previous"].firstMatch.tap()
        XCTAssertTrue(element("plan.week.1", in: app).waitForExistence(timeout: Self.timeout))
        let session = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'plan.session.'")).firstMatch
        scrollTo(session, in: app)
        session.tap()
        XCTAssertTrue(element("session.hero", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheFormPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        // The last tap was on the sidebar, which keeps its focus there: tap the already selected distance so the
        // form, not the sidebar row, is what the audit sees focused.
        element("plan.goal.10k", in: app).tap()
        settle()
        try AuditRules.audit(app)
    }

    /// The adaptive plan (IOS-047): the plan-changes banner opens the illness check-in, whose answer and result pass
    /// the audit; nothing is saved, and Close returns to the plan.
    ///
    /// The audit leaves out Dynamic Type, and the test measures the texts at two text sizes instead (``TextGrowth``,
    /// #1207).
    @MainActor
    func testTheCheckInPassesTheAccessibilityAudit() throws {
        let app = launch(textSize: "UICTContentSizeCategoryL")
        showForm(in: app)
        createPlan(in: app)
        checkInWithAHeadCold(in: app)
        try AuditRules.audit(app, for: TextGrowth.otherChecks)
        let standard = try TextGrowth.areas(around: "checkin.submit", in: app)
        closeCheckIn(in: app)

        // The demo keeps the plan between launches. Large enough for one line to outgrow the 48-point row it is in.
        let larger = launch(textSize: "UICTContentSizeCategoryAccessibilityXL")
        larger.openDestination("Plan", id: "plan", timeout: Self.timeout)
        XCTAssertTrue(element("plan.hero", in: larger).waitForExistence(timeout: Self.timeout))
        checkInWithAHeadCold(in: larger)
        try TextGrowth.check(
            ["Illness", "I feel fine", "Head cold", "Check in", "What changed", "Easy running only"],
            from: standard, to: try TextGrowth.areas(around: "checkin.submit", in: larger))
        closeCheckIn(in: larger)
    }

    /// Opens the check-in from the plan, answers with a head cold and waits for what it changed.
    @MainActor
    private func checkInWithAHeadCold(in app: XCUIApplication) {
        let open = element("plan.checkIn", in: app)
        scrollTo(open, in: app)
        settle()
        open.tap()
        let headCold = element("checkin.option.above_neck", in: app)
        XCTAssertTrue(headCold.waitForExistence(timeout: Self.timeout))
        scrollTo(headCold, in: app)
        headCold.tap()
        let submit = element("checkin.submit", in: app)
        scrollTo(submit, in: app)
        submit.tap()
        XCTAssertTrue(app.staticTexts["What changed and why"].firstMatch.waitForExistence(timeout: Self.timeout))
        settle()
    }

    @MainActor
    private func closeCheckIn(in app: XCUIApplication) {
        let close = element("checkin.close", in: app)
        scrollTo(close, in: app)
        settle()
        close.tap()
        XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout))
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
        app.openPlanMenu(to: "plan.watch", timeout: Self.timeout).tap()
        XCTAssertTrue(app.staticTexts["This week on Apple Watch"].firstMatch.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func closeWatchSheet(in app: XCUIApplication) {
        app.buttons["watch.close"].firstMatch.tap()
        XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// IOS-091: "Send to Apple Watch" in the export menu opens the coming week's workouts, which pass the audit.
    /// In the demo the sheet says why there is no Send button: the watch is the runner's own. A plan to build fitness starts
    /// on the Monday after the pinned Thursday, so the next seven days always hold runs.
    ///
    /// The audit leaves out Dynamic Type, and the test measures the texts at two text sizes instead (``TextGrowth``,
    /// #1207). On the iPad the audit failed every text of this sheet at once in runs 51968362955 and 52008917751 and
    /// none in others with the same code. The recording of run 52008917751 shows them all growing at each size the
    /// audit set.
    @MainActor
    func testSendToAppleWatchShowsTheWeek() throws {
        let app = launch(textSize: "UICTContentSizeCategoryL")
        showForm(in: app)
        element("plan.goal.none", in: app).tap()
        createPlan(in: app)
        openWatchSheet(in: app)
        XCTAssertTrue(element("watch.demo", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["watch.send"].exists)
        XCTAssertFalse(element("watch.empty", in: app).exists)
        settle()
        try AuditRules.audit(app, for: TextGrowth.otherChecks)
        let standard = try TextGrowth.areas(around: "watch.demo", .staticText, in: app)
        closeWatchSheet(in: app)

        // The demo keeps the plan between launches.
        let larger = launch(textSize: "UICTContentSizeCategoryXXXL")
        larger.openDestination("Plan", id: "plan", timeout: Self.timeout)
        XCTAssertTrue(element("plan.hero", in: larger).waitForExistence(timeout: Self.timeout))
        openWatchSheet(in: larger)
        XCTAssertTrue(element("watch.demo", in: larger).waitForExistence(timeout: Self.timeout))
        settle()
        try TextGrowth.check(
            ["The next seven days", "Dec 15", "Easy run", "No structured steps", "Preview", "Not in demo mode"],
            from: standard, to: try TextGrowth.areas(around: "watch.demo", .staticText, in: larger))
        closeWatchSheet(in: larger)
    }

    /// The form's own race plan ends on a Thursday, so it starts eight days after the pinned day: the next seven
    /// days hold no run, and the sheet says so and offers nothing to send. Its text is the plan's body text, which the
    /// test above checks.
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
