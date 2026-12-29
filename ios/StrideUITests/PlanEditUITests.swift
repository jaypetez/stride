import XCTest

/// "Change your plan" and the session page's Move (IOS-126) in demo mode on a pinned day: a change is shown first, saved
/// when it is confirmed and taken back, without dragging anything, and the page and its sheet pass the accessibility
/// audit on the iPhone and the iPad.
final class PlanEditUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launch(textSize: String? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES", "-navigation", "<data></data>", "-StrideDemo", "-StrideNow",
            "2026-12-10T12:00:00Z",
        ]
        if let textSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", textSize]
        }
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
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 14 {
            app.swipeUp()
            swipes += 1
        }
        settle()
    }

    /// Taps something on a page, clear of the tab bar. A sheet has no bar under it: ``scroll(to:in:)`` is enough there.
    @MainActor
    private func tapOnPage(_ target: XCUIElement, in app: XCUIApplication) {
        scroll(to: target, in: app)
        app.scrollIntoClearArea(target)
        target.tap()
    }

    /// Lets a scroll, a push or a sheet come to rest: an audit started before that measures moving text.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    /// Opens the page by its link, over a plan the form makes when the demo has none.
    @MainActor
    private func openPage(in app: XCUIApplication) throws {
        let form = element("plan.kind", in: app)
        let hero = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !hero.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if form.exists {
            let create = element("plan.create", in: app)
            tapOnPage(create, in: app)
        }
        XCTAssertTrue(hero.waitForExistence(timeout: Self.timeout))
        app.open(try XCTUnwrap(URL(string: "stride://plan/edit")))
        XCTAssertTrue(element("plan.edit.screen", in: app).waitForExistence(timeout: Self.timeout))
        settle()
    }

    /// A week further on, where every day can still change.
    @MainActor
    private func showNextWeek(in app: XCUIApplication) {
        let next = element("plan.move.next", in: app)
        tapOnPage(next, in: app)
        settle()
    }

    @MainActor
    private func firstMove(in app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier MATCHES %@", "plan\\.move\\.[0-9-]+")).firstMatch
    }

    /// Moves the week's first run to the first day its menu offers, and returns that the preview can be confirmed.
    @MainActor
    private func previewAMove(in app: XCUIApplication) {
        let move = firstMove(in: app)
        tapOnPage(move, in: app)
        let day = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'plan.move.to.'")).firstMatch
        XCTAssertTrue(day.waitForExistence(timeout: 30))
        day.tap()
        XCTAssertTrue(element("plan.preview", in: app).waitForExistence(timeout: Self.timeout))
        settle()
    }

    @MainActor
    func testAChangeIsShownFirstThenSavedAndTakenBack() throws {
        let app = launch()
        try openPage(in: app)
        // A week off always fits; a move may be refused.
        let section = element("plan.edit.timeOff", in: app)
        tapOnPage(section, in: app)
        let preview = element("plan.off.preview", in: app)
        tapOnPage(preview, in: app)
        let apply = element("plan.preview.apply", in: app)
        XCTAssertTrue(element("plan.preview", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("plan.message", in: app).exists, "Nothing is saved yet.")
        scroll(to: apply, in: app)
        apply.tap()
        let undo = element("plan.message.undo", in: app)
        XCTAssertTrue(undo.waitForExistence(timeout: Self.timeout))
        settle()
        undo.tap()
        XCTAssertTrue(undo.waitForNonExistence(timeout: Self.timeout))
        XCTAssertTrue(app.staticTexts["Your plan is back as it was"].firstMatch.waitForExistence(timeout: 30))
    }

    @MainActor
    func testARunMovesFromItsMenuWithoutDragging() throws {
        let app = launch()
        try openPage(in: app)
        showNextWeek(in: app)
        previewAMove(in: app)
        let close = element("plan.preview.close", in: app)
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 30))
        XCTAssertFalse(element("plan.message", in: app).exists, "Closing the sheet saves nothing.")
    }

    @MainActor
    func testThePageAndItsSheetPassTheAudit() throws {
        let app = launch()
        try openPage(in: app)
        try AuditRules.audit(app, measuresContrast: true)
        for id in ["plan.edit.timeOff", "plan.edit.days", "plan.edit.race", "plan.edit.tuneUp"] {
            let section = element(id, in: app)
            guard section.waitForExistence(timeout: 5) else { continue }
            tapOnPage(section, in: app)
            settle()
            try AuditRules.audit(app, measuresContrast: true)
            section.tap()
            settle()
        }
        let move = element("plan.edit.move", in: app)
        while !move.isHittable { app.swipeDown() }
        if !firstMove(in: app).exists { move.tap() }
        showNextWeek(in: app)
        previewAMove(in: app)
        try AuditRules.audit(app, measuresContrast: true)
    }

    @MainActor
    func testTheSessionPageOffersItsDays() throws {
        let app = launch()
        try openPage(in: app)
        app.open(try XCTUnwrap(URL(string: "stride://plan")))
        let next = element("plan.week.next", in: app)
        tapOnPage(next, in: app)
        settle()
        let session = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'plan.session.'")).firstMatch
        tapOnPage(session, in: app)
        let move = element("session.move", in: app)
        XCTAssertTrue(move.waitForExistence(timeout: Self.timeout))
        tapOnPage(move, in: app)
        let day = app.buttons.matching(
            NSPredicate(format: "identifier MATCHES %@", "session\\.move\\.[0-9-]+")
        ).firstMatch
        XCTAssertTrue(day.waitForExistence(timeout: 30))
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        day.tap()
        XCTAssertTrue(element("plan.preview", in: app).waitForExistence(timeout: Self.timeout))
        let close = element("plan.preview.close", in: app)
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 30))
        XCTAssertTrue(element("session.hero", in: app).exists)
    }

    @MainActor
    func testTheLargestTextKeepsEveryPart() throws {
        let app = launch(textSize: "UICTContentSizeCategoryAccessibilityXXXL")
        try openPage(in: app)
        for id in ["plan.edit.move", "plan.edit.timeOff", "plan.edit.days"] {
            let section = element(id, in: app)
            scroll(to: section, in: app)
            XCTAssertTrue(section.isHittable, id)
        }
    }
}
