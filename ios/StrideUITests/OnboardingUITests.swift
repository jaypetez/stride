import XCTest

/// The first start (IOS-040, IOS-135) on the simulator the scheme runs on: every step with the system's back, the
/// profile check, the PAR-Q answers and the disclaimer, the accessibility audit on every step, going on after Stride
/// was closed, and the hand-over to Garmin and to Plan.
final class OnboardingUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    /// The first start on a pinned day: not done yet, no saved navigation (`NavigationStore.key`). `fresh` drops what an
    /// earlier launch left of it.
    @MainActor
    private func launch(_ app: XCUIApplication = XCUIApplication(), fresh: Bool = true) -> XCUIApplication {
        app.launchArguments =
            [
                "-onboardingComplete", "NO",
                "-navigation", "<data></data>",
                "-StrideNow", "2026-12-10T12:00:00Z",
            ] + (fresh ? ["-StrideFreshStart"] : [])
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

    /// Scrolls until `id` is on screen (most steps are longer than a phone).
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

    /// Waits until a step is on screen.
    @MainActor
    private func arrive(at step: String, in app: XCUIApplication) {
        XCTAssertTrue(
            element("onboarding.step.\(step)", in: app).waitForExistence(timeout: Self.timeout), "no step \(step)")
    }

    /// Continue ends every page.
    @MainActor
    private func goOn(in app: XCUIApplication) {
        reveal("onboarding.next", in: app)
        element("onboarding.next", in: app).tap()
    }

    @MainActor
    private func fillProfile(in app: XCUIApplication) {
        tap("profile.birthYear", in: app)
        element("profile.birthYear", in: app).typeText("1990")
        // The name last: its Return key puts the keyboard away, which the number pad cannot.
        tap("profile.name", in: app)
        element("profile.name", in: app).typeText("Ada\n")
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

    /// From a fresh start to the source step.
    @MainActor
    private func walkToTheSource(in app: XCUIApplication) {
        arrive(at: "welcome", in: app)
        goOn(in: app)
        arrive(at: "profile", in: app)
        fillProfile(in: app)
        goOn(in: app)
        arrive(at: "parq", in: app)
        answerEveryQuestionNo(in: app)
        goOn(in: app)
        arrive(at: "disclaimer", in: app)
        reveal("onboarding.accept", in: app)
        tap("onboarding.accept", in: app)
        goOn(in: app)
        arrive(at: "source", in: app)
    }

    @MainActor
    func testWalksEveryStepAndOpensConnectGarmin() throws {
        let app = launch()
        XCTAssertTrue(element("screen.onboarding", in: app).waitForExistence(timeout: Self.timeout))
        // Each step is audited as it opens, at its top and before anything scrolls it.
        arrive(at: "welcome", in: app)
        try audit(app)
        goOn(in: app)

        arrive(at: "profile", in: app)
        try audit(app)
        // An empty profile stays on its step with the engine's errors.
        goOn(in: app)
        XCTAssertTrue(app.staticTexts["Enter your name"].waitForExistence(timeout: Self.timeout))
        app.swipeDown()
        fillProfile(in: app)
        goOn(in: app)

        // PAR-Q: Continue waits for every answer.
        arrive(at: "parq", in: app)
        try audit(app)
        reveal("onboarding.next", in: app)
        XCTAssertFalse(element("onboarding.next", in: app).isEnabled)
        for _ in 0..<3 { app.swipeDown() }
        answerEveryQuestionNo(in: app)
        goOn(in: app)

        // The disclaimer must be accepted.
        arrive(at: "disclaimer", in: app)
        try audit(app)
        reveal("onboarding.next", in: app)
        XCTAssertFalse(element("onboarding.next", in: app).isEnabled)
        reveal("onboarding.accept", in: app)
        tap("onboarding.accept", in: app)
        goOn(in: app)

        // So must a source be picked. Nothing is asked for yet.
        arrive(at: "source", in: app)
        try audit(app)
        tap("onboarding.source.garmin", in: app)
        XCTAssertTrue(element("onboarding.source.garmin", in: app).isSelected)
        goOn(in: app)

        arrive(at: "goal", in: app)
        try audit(app)
        tap("profile.race.half", in: app)
        // The race has no day of its own: Continue asks for it.
        goOn(in: app)
        XCTAssertTrue(app.staticTexts["Pick the race date"].waitForExistence(timeout: Self.timeout))
        tap("profile.raceDate.pick", in: app)
        XCTAssertTrue(element("profile.raceDate.use", in: app).waitForExistence(timeout: Self.timeout))
        try audit(app)
        reveal("profile.raceDate.use", in: app)
        tap("profile.raceDate.use", in: app)
        XCTAssertTrue(element("profile.raceDate", in: app).waitForExistence(timeout: Self.timeout))
        goOn(in: app)

        arrive(at: "finish", in: app)
        try audit(app)
        tap("onboarding.connect", in: app)
        XCTAssertTrue(element("screen.connectGarmin", in: app).waitForExistence(timeout: Self.timeout))
        app.navigationBars.buttons.firstMatch.tap()
        arrive(at: "finish", in: app)
    }

    @MainActor
    func testSystemBackReturnsThroughTheSteps() {
        let app = launch()
        goOn(in: app)
        arrive(at: "profile", in: app)
        fillProfile(in: app)
        goOn(in: app)
        arrive(at: "parq", in: app)
        app.navigationBars.buttons.firstMatch.tap()
        arrive(at: "profile", in: app)
        XCTAssertEqual(element("profile.name", in: app).value as? String, "Ada")
        app.navigationBars.buttons.firstMatch.tap()
        arrive(at: "welcome", in: app)
    }

    @MainActor
    func testAYesShowsTheProfessionalGuidance() {
        let app = launch()
        goOn(in: app)
        arrive(at: "profile", in: app)
        fillProfile(in: app)
        goOn(in: app)
        tap("onboarding.parq.yes.0", in: app)
        reveal("onboarding.next", in: app)
        XCTAssertTrue(app.staticTexts["You flagged: heart condition."].waitForExistence(timeout: Self.timeout))
    }

    /// Closed in the middle, it goes on there; a runner without a source or a race ends on Plan.
    @MainActor
    func testGoesOnWhereItWasClosed() {
        let app = launch()
        walkToTheSource(in: app)
        app.terminate()
        _ = launch(app, fresh: false)
        arrive(at: "source", in: app)
        reveal("onboarding.source.none", in: app)
        tap("onboarding.source.none", in: app)
        goOn(in: app)
        arrive(at: "goal", in: app)
        goOn(in: app)
        arrive(at: "finish", in: app)
        XCTAssertTrue(app.staticTexts["You're all set, Ada"].exists)
        reveal("onboarding.plan", in: app)
        tap("onboarding.plan", in: app)
        XCTAssertTrue(element("screen.plan", in: app).waitForExistence(timeout: Self.timeout))
    }
}
