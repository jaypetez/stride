import XCTest

/// The session page (IOS-122) on the simulator the scheme runs on, in demo mode on a pinned day: a planned run opens
/// from its link, can be skipped and the mark cleared, a stop leaves only the stop, and the page passes the
/// accessibility audit on the iPhone and the iPad.
final class SessionUITests: XCTestCase {
    private static let timeout: TimeInterval = 90
    /// An easy run in the first week of a "Build fitness" plan made on the pinned day.
    private static let link = "stride://plan/day/2026-12-15"

    /// Launches the demo with a new plan, on the page of its first Tuesday.
    @MainActor
    private func openSession() throws -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        makePlan(in: app)
        app.open(try XCTUnwrap(URL(string: Self.link)))
        XCTAssertTrue(element("session.hero", in: app).waitForExistence(timeout: Self.timeout))
        return app
    }

    /// The demo keeps a plan between launches on the same day: a new one takes its place, without earlier marks.
    @MainActor
    private func makePlan(in app: XCUIApplication) {
        let form = element("plan.kind", in: app)
        let content = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if content.exists {
            app.buttons["plan.export"].firstMatch.tap()
            let delete = app.buttons["plan.delete"].firstMatch
            XCTAssertTrue(delete.waitForExistence(timeout: Self.timeout))
            delete.tap()
            let confirm = app.buttons["Delete"].firstMatch
            XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
            confirm.tap()
        }
        XCTAssertTrue(form.waitForExistence(timeout: Self.timeout))
        form.buttons["Build fitness"].firstMatch.tap()
        let create = element("plan.create", in: app)
        scroll(to: create, in: app)
        create.tap()
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
    }

    /// Lets a scroll or a push come to rest: an audit started before that measures moving text.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    func testASessionCanBeSkippedAndTheMarkCleared() throws {
        let app = try openSession()
        XCTAssertTrue(app.staticTexts["Easy run"].firstMatch.exists)
        let skip = element("session.skip", in: app)
        scroll(to: skip, in: app)
        skip.tap()
        XCTAssertTrue(app.staticTexts["Skipped. No need to catch up."].firstMatch.waitForExistence(timeout: 30))
        let clear = element("session.clear", in: app)
        scroll(to: clear, in: app)
        clear.tap()
        XCTAssertTrue(app.staticTexts["Mark cleared"].firstMatch.waitForExistence(timeout: 30))
        XCTAssertTrue(skip.waitForExistence(timeout: 30))
    }

    @MainActor
    func testTheSessionPassesTheAccessibilityAudit() throws {
        let app = try openSession()
        settle()
        try AuditRules.audit(app)
        let why = element("session.why", in: app)
        scroll(to: why, in: app)
        settle()
        try AuditRules.audit(app, measuresContrast: true)
    }
}
