import UIKit
import XCTest

/// Every top-level screen's accessibility audit in dark mode (IOS-061), on the iPhone and the iPad runs: Today, Plan,
/// Progress's Overview, Runs and Records, and You. Each feature's own UI tests audit it in light mode, scrolled and at
/// every text size; this suite adds the dark appearance for the top screenful at rest, where a dark-only colour pair
/// would show. The narrow ignores are `AuditRules`' (each with its reason and run).
///
/// The checks run one at a time, as `PlanUITests` does on iPad, where all at once can outlast the audit's own time
/// limit, and contrast reports are measured against the screen's pixels (`measuresContrast`), as the scrolled
/// Fitness audits do. The text-size checks (Dynamic Type, clipped text) are the light suites' and are not repeated.
final class AccessibilityAuditTests: XCTestCase {
    private static let timeout: TimeInterval = 90

    private static let restingChecks: [XCUIAccessibilityAuditType] = [
        .contrast, .elementDetection, .hitRegion, .sufficientElementDescription, .trait,
    ]

    /// On iPad the audit reports "Potentially inaccessible text" with no element wherever a multi-column page rests,
    /// a false alarm (#842's probes, runs 49810676681 and 49878108650); the Fitness audits skip it on iPad too.
    @MainActor
    private static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
            "-StrideNoMapTiles",
            // The app alone in dark mode: the simulator's own appearance would outlive this suite and leak into the
            // ones after it (run 50669779141: AppShellUITests and CoachUITests failed after it).
            "-StrideAppearance", "dark",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// A segment of Progress's switch, then its screen.
    @MainActor
    private func openView(_ view: String, screen id: String, in app: XCUIApplication) {
        let segment = app.buttons["progress.segment.\(view)"].firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: Self.timeout), "no \(view) segment")
        segment.tap()
        if !element("screen.\(id)", in: app).waitForExistence(timeout: 10) {
            segment.tap()
        }
        XCTAssertTrue(element("screen.\(id)", in: app).waitForExistence(timeout: Self.timeout), "\(view) did not open")
    }

    /// Lets the sidebar's selection and the screen's first load finish: mid-animation, a highlight passes under text
    /// and the audit would measure the text against it.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    private func auditDark(_ app: XCUIApplication) throws {
        settle()
        for check in Self.restingChecks {
            try AuditRules.audit(app, for: check, skipUnattributedText: Self.isPad, measuresContrast: true)
        }
    }

    @MainActor
    func testTodayInDarkPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("Today", id: "today", timeout: Self.timeout)
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        try auditDark(app)
    }

    /// The plan or, when no plan is saved yet, its builder form: whichever the demo database holds today.
    @MainActor
    func testPlanInDarkPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        let form = element("plan.builder.hero", in: app)
        let plan = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !plan.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        XCTAssertTrue(form.exists || plan.exists, "neither the plan nor its form showed")
        try auditDark(app)
    }

    @MainActor
    func testProgressOverviewInDarkPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        openView("overview", screen: "fitness", in: app)
        try auditDark(app)
    }

    @MainActor
    func testRunsInDarkPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        openView("runs", screen: "runs", in: app)
        try auditDark(app)
    }

    @MainActor
    func testRecordsInDarkPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        openView("records", screen: "races", in: app)
        try auditDark(app)
    }

    @MainActor
    func testYouInDarkPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("You", id: "you", timeout: Self.timeout)
        try auditDark(app)
    }
}
