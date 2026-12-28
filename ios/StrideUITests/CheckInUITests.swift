import XCTest

/// The kept illness check-in (#1134) on Today, in demo mode on a pinned day: a warning sign pauses training there with
/// or without a plan, the sheet passes the accessibility audit, and only a clinician's clearance ends the pause.
final class CheckInUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts on Today.
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        let tab = app.tabBars.buttons["Today"]
        if tab.exists {
            tab.tap()
        } else {
            let row = element("nav.today", in: app)
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Today")
            row.tap()
        }
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication, upwards: Bool = false) {
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            if upwards { app.swipeDown() } else { app.swipeUp() }
            swipes += 1
        }
    }

    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    func testAWarningSignPausesTrainingUntilCleared() throws {
        let app = launchToday()
        let open = element("today.checkin", in: app)
        scroll(to: open, in: app)
        settle()
        open.tap()
        let cardiac = element("plan.checkIn.CARDIAC", in: app)
        XCTAssertTrue(cardiac.waitForExistence(timeout: 30))
        cardiac.tap()
        let submit = element("plan.checkIn.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("plan.checkIn.cleared", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app)
        let close = element("plan.checkIn.close", in: app)
        scroll(to: close, in: app)
        settle()
        close.tap()

        // Today says so first, and a clinician's clearance ends it.
        let cleared = element("plan.checkIn.cleared", in: app)
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: 30))
        scroll(to: cleared, in: app, upwards: true)
        settle()
        cleared.tap()
        let confirm = app.buttons["Yes, I am cleared to train"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 30))
        confirm.tap()
        XCTAssertTrue(element("plan.checkIn.hold", in: app).waitForNonExistence(timeout: Self.timeout))
    }
}
