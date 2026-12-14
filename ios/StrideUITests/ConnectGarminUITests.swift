import XCTest

/// Connect Garmin (IOS-033) on the simulator the scheme runs on, opened from its deep link (`stride://you/garmin`)
/// with no key stored: the key form passes the accessibility audit on the iPhone and the iPad, and Connect without a
/// key asks for one. Nothing is sent to Garmin.
final class ConnectGarminUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    @MainActor
    private func openConnect() throws -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        app.open(try XCTUnwrap(URL(string: "stride://you/garmin")))
        let screen = app.descendants(matching: .any)["screen.connectGarmin"].firstMatch
        XCTAssertTrue(screen.waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.descendants(matching: .any)["connect.key"].firstMatch.waitForExistence(timeout: Self.timeout))
        return app
    }

    @MainActor
    func testConnectGarminPassesTheAccessibilityAudit() throws {
        let app = try openConnect()
        try AuditRules.audit(app)
    }

    @MainActor
    func testConnectWithoutAKeyAsksForOne() throws {
        let app = try openConnect()
        let connect = app.buttons["connect.connect"].firstMatch
        XCTAssertTrue(connect.waitForExistence(timeout: Self.timeout))
        var swipes = 0
        while !connect.isHittable, swipes < 6 {
            app.swipeUp()
            swipes += 1
        }
        connect.tap()
        let error = app.descendants(matching: .any)["connect.error"].firstMatch
        XCTAssertTrue(error.waitForExistence(timeout: Self.timeout))
        XCTAssertEqual(error.label, "Paste your Garmin Personal API key first.")
    }
}
