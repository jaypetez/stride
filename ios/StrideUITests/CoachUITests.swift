import XCTest

/// The AI coach (IOS-051) on the simulator: opened by its deep link, off by default, turned on with a key, shown in
/// You, and accessible on iPhone and iPad (audited with the shared `AuditRules`). Nothing here reaches Anthropic:
/// the user never allows sending facts, and the app's store has nothing to explain.
final class CoachUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    @MainActor
    private func launch(_ extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        // Onboarding done, a fresh navigation (`NavigationStore.key`) and no consent to send anything. Demo mode is
        // off whatever an earlier suite saved, so the store is the real, empty one in any suite order (#975).
        let base = [
            "-onboardingComplete", "YES",
            "-navigation", "<data></data>",
            "-coachConsentVersion", "0",
            "-demoMode", "NO",
        ]
        app.launchArguments = base + extra
        app.launch()
        return app
    }

    @MainActor
    private func openCoach(in app: XCUIApplication) throws {
        app.open(try XCTUnwrap(URL(string: "stride://coach")))
        let screen = app.descendants(matching: .any)["screen.coach"].firstMatch
        XCTAssertTrue(screen.waitForExistence(timeout: Self.timeout))
    }

    /// Turns `toggle` on and checks that it is on. On CI the simulator sometimes never delivers a tap (#858: the
    /// recording shows the touch on the switch and nothing happening), so a switch that is still off after ten seconds
    /// gets one more. It fails here if the switch stays off, rather than four steps later when "Turn on coach" only
    /// asks to accept the note.
    @MainActor
    private func switchOn(_ toggle: XCUIElement) {
        let hittable = NSPredicate(format: "isHittable == true")
        _ = XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: hittable, object: toggle)], timeout: Self.timeout)
        let isOn = NSPredicate(format: "value == '1'")
        for _ in 0..<2 {
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
            let turnedOn = XCTNSPredicateExpectation(predicate: isOn, object: toggle)
            if XCTWaiter.wait(for: [turnedOn], timeout: 10) == .completed { break }
        }
        XCTAssertEqual(toggle.value as? String, "1", "The switch did not turn on")
    }

    @MainActor
    func testCoachIsOffByDefaultAndPassesTheAccessibilityAudit() throws {
        let app = launch(["-coachEnabled", "NO"])
        try openCoach(in: app)
        XCTAssertTrue(app.buttons["coach.turnOn"].waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["coach.ask"].exists)
        try AuditRules.audit(app)
    }

    @MainActor
    func testTurningOnShowsTheCoachAndTurningOffDeletesTheKey() throws {
        let app = launch()
        try openCoach(in: app)
        let turnOn = app.buttons["coach.turnOn"]
        if turnOn.waitForExistence(timeout: Self.timeout) {
            let caveat = app.switches["coach.caveat"]
            XCTAssertTrue(caveat.exists)
            switchOn(caveat)
            let key = app.secureTextFields["coach.key"]
            key.tap()
            key.typeText("sk-ant-ui-test-key")
            turnOn.tap()
        }
        let turnOff = app.buttons["coach.turnOff"]
        XCTAssertTrue(turnOff.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.buttons["coach.subject.trend"].exists)
        try AuditRules.audit(app)
        turnOff.tap()
        XCTAssertTrue(app.buttons["coach.turnOn"].waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testYouShowsWhetherFactsMayBeSentToAnthropic() {
        let app = launch()
        app.openDestination("You", id: "you")
        let data = app.buttons["you.data"].firstMatch
        XCTAssertTrue(data.waitForExistence(timeout: Self.timeout))
        for _ in 0..<8 where !data.isHittable {
            app.swipeUp()
        }
        data.tap()
        let status = app.descendants(matching: .any)["you.coachConsent"].firstMatch
        XCTAssertTrue(status.waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["you.coachWithdraw"].exists)
    }
}
