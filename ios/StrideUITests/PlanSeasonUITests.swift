import XCTest

/// Plan → Season (IOS-125) in demo mode on a pinned day: it passes the accessibility audit, and a week opens in This week.
final class PlanSeasonUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES", "-navigation", "<data></data>", "-StrideDemo", "-StrideNow",
            "2026-12-10T12:00:00Z",
        ]
        app.launch()
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication) {
        // On iPad's split the window's centre is over the agenda: the swipes go to the page beside it.
        let detail = element("plan.detail", in: app)
        let page = detail.exists ? detail : app
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            page.swipeUp()
            swipes += 1
        }
    }

    /// The demo keeps a plan between launches; without one the form makes it.
    @MainActor
    private func showSeason(in app: XCUIApplication) {
        let form = element("plan.builder.hero", in: app)
        let content = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if form.exists {
            let create = element("plan.create", in: app)
            scroll(to: create, in: app)
            app.tapWhenEnabled(create, timeout: Self.timeout)
        }
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout))
        element("plan.segment.season", in: app).tap()
        XCTAssertTrue(element("plan.season.card", in: app).waitForExistence(timeout: Self.timeout))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    func testTheSeasonPassesTheAccessibilityAudit() throws {
        let app = launch()
        showSeason(in: app)
        for check: XCUIAccessibilityAuditType in [
            .contrast, .elementDetection, .hitRegion, .sufficientElementDescription, .trait, .textClipped,
            .dynamicType,
        ] {
            try AuditRules.audit(app, for: check)
        }
    }

    @MainActor
    func testAWeekOpensInThisWeek() {
        let app = launch()
        showSeason(in: app)
        let week = app.buttons["plan.season.week.3"].firstMatch
        scroll(to: week, in: app)
        week.tap()
        XCTAssertTrue(element("plan.hero", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("plan.season.card", in: app).exists)
        // The season was scrolled down; This week starts at its top all the same.
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 1)
        XCTAssertGreaterThanOrEqual(element("plan.hero", in: app).frame.minY, 0)
        if !element("plan.detail", in: app).exists {
            XCTAssertTrue(element("plan.week.3", in: app).waitForExistence(timeout: Self.timeout))
        }
    }
}
