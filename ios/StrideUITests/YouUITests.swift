import UIKit
import XCTest

/// You (IOS-050, IOS-134) on the simulator the scheme runs on, on a pinned day and mostly in demo mode: the first page and each
/// page behind it pass the accessibility audit, a setting takes effect at once, the theme survives a relaunch, and
/// "Delete all data" asks first.
final class YouUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    @MainActor
    private func launch(demo: Bool = true) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        // The app remembers the demo of an earlier test: without it, say so.
        app.launchArguments += demo ? ["-StrideDemo"] : ["-demoMode", "NO"]
        app.launch()
        return app
    }

    @MainActor
    private func openYou(in app: XCUIApplication) {
        app.openDestination("You", id: "you", timeout: Self.timeout)
        let profile = app.buttons["you.profile"].firstMatch
        XCTAssertTrue(profile.waitForExistence(timeout: Self.timeout), "You's first page is on screen")
    }

    /// Taps the button `id`, scrolling to it first.
    @MainActor
    private func tap(_ id: String, in app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
        let button = app.buttons[id].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: Self.timeout), "no \(id)", file: file, line: line)
        for _ in 0..<8 where !button.isHittable {
            app.swipeUp()
        }
        button.tap()
    }

    /// Opens a page from the first one: pushed on iPhone, beside it on a wide iPad.
    @MainActor
    private func openPage(_ row: String, screen: String, in app: XCUIApplication) {
        openYou(in: app)
        tap(row, in: app)
        XCTAssertTrue(app.descendants(matching: .any)[screen].firstMatch.waitForExistence(timeout: Self.timeout))
    }

    // MARK: - Accessibility

    @MainActor
    func testYouPassesTheAccessibilityAudit() throws {
        let app = launch()
        openYou(in: app)
        try AuditRules.audit(app)
    }

    @MainActor
    func testConnectionsPassesTheAccessibilityAudit() throws {
        let app = launch()
        openPage("you.connections", screen: "screen.connections", in: app)
        try AuditRules.audit(app)
    }

    @MainActor
    func testNotificationsPassesTheAccessibilityAudit() throws {
        let app = launch()
        openPage("you.notifications", screen: "screen.notifications", in: app)
        try AuditRules.audit(app)
    }

    @MainActor
    func testDataAndPrivacyPassesTheAccessibilityAudit() throws {
        let app = launch()
        openPage("you.data", screen: "screen.dataPrivacy", in: app)
        try AuditRules.audit(app)
        // The demo has the runner's own data behind it: the way out stands in the place of "Delete all data".
        XCTAssertTrue(app.buttons["you.data.exitDemo"].firstMatch.waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(app.buttons["you.delete"].firstMatch.exists)
    }

    @MainActor
    func testAboutAndLicencesPassTheAccessibilityAudit() throws {
        let app = launch()
        openPage("you.about", screen: "screen.about", in: app)
        try AuditRules.audit(app)
        tap("you.licences", in: app)
        XCTAssertTrue(app.descendants(matching: .any)["screen.licences"].waitForExistence(timeout: Self.timeout))
        try AuditRules.audit(app)
    }

    @MainActor
    func testProfileEditPassesTheAccessibilityAudit() throws {
        let app = launch()
        openPage("you.profile", screen: "screen.profileEdit", in: app)
        XCTAssertTrue(app.textFields["profile.name"].waitForExistence(timeout: Self.timeout))
        try AuditRules.audit(app)
    }

    @MainActor
    func testGoalRacePassesTheAccessibilityAudit() throws {
        let app = launch()
        openYou(in: app)
        // By its link: the first page's row or button depends on whether an earlier test left a race plan.
        app.open(try XCTUnwrap(URL(string: "stride://you/goal")))
        XCTAssertTrue(app.buttons["profile.race.half"].waitForExistence(timeout: Self.timeout))
        try AuditRules.audit(app)
    }

    // MARK: - Settings

    @MainActor
    func testUnitsTakeEffectAtOnce() {
        let app = launch()
        openPage("you.appearance", screen: "screen.appearance", in: app)
        let miles = app.buttons["you.units.imperial"]
        XCTAssertTrue(miles.waitForExistence(timeout: Self.timeout))
        miles.tap()
        XCTAssertTrue(miles.isSelected)
        app.buttons["you.units.metric"].tap()
        XCTAssertTrue(app.buttons["you.units.metric"].isSelected)
    }

    /// The theme applies at once, to the alert over the page too, and is still there after a relaunch. It ends as the
    /// phone, which the other suites expect.
    @MainActor
    func testThemeAppliesAtOnceAndAfterARelaunch() throws {
        var app = launch()
        openPage("you.appearance", screen: "screen.appearance", in: app)
        try AuditRules.audit(app)
        defer { tap("you.theme.system", in: app) }
        tap("you.theme.light", in: app)
        XCTAssertTrue(waitForBrightness(in: app) { $0 > 0.6 }, "light at once")
        tap("you.theme.dark", in: app)
        XCTAssertTrue(waitForBrightness(in: app) { $0 < 0.4 }, "dark at once")

        app.terminate()
        app = launch()
        XCTAssertTrue(waitForBrightness(in: app) { $0 < 0.4 }, "still dark after a relaunch")
        openPage("you.appearance", screen: "screen.appearance", in: app)
        XCTAssertTrue(app.buttons["you.theme.dark"].isSelected)
    }

    /// Whether the screen's average brightness (0 black, 1 white) comes to satisfy `condition`.
    @MainActor
    private func waitForBrightness(in app: XCUIApplication, _ condition: (CGFloat) -> Bool) -> Bool {
        for _ in 0..<20 {
            if let brightness = Self.brightness(app.screenshot().image), condition(brightness) { return true }
            RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        }
        return false
    }

    /// The picture drawn as one grey pixel.
    private static func brightness(_ image: UIImage) -> CGFloat? {
        guard let picture = image.cgImage else { return nil }
        let context = CGContext(
            data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 1,
            space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)
        guard let context else { return nil }
        context.interpolationQuality = .medium
        context.draw(picture, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        context.flush()
        return context.data.map { CGFloat($0.load(as: UInt8.self)) / 255 }
    }

    /// The Morning report switch (IOS-105) is off until turned on, and its page says iOS picks the exact time. Not
    /// switched on here: that would raise the system's notification prompt.
    @MainActor
    func testMorningReportSwitchIsOffAndSaysIOSDecides() {
        let app = launch()
        openPage("you.notifications", screen: "screen.notifications", in: app)
        let toggle = app.switches["you.morningReport"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: Self.timeout), "the Morning report switch is on its page")
        XCTAssertEqual(toggle.value as? String, "0", "off by default")
        XCTAssertFalse(app.descendants(matching: .any)["you.morningReportTime"].exists, "no time while off")
        let note = NSPredicate(format: "label CONTAINS %@", "iOS decides exactly when")
        XCTAssertTrue(app.staticTexts.matching(note).firstMatch.exists, "the page says iOS picks the time")
    }

    @MainActor
    func testDeleteAllDataAsksFirst() throws {
        let app = launch(demo: false)
        openPage("you.data", screen: "screen.dataPrivacy", in: app)
        try AuditRules.audit(app)
        tap("you.delete", in: app)
        // iOS exposes an alert's button as a button inside a button, both with its identifier: take the first.
        let confirm = app.buttons["you.delete.confirm"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
        // Cancel: nothing is deleted.
        let cancel = app.buttons["you.delete.cancel"].firstMatch
        XCTAssertTrue(cancel.waitForExistence(timeout: Self.timeout))
        cancel.tap()
        XCTAssertTrue(confirm.waitForNonExistence(timeout: Self.timeout), "the dialog closes")
        XCTAssertTrue(app.descendants(matching: .any)["screen.dataPrivacy"].firstMatch.exists)
    }

    /// IOS-090: the Apple Health switch is off by default. Demo mode never reads Apple Health, so a tap says why and
    /// leaves it off, without HealthKit's permission sheet; the page passes the audit.
    @MainActor
    func testAppleHealthSwitchStaysOffInDemoMode() throws {
        let app = launch()
        openPage("you.connections", screen: "screen.connections", in: app)
        tap("you.health", in: app)
        let toggle = app.switches["you.appleHealth"].firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: Self.timeout), "the Apple Health switch is on its page")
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
}
