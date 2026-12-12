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

    /// The demo database keeps a plan between launches on the same day: delete it so the form shows. The form is
    /// known by its plan-type picker, the plan by its summary sentence.
    @MainActor
    private func showForm(in app: XCUIApplication) {
        openPlan(in: app)
        let form = element("plan.kind", in: app)
        let content = element("plan.summary", in: app)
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
        XCTAssertTrue(element("plan.summary", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func deletePlan(in app: XCUIApplication) {
        let delete = app.buttons["plan.delete"].firstMatch
        XCTAssertTrue(delete.waitForExistence(timeout: Self.timeout))
        delete.tap()
        let confirm = app.buttons["Delete"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        confirm.tap()
    }

    /// Lets the sidebar's selection animation finish: mid-animation, its highlight passes under the rows between the
    /// old and the new selection, and the audit would measure them against it.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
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
        deletePlan(in: app)
        XCTAssertTrue(element("plan.kind", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testTheFormPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        // The last tap was on the sidebar, which keeps its focus there: tap the already selected plan type so the
        // form, not the sidebar row, is what the audit sees focused.
        element("plan.kind", in: app).buttons.firstMatch.tap()
        settle()
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    @MainActor
    func testThePlanPassesTheAccessibilityAudit() throws {
        let app = launch()
        showForm(in: app)
        createPlan(in: app)
        settle()
        try app.performAccessibilityAudit { issue in
            Self.handle(issue, in: app)
        }
    }

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
    /// Contrast and Dynamic Type are not judged for text that is not wholly in the clear area (``isInClearArea``):
    /// under a bar's glass or cut by the window's edge. Sidebar rows are the shell's and audited by
    /// `AppShellUITests`, so no issue inside one is judged here. Every other issue fails, naming the element, with a
    /// screenshot attached.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        // Until #820 merges: this copies its element-less contrast rule; then use `AuditRules.handle(issue, in:)`.
        guard let element = issue.element else {
            // A contrast issue the audit cannot attribute to an element comes from bar or sidebar glass.
            if issue.auditType == .contrast { return true }
            XCTFail("\(issue.compactDescription) (no element): \(issue.detailedDescription)")
            return true
        }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        let partlyCovered = issue.auditType == .contrast || issue.auditType == .dynamicType
        if partlyCovered && !isInClearArea(frame, in: app) { return true }
        // The shell's sidebar is audited by AppShellUITests; this test judges only the plan screen.
        if isInSidebarRow(frame, in: app) { return true }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "audit: \(element.label)"
        shot.lifetime = .keepAlways
        XCTContext.runActivity(named: "Audit issue") { $0.add(shot) }
        let kind = "type \(element.elementType.rawValue), id '\(element.identifier)'"
        XCTFail("\(issue.compactDescription): '\(element.label)' \(kind) at \(frame)")
        return true
    }

    /// How far the bars' scroll-edge effect fades the content next to them, in points.
    private static let edgeEffect: CGFloat = 32
    /// Without a tab bar, the bottom edge: the home indicator's safe area plus the edge effect. Text there leaves the
    /// window when the audit grows it, so its Dynamic Type cannot be judged either.
    private static let bottomEdge: CGFloat = 72

    /// True when the frame lies wholly in the clear part of the window: below every navigation bar and above the
    /// tab bar (or the window's bottom), clear of the bars' scroll-edge effect. Text scrolled under a bar's glass, or
    /// cut by the window's edge, is measured against the blur and cannot be judged.
    @MainActor
    private static func isInClearArea(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let window = app.windows.firstMatch.frame
        let bars = app.navigationBars.allElementsBoundByIndex.filter {
            $0.frame.minX <= frame.midX && $0.frame.maxX >= frame.midX
        }
        let top = bars.map(\.frame.maxY).max() ?? window.minY
        let tabBar = app.tabBars.firstMatch
        let bottom = tabBar.exists ? tabBar.frame.minY - edgeEffect : window.maxY - bottomEdge
        return frame.minY >= top + edgeEffect && frame.maxY <= bottom
    }

    @MainActor
    private static func isInSidebarRow(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        return rows.allElementsBoundByIndex.contains { $0.frame.contains(frame) }
    }
}
