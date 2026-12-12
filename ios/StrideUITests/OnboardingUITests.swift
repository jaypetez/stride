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

    /// Every issue fails, naming the element, so a CI log says which control to fix.
    @MainActor
    private func audit(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) throws {
        // Let a scroll come to rest first: the contrast check samples the screen.
        Thread.sleep(forTimeInterval: 1)
        let sidebarRows = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'")).allElementsBoundByIndex.map(\.frame)
        try app.performAccessibilityAudit { issue in
            let element = issue.element
            // The shell's sidebar is audited by AppShellUITests only (iPadOS 26's glass sidebar).
            if let frame = element?.frame, sidebarRows.contains(where: { $0.contains(frame) }) {
                return true
            }
            XCTFail(
                "\(issue.compactDescription): '\(element?.label ?? "?")' id '\(element?.identifier ?? "?")' "
                    + "type \(element?.elementType.rawValue ?? 0) at \(element?.frame ?? .zero)",
                file: file, line: line)
            return true
        }
    }

    @MainActor
    private func fillProfile(in app: XCUIApplication) {
        tap("onboarding.profile.name", in: app)
        element("onboarding.profile.name", in: app).typeText("Ada")
        tap("onboarding.profile.birthYear", in: app)
        element("onboarding.profile.birthYear", in: app).typeText("1990")
    }

    @MainActor
    private func answerEveryQuestionNo(in app: XCUIApplication) {
        for index in 0..<7 {
            let id = "onboarding.parq.no.\(index)"
            reveal(id, in: app)
            tap(id, in: app)
        }
    }

    @MainActor
    func testWalksEveryStepAndOpensConnectGarmin() throws {
        let app = launch()
        XCTAssertTrue(element("screen.onboarding", in: app).waitForExistence(timeout: Self.timeout))
        try audit(app)
        tap("onboarding.getStarted", in: app)

        // An empty profile stays on its step with the engine's errors.
        tap("onboarding.continue", in: app)
        XCTAssertTrue(app.staticTexts["Enter your name"].waitForExistence(timeout: Self.timeout))
        try audit(app)
        fillProfile(in: app)
        tap("onboarding.continue", in: app)

        // PAR-Q: Continue waits for every answer.
        XCTAssertTrue(element("onboarding.parq.no.0", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("onboarding.continue", in: app).isEnabled)
        answerEveryQuestionNo(in: app)
        try audit(app)
        tap("onboarding.continue", in: app)

        // The disclaimer must be accepted.
        XCTAssertFalse(element("onboarding.continue", in: app).isEnabled)
        try audit(app)
        let accept = app.switches["onboarding.disclaimer"]
        XCTAssertTrue(accept.waitForExistence(timeout: Self.timeout))
        // The switch itself, at the row's trailing end: tapping the label does not toggle it.
        accept.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        tap("onboarding.continue", in: app)

        XCTAssertTrue(element("onboarding.connectGarmin", in: app).waitForExistence(timeout: Self.timeout))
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
