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

    /// The Morning report switch (IOS-105) is off until turned on, and its card says iOS picks the exact time. Not
    /// switched on here: that would raise the system's notification prompt.
    @MainActor
    func testMorningReportSwitchIsOffAndSaysIOSDecides() {
        let app = launch()
        openYou(in: app)
        let toggle = app.switches["you.morningReport"].firstMatch
        for _ in 0..<6 where !(toggle.exists && toggle.isHittable) {
            app.swipeUp()
        }
        XCTAssertTrue(toggle.waitForExistence(timeout: Self.timeout), "the Morning report switch is in You")
        XCTAssertEqual(toggle.value as? String, "0", "off by default")
        XCTAssertFalse(app.descendants(matching: .any)["you.morningReportTime"].exists, "no time while off")
        let note = NSPredicate(format: "label CONTAINS %@", "iOS decides exactly when")
        XCTAssertTrue(app.staticTexts.matching(note).firstMatch.exists, "the card says iOS picks the time")
    }

    @MainActor
    func testDeleteAllDataAsksFirst() {
        let app = launch()
        openYou(in: app)
        let delete = app.buttons["you.delete"]
        for _ in 0..<8 where !delete.isHittable {
            app.swipeUp()
        }
        delete.tap()
        // iOS exposes an alert's button as a button inside a button, both with its identifier: take the first.
        let confirm = app.buttons["you.deleteConfirm"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        // Cancel: nothing is deleted.
        let cancel = app.buttons["you.deleteCancel"].firstMatch
        XCTAssertTrue(cancel.waitForExistence(timeout: Self.timeout))
        cancel.tap()
        XCTAssertTrue(confirm.waitForNonExistence(timeout: Self.timeout), "the dialog closes")
        XCTAssertTrue(app.descendants(matching: .any)["you.content"].firstMatch.exists)
    }

    /// IOS-090: the Apple Health switch is in You, off by default. Demo mode never reads Apple Health, so a tap says
    /// why and leaves it off, without HealthKit's permission sheet; the card passes the audit.
    @MainActor
    func testAppleHealthSwitchStaysOffInDemoMode() throws {
        let app = launch()
        openYou(in: app)
        let toggle = app.switches["you.appleHealth"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: Self.timeout), "the Apple Health switch is in You")
        for _ in 0..<4 where !toggle.isHittable {
            app.swipeUp()
        }
        XCTAssertEqual(toggle.value as? String, "0", "off by default")
        try AuditRules.audit(app)
        // A SwiftUI toggle's label does not flip it: tap the switch itself.
        let control = toggle.switches.firstMatch
        (control.exists ? control : toggle).tap()
        let message = app.staticTexts["you.message"]
        XCTAssertTrue(message.waitForExistence(timeout: Self.timeout), "the tap says why it stays off")
        XCTAssertTrue(message.label.localizedCaseInsensitiveContains("demo"))
        XCTAssertEqual(toggle.value as? String, "0", "demo mode leaves it off")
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
