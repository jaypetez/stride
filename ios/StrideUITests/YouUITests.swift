import XCTest

/// You (IOS-050) on the simulator the scheme runs on, in demo mode on a pinned day: the screen and its profile form
/// and licences pass the accessibility audit, a setting takes effect at once, and "Delete all data" asks first.
final class YouUITests: XCTestCase {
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
    private func openYou(in app: XCUIApplication) {
        let tab = app.tabBars.buttons["You"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.you"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no tab or sidebar row for You")
            row.tap()
        }
        let content = app.descendants(matching: .any)["you.content"].firstMatch
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout), "You's cards are on screen")
    }

    @MainActor
    func testYouPassesTheAccessibilityAudit() throws {
        let app = launch()
        openYou(in: app)
        try AuditRules.audit(app)
    }

    @MainActor
    func testUnitsTakeEffectAtOnce() {
        let app = launch()
        openYou(in: app)
        let miles = app.buttons["you.units.imperial"]
        XCTAssertTrue(miles.waitForExistence(timeout: Self.timeout))
        miles.tap()
        XCTAssertTrue(miles.isSelected)
        app.buttons["you.units.metric"].tap()
        XCTAssertTrue(app.buttons["you.units.metric"].isSelected)
    }

    @MainActor
    func testDeleteAllDataAsksFirst() {
        let app = launch()
        openYou(in: app)
        let delete = app.buttons["you.delete"]
        for _ in 0..<6 where !delete.isHittable {
            app.swipeUp()
        }
        delete.tap()
        let confirm = app.buttons["you.deleteConfirm"]
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        // Cancel: nothing is deleted. Where the dialog has no Cancel button (an iOS 26 popover), a tap outside it is
        // the cancel.
        let cancel = app.buttons["you.deleteCancel"].firstMatch
        if cancel.exists {
            cancel.tap()
        } else {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15)).tap()
        }
        XCTAssertTrue(confirm.waitForNonExistence(timeout: Self.timeout), "the dialog closes")
        XCTAssertTrue(app.descendants(matching: .any)["you.content"].firstMatch.exists)
    }

    @MainActor
    func testProfileEditPassesTheAccessibilityAudit() throws {
        let app = launch()
        openYou(in: app)
        app.buttons["you.profile"].firstMatch.tap()
        XCTAssertTrue(app.descendants(matching: .any)["screen.profileEdit"].waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.textFields["profile.name"].waitForExistence(timeout: Self.timeout))
        try AuditRules.audit(app)
    }

    @MainActor
    func testLicencesPassTheAccessibilityAudit() throws {
        let app = launch()
        openYou(in: app)
        let licences = app.buttons["you.licences"]
        for _ in 0..<8 where !licences.isHittable {
            app.swipeUp()
        }
        licences.tap()
        XCTAssertTrue(app.descendants(matching: .any)["screen.licences"].waitForExistence(timeout: Self.timeout))
        try AuditRules.audit(app)
    }
}
