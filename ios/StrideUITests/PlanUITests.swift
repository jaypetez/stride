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
    /// the audit; the plan stays as it is, and Close returns to it.
    ///
    /// The audit leaves out Dynamic Type and the test measures the texts at two text sizes instead, as for the watch
    /// sheet (#1207). On the iPad the audit failed all 19 texts of this page at once in run 52258363767, and the
    /// recording of that run shows them all growing at each size the audit set.
    @MainActor
    func testTheCheckInPassesTheAccessibilityAudit() throws {
        let app = launch(textSize: "UICTContentSizeCategoryL")
        showForm(in: app)
        createPlan(in: app)
        checkInWithAHeadCold(in: app)
        try AuditRules.audit(app, for: Self.withoutDynamicType)
        let standard = try pageTexts(around: "plan.checkIn.close", in: app)
        closeCheckIn(in: app)

        // The demo keeps the plan between launches. Large enough for one line to outgrow the 48-point row it is in.
        let larger = launch(textSize: "UICTContentSizeCategoryAccessibilityXL")
        larger.openDestination("Plan", id: "plan", timeout: Self.timeout)
        XCTAssertTrue(element("plan.summary", in: larger).waitForExistence(timeout: Self.timeout))
        checkInWithAHeadCold(in: larger)
        try checkGrowth(
            of: ["How do you feel", "I feel fine", "Check in", "What changed", "Today:", "Easy running only", "Close"],
            from: standard, to: try pageTexts(around: "plan.checkIn.close", in: larger))
        closeCheckIn(in: larger)
    }

    /// Opens the check-in from the plan, answers with a head cold and waits for what it changed.
    @MainActor
    private func checkInWithAHeadCold(in app: XCUIApplication) {
        let open = element("plan.checkIn", in: app)
        scrollTo(open, in: app)
        settle()
        open.tap()
        let headCold = element("plan.checkIn.ABOVE_NECK", in: app)
        XCTAssertTrue(headCold.waitForExistence(timeout: Self.timeout))
        headCold.tap()
        let submit = element("plan.checkIn.submit", in: app)
        scrollTo(submit, in: app)
        submit.tap()
        XCTAssertTrue(app.staticTexts["What changed and why"].firstMatch.waitForExistence(timeout: Self.timeout))
        settle()
    }

    @MainActor
    private func closeCheckIn(in app: XCUIApplication) {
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
    ///
    /// The audit leaves out Dynamic Type and the test measures the texts at two text sizes instead (#1207).
    /// On the iPad the audit failed every text of this sheet at once in runs 51968362955 and 52008917751 and none in
    /// others with the same code. The recording of run 52008917751 shows them all growing at each size the audit set.
    @MainActor
    func testSendToAppleWatchShowsTheWeek() throws {
        let app = launch(textSize: "UICTContentSizeCategoryL")
        showForm(in: app)
        element("plan.kind", in: app).buttons["Build fitness"].firstMatch.tap()
        createPlan(in: app)
        openWatchSheet(in: app)
        XCTAssertTrue(app.buttons["watch.send"].firstMatch.waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("watch.empty", in: app).exists)
        settle()
        try AuditRules.audit(app, for: Self.withoutDynamicType)
        let standard = try pageTexts(around: "watch.send", in: app)
        closeWatchSheet(in: app)

        // The demo keeps the plan between launches.
        let larger = launch(textSize: "UICTContentSizeCategoryXXXL")
        larger.openDestination("Plan", id: "plan", timeout: Self.timeout)
        XCTAssertTrue(element("plan.summary", in: larger).waitForExistence(timeout: Self.timeout))
        openWatchSheet(in: larger)
        XCTAssertTrue(larger.buttons["watch.send"].firstMatch.waitForExistence(timeout: Self.timeout))
        settle()
        try checkGrowth(
            of: ["The next seven days", "Dec 15", "Easy run", "No structured steps", "Preview", "Send to Apple"],
            from: standard, to: try pageTexts(around: "watch.send", in: larger))
        closeWatchSheet(in: larger)
    }

    /// Every check but Dynamic Type, for a page whose texts the test measures itself.
    private static let withoutDynamicType: XCUIAccessibilityAuditType = [
        .contrast, .elementDetection, .hitRegion, .sufficientElementDescription, .trait, .textClipped,
    ]

    /// Every text of `standard` is larger in `grown`, and the `expected` ones were measured.
    @MainActor
    private func checkGrowth(
        of expected: [String], from standard: [String: CGFloat], to grown: [String: CGFloat]
    ) throws {
        for text in expected {
            XCTAssertTrue(standard.keys.contains { $0.contains(text) }, "'\(text)' was not measured")
        }
        for (label, area) in standard {
            let after = try XCTUnwrap(grown[label], "'\(label)' is missing at the larger text size")
            XCTAssertGreaterThan(after, area * 1.1, "'\(label)' does not grow with the text size")
        }
    }

    /// The area of every text and button of the page that holds the button `id`, by label. An area, as a short text
    /// grows both ways and one that wraps grows down. The navigation bar's own texts are the system's.
    @MainActor
    private func pageTexts(around id: String, in app: XCUIApplication) throws -> [String: CGFloat] {
        var areas: [String: CGFloat] = [:]
        func collect(_ element: any XCUIElementSnapshot) {
            let isText = element.elementType == .staticText || element.elementType == .button
            if isText, !element.label.isEmpty {
                // A button and the text in it can share a label: the text, the smaller one, says more.
                let area = element.frame.width * element.frame.height
                areas[element.label] = min(areas[element.label] ?? area, area)
            }
            for child in element.children { collect(child) }
        }
        collect(try app.scrollViews.containing(.button, identifier: id).firstMatch.snapshot())
        return areas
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
