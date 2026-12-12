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

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
    /// Contrast and Dynamic Type are judged only for elements wholly in the clear area (``isInClearArea``), not under
    /// a bar's glass or cut by the window's edge. Sidebar rows are the shell's: their text clipping and contrast are
    /// skipped (`AppShellUITests` audits the shell). Every other issue fails, naming the element, with a screenshot attached.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else { return false }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        let partlyCovered = issue.auditType == .contrast || issue.auditType == .dynamicType
        if partlyCovered && !isInClearArea(frame, in: app) { return true }
        // The sidebar is the shell's, audited by AppShellUITests: here a row the deep link left highlighted (iPad)
        // is measured against the system's selection grey.
        let shellIssue = issue.auditType == .textClipped || issue.auditType == .contrast
        if shellIssue && isInSidebarRow(frame, in: app) { return true }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "audit: \(element.label)"
        shot.lifetime = .keepAlways
        XCTContext.runActivity(named: "Audit issue") { $0.add(shot) }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }

    /// How far the bars' scroll-edge effect fades the content next to them, in points.
    private static let edgeEffect: CGFloat = 32

    /// True when the frame lies wholly in the clear part of the window: below every navigation bar and above the
    /// tab bar (or the window's bottom), clear of the bars' scroll-edge effect.
    @MainActor
    private static func isInClearArea(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let window = app.windows.firstMatch.frame
        let bars = app.navigationBars.allElementsBoundByIndex.filter {
            $0.frame.minX <= frame.midX && $0.frame.maxX >= frame.midX
        }
        let top = bars.map(\.frame.maxY).max() ?? window.minY
        let tabBar = app.tabBars.firstMatch
        let bottom = tabBar.exists ? tabBar.frame.minY : window.maxY
        return frame.minY >= top + edgeEffect && frame.maxY <= bottom - edgeEffect
    }

    @MainActor
    private static func isInSidebarRow(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        return rows.allElementsBoundByIndex.contains { $0.frame.contains(frame) }
    }
}
