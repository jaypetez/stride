import XCTest

/// The AI coach (IOS-051) on the simulator: opened by its deep link, off by default, turned on with a key, shown in
/// You, and accessible on iPhone and iPad. Nothing here reaches Anthropic: the user never allows sending facts, and the
/// app's store has nothing to explain.
final class CoachUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    @MainActor
    private func launch(_ extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        // Onboarding done, a fresh navigation (`NavigationStore.key`) and no consent to send anything.
        app.launchArguments =
            ["-onboardingComplete", "YES", "-navigation", "<data></data>", "-coachAIConsent", "NO"] + extra
        app.launch()
        return app
    }

    @MainActor
    private func openCoach(in app: XCUIApplication) throws {
        app.open(try XCTUnwrap(URL(string: "stride://coach")))
        let screen = app.descendants(matching: .any)["screen.coach"].firstMatch
        XCTAssertTrue(screen.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testCoachIsOffByDefaultAndPassesTheAccessibilityAudit() throws {
        let app = launch(["-coachEnabled", "NO"])
        try openCoach(in: app)
        XCTAssertTrue(app.buttons["coach.turnOn"].waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["coach.ask"].exists)
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    @MainActor
    func testTurningOnShowsTheCoachAndTurningOffDeletesTheKey() throws {
        let app = launch()
        try openCoach(in: app)
        let turnOn = app.buttons["coach.turnOn"]
        if turnOn.waitForExistence(timeout: Self.timeout) {
            let caveat = app.switches["coach.caveat"]
            XCTAssertTrue(caveat.exists)
            caveat.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
            let key = app.secureTextFields["coach.key"]
            key.tap()
            key.typeText("sk-ant-ui-test-key")
            turnOn.tap()
        }
        let turnOff = app.buttons["coach.turnOff"]
        XCTAssertTrue(turnOff.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.buttons["coach.subject.trend"].exists)
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
        turnOff.tap()
        XCTAssertTrue(app.buttons["coach.turnOn"].waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testYouShowsWhetherFactsMayBeSentToAnthropic() {
        let app = launch()
        let tab = app.tabBars.buttons["You"]
        if tab.exists {
            tab.tap()
        } else {
            app.descendants(matching: .any)["nav.you"].firstMatch.tap()
        }
        let status = app.descendants(matching: .any)["you.coachConsent"].firstMatch
        XCTAssertTrue(status.waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["you.coachWithdraw"].exists)
    }

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's
    /// (as in `AppShellUITests`); every other issue fails, naming the element.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else { return false }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }
}
