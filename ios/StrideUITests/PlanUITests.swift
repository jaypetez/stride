import XCTest

/// Plan (IOS-046) on the simulator the scheme runs on, in demo mode on a pinned day: the builder form makes a plan
/// from the demo season, the plan can be deleted, and both the form and the plan pass the accessibility audit on the
/// iPhone and the iPad.
final class PlanUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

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
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func openPlan(in app: XCUIApplication) {
        let tab = app.tabBars.buttons["Plan"]
        if tab.exists {
            tab.tap()
        } else {
            let row = element("nav.plan", in: app)
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no tab or sidebar row for Plan")
            row.tap()
        }
        XCTAssertTrue(element("screen.plan", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// The demo database keeps a plan between launches on the same day: delete it so the form shows.
    @MainActor
    private func showForm(in app: XCUIApplication) {
        openPlan(in: app)
        let form = element("plan.form", in: app)
        let content = element("plan.content", in: app)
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
        XCTAssertTrue(element("plan.content", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func deletePlan(in app: XCUIApplication) {
        let delete = element("plan.delete", in: app)
        scrollTo(delete, in: app)
        delete.tap()
        let confirm = app.buttons["Delete"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        confirm.tap()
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
        XCTAssertTrue(element("plan.header", in: app).exists || element("plan.week.1", in: app).exists)
        deletePlan(in: app)
        XCTAssertTrue(element("plan.form", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheFormPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    @MainActor
    func testThePlanPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's,
    /// and so is the contrast of content scrolled under the tab bar's glass; every other issue fails, naming the
    /// element.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else { return false }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        let tabBar = app.tabBars.firstMatch
        if issue.auditType == .contrast && tabBar.exists && tabBar.frame.intersects(frame) { return true }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }
}
