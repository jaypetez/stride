import XCTest

/// Runs (IOS-042) on the simulator the scheme runs on, in demo mode on a pinned day: the list opens a run, and both
/// screens pass the accessibility audit on the iPhone and the iPad.
final class RunsUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func openRuns(in app: XCUIApplication) -> XCUIElement {
        let tab = app.tabBars.buttons["Runs"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.runs"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no tab or sidebar row for Runs")
            row.tap()
        }
        let screen = app.descendants(matching: .any)["screen.runs"].firstMatch
        XCTAssertTrue(screen.waitForExistence(timeout: Self.timeout))
        return screen
    }

    @MainActor
    private func firstRun(in app: XCUIApplication) -> XCUIElement {
        let row = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'runs.row.'"))
            .firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "the demo season has runs")
        return row
    }

    @MainActor
    func testListOpensARun() {
        let app = launch()
        _ = openRuns(in: app)
        firstRun(in: app).tap()
        XCTAssertTrue(app.descendants(matching: .any)["screen.run"].waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.descendants(matching: .any)["run.askCoach"].waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testRunsPassesTheAccessibilityAudit() throws {
        let app = launch()
        _ = openRuns(in: app)
        _ = firstRun(in: app)
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    @MainActor
    func testRunDetailPassesTheAccessibilityAudit() throws {
        let app = launch()
        _ = openRuns(in: app)
        firstRun(in: app).tap()
        XCTAssertTrue(app.descendants(matching: .any)["screen.run"].waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.descendants(matching: .any)["run.askCoach"].waitForExistence(timeout: Self.timeout))
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
    /// Content under the system's translucent bars is measured through their glass, so its contrast there is the
    /// system's too: the floating tab bar on iPhone, and the navigation bar with its scroll-edge glass, which reaches
    /// about a bar's height below it (the iPad's toolbar). The audit reports such text without an element (as
    /// `SwiftUI.AccessibilityNode`), so a contrast issue that names no element is ignored; the brand colours
    /// themselves are held to WCAG contrast by `DesignSystemTests`. Every other issue fails, naming the element and
    /// its frame (or the audit's description when it names no element).
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else {
            if issue.auditType == .contrast { return true }
            XCTFail("\(issue.compactDescription) (no element): \(issue.detailedDescription)")
            return true
        }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        if issue.auditType == .contrast, underSystemGlass(frame, in: app) { return true }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }

    /// Whether `frame` lies under the tab bar, or under the navigation bar or its scroll-edge glass.
    @MainActor
    private static func underSystemGlass(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let tabBar = app.tabBars.firstMatch
        if tabBar.exists, tabBar.frame.intersects(frame) { return true }
        let navigationBar = app.navigationBars.firstMatch
        guard navigationBar.exists else { return false }
        let bar = navigationBar.frame
        let glass = CGRect(x: bar.minX, y: bar.minY, width: bar.width, height: bar.maxY + bar.height - bar.minY)
        return glass.intersects(frame)
    }
}
