import XCTest

/// Launches the app on the simulator the scheme runs on (iPhone or iPad) and
/// checks that the placeholder screen appears, in portrait and in landscape.
final class LaunchTests: XCTestCase {
    @MainActor
    func testLaunchShowsPlaceholder() {
        let app = XCUIApplication()
        app.launch()

        let placeholder = app.descendants(matching: .any)["root.placeholder"]
        XCTAssertTrue(placeholder.waitForExistence(timeout: 30))
    }

    @MainActor
    func testPlaceholderSurvivesRotation() {
        let app = XCUIApplication()
        app.launch()

        XCUIDevice.shared.orientation = .landscapeLeft
        let placeholder = app.descendants(matching: .any)["root.placeholder"]
        XCTAssertTrue(placeholder.waitForExistence(timeout: 30))

        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(placeholder.waitForExistence(timeout: 30))
    }
}
