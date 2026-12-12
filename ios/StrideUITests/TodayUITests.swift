import XCTest

/// Today (IOS-041) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day: every
/// card appears, the last run opens the run, and the accessibility audit passes on each part of the screen (iPhone and
/// iPad runs).
final class TodayUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        let tab = app.tabBars.buttons["Today"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.today"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Today")
            row.tap()
        }
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// Swipes up until `element` exists, at most a dozen times.
    @MainActor
    private func scroll(to element: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !element.exists && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
    }

    @MainActor
    func testDemoSeasonShowsEveryCard() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["today.readiness", "today.nextWorkout", "today.lastRun", "today.week", "today.wellness"] {
            let card = element(id, in: app)
            scroll(to: card, in: app)
            XCTAssertTrue(card.exists, id)
        }
    }

    @MainActor
    func testLastRunOpensTheRun() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        let lastRun = element("today.lastRun", in: app)
        scroll(to: lastRun, in: app)
        XCTAssertTrue(lastRun.exists)
        lastRun.tap()
        XCTAssertTrue(element("screen.run", in: app).waitForExistence(timeout: 30))
    }

    @MainActor
    func testTodayPassesTheAccessibilityAudit() throws {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        // Audit each screenful from the sync status at the top to wellness at the bottom.
        for _ in 0..<6 {
            Self.unnamedIssues = 0
            try app.performAccessibilityAudit { issue in
                Self.handle(issue, in: app)
            }
            if Self.unnamedIssues > 0 {
                XCTFail("(no element) candidates: \(Self.smallControls(in: app))")
            }
            app.swipeUp()
        }
    }

    /// The system draws the navigation bar's title over its glass, and the bars' glass shows whatever scrolls under
    /// it, so their contrast is not the screen's: titles are skipped, and a contrast report for an element under the
    /// tab bar or the navigation bar is skipped. A sidebar row's "Text clipped" report comes and goes with identical
    /// code while the label is whole (as in AppShellUITests). Every other issue fails, naming the element.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else {
            // Fails like every other issue, with what the audit says about it and the controls that could be meant.
            unnamedIssues += 1
            XCTFail("(no element) \(issue.compactDescription): \(issue.detailedDescription)")
            return true
        }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        // The shell's sidebar is AppShellUITests' to audit (iPadOS 26's glass sidebar gives false contrast reports).
        if isInSidebarRow(frame, in: app) { return true }
        if issue.auditType == .contrast, isUnderBars(frame, in: app) { return true }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }

    /// Issues without an element in the current audit: the small controls are listed after it (querying inside the
    /// handler makes the audit time out).
    @MainActor private static var unnamedIssues = 0

    /// The interactive elements under 44 pt on a side, to name what a "Hit area" report without an element means.
    @MainActor
    private static func smallControls(in app: XCUIApplication) -> String {
        let types: [XCUIElement.ElementType] = [.button, .link, .cell, .switch, .slider, .textField, .image]
        let small = types.flatMap { type in
            app.descendants(matching: type).allElementsBoundByIndex.filter { element in
                element.isHittable && (element.frame.width < 44 || element.frame.height < 44)
            }
        }
        let names = small.prefix(30).map { element in
            "[\(element.elementType.rawValue) '\(element.label)' id=\(element.identifier) \(element.frame)]"
        }
        return "small: " + names.joined(separator: " ")
    }

    @MainActor
    private static func isInSidebarRow(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        return rows.allElementsBoundByIndex.contains { $0.frame.contains(frame) }
    }

    /// iOS 26 fades scrolling content into the bars' glass (the scroll edge effect) a little before it reaches them,
    /// so a contrast report that close to a bar is the system's, not the screen's.
    @MainActor
    private static func isUnderBars(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let bars = app.tabBars.allElementsBoundByIndex + app.navigationBars.allElementsBoundByIndex
        return bars.contains { $0.frame.insetBy(dx: 0, dy: -scrollEdge).intersects(frame) }
    }

    /// How far the scroll edge effect reaches past a bar.
    private static let scrollEdge: CGFloat = 64
}
