import XCTest

/// Onboarding (IOS-040) on the simulator the scheme runs on: the five steps with Back, the profile check, the PAR-Q
/// answers and the disclaimer, the accessibility audit on every step, and the hand-over to Connect Garmin.
final class OnboardingUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    /// Fresh onboarding on a pinned day: onboarding not done, no saved navigation (`NavigationStore.key`).
    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "NO",
            "-navigation", "<data></data>",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func tap(_ id: String, in app: XCUIApplication) {
        let target = element(id, in: app)
        XCTAssertTrue(target.waitForExistence(timeout: Self.timeout), "no \(id)")
        target.tap()
    }

    /// Scrolls until `id` is on screen (the PAR-Q list is longer than a phone).
    @MainActor
    private func reveal(_ id: String, in app: XCUIApplication) {
        let target = element(id, in: app)
        XCTAssertTrue(target.waitForExistence(timeout: Self.timeout), "no \(id)")
        for _ in 0..<10 where !target.isHittable {
            app.swipeUp()
        }
    }

    /// Audits the screen with the shared rules (`AuditRules`) once a scroll has come to rest: the contrast check
    /// samples the screen.
    @MainActor
    private func audit(_ app: XCUIApplication) throws {
        Thread.sleep(forTimeInterval: 1)
        try AuditRules.audit(app)
    }

    /// Puts the iPad keyboard away: it covers the bottom of the step, where Continue is, and a tap there lands on the
    /// keyboard instead.
    @MainActor
    private func hideKeyboard(in app: XCUIApplication) {
        let keyboard = app.keyboards.firstMatch
        guard keyboard.exists else { return }
        let hide = keyboard.buttons.matching(
            NSPredicate(format: "label CONTAINS[c] 'hide keyboard' OR identifier CONTAINS[c] 'hide keyboard'")
        ).firstMatch
        // The iPhone keyboard has no such key: there the step scrolls Continue above it, so the keyboard can stay.
        guard hide.exists else { return }
        if hide.isHittable {
            hide.tap()
        } else {
            // iPadOS shows a number field's keys in a popover at the field, with the key that hides them out of reach.
            // While it is open a tap anywhere else only closes it, so Continue takes none (run 52240229667). A tap on
            // the step's title, which does nothing itself, closes it as a person would.
            let title = app.staticTexts["About you"]
            title.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
            wait(for: element("onboarding.continue", in: app), toMatch: "isHittable == true")
        }
        // iPadOS can leave its shortcuts bar up after hiding, which still counts as a keyboard: give the keyboard a
        // moment to go, and let the next step's own check fail if Continue really stays covered.
        _ = keyboard.waitForNonExistence(timeout: 5)
    }

    @MainActor
    private func fillProfile(in app: XCUIApplication) {
        tap("onboarding.profile.name", in: app)
        element("onboarding.profile.name", in: app).typeText("Ada")
        tap("onboarding.profile.birthYear", in: app)
        element("onboarding.profile.birthYear", in: app).typeText("1990")
        hideKeyboard(in: app)
    }

    @MainActor
    private func answerEveryQuestionNo(in app: XCUIApplication) {
        for index in 0..<7 {
            let id = "onboarding.parq.no.\(index)"
            reveal(id, in: app)
            tap(id, in: app)
        }
    }

    /// Waits (up to the timeout) for `element` to match `predicate`; the caller asserts what it needs afterwards.
    @MainActor
    private func wait(for element: XCUIElement, toMatch predicate: String) {
        let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: predicate), object: element)
        _ = XCTWaiter.wait(for: [expectation], timeout: Self.timeout)
    }

    /// Waits until a step's title is on screen and hittable: the step has appeared and stopped moving.
    @MainActor
    private func arrive(at title: String, in app: XCUIApplication) {
        let header = app.staticTexts[title]
        XCTAssertTrue(header.waitForExistence(timeout: Self.timeout), "no step \(title)")
        let hittable = expectation(for: NSPredicate(format: "isHittable == true"), evaluatedWith: header)
        wait(for: [hittable], timeout: Self.timeout)
    }

    @MainActor
    func testWalksEveryStepAndOpensConnectGarmin() throws {
        let app = launch()
        XCTAssertTrue(element("screen.onboarding", in: app).waitForExistence(timeout: Self.timeout))
        // Each step is audited as it opens, at its top and before anything scrolls it.
        arrive(at: "Welcome to Stride", in: app)
        try audit(app)
        tap("onboarding.getStarted", in: app)

        arrive(at: "About you", in: app)
        try audit(app)
        // An empty profile stays on its step with the engine's errors.
        tap("onboarding.continue", in: app)
        XCTAssertTrue(app.staticTexts["Enter your name"].waitForExistence(timeout: Self.timeout))
        fillProfile(in: app)
        tap("onboarding.continue", in: app)

        // PAR-Q: Continue waits for every answer.
        arrive(at: "Health check", in: app)
        try audit(app)
        XCTAssertFalse(element("onboarding.continue", in: app).isEnabled)
        answerEveryQuestionNo(in: app)
        tap("onboarding.continue", in: app)

        // The disclaimer must be accepted.
        arrive(at: "Before you start", in: app)
        try audit(app)
        XCTAssertFalse(element("onboarding.continue", in: app).isEnabled)
        let accept = app.switches["onboarding.disclaimer"]
        XCTAssertTrue(accept.waitForExistence(timeout: Self.timeout))
        wait(for: accept, toMatch: "isHittable == true")
        // The switch itself, at the row's trailing end: tapping the label does not toggle it.
        accept.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        // Continue only enables once the switch is on: tapping it before then does nothing.
        wait(for: accept, toMatch: "value == '1'")
        XCTAssertEqual(accept.value as? String, "1", "The disclaimer switch did not turn on")
        let next = element("onboarding.continue", in: app)
        wait(for: next, toMatch: "isEnabled == true")
        XCTAssertTrue(next.isEnabled, "Continue stayed disabled after accepting the disclaimer")
        next.tap()

        arrive(at: "You're all set, Ada", in: app)
        try audit(app)
        tap("onboarding.connectGarmin", in: app)
        XCTAssertTrue(element("screen.connectGarmin", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testBackReturnsThroughTheSteps() {
        let app = launch()
        tap("onboarding.getStarted", in: app)
        fillProfile(in: app)
        tap("onboarding.continue", in: app)
        XCTAssertTrue(element("onboarding.parq.no.0", in: app).waitForExistence(timeout: Self.timeout))
        tap("onboarding.back", in: app)
        XCTAssertTrue(element("onboarding.profile.name", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertEqual(element("onboarding.profile.name", in: app).value as? String, "Ada")
        tap("onboarding.back", in: app)
        XCTAssertTrue(element("onboarding.getStarted", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("onboarding.back", in: app).exists)
    }

    @MainActor
    func testAYesShowsTheProfessionalGuidance() {
        let app = launch()
        tap("onboarding.getStarted", in: app)
        fillProfile(in: app)
        tap("onboarding.continue", in: app)
        tap("onboarding.parq.yes.0", in: app)
        XCTAssertTrue(app.staticTexts["See a professional first"].waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.staticTexts["You flagged: heart condition."].exists)
    }
}
