import UIKit
import XCTest

/// The pages opened from Progress (IOS-133), in demo mode with the clock pinned to the goldens' day: the week review
/// with its arrows and its picture, running load and long-run durability open from the hub, and each passes the
/// accessibility audit (iPhone and iPad runs).
final class WeekReviewUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchProgress() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// Scrolls the hub to `id` and taps it, clear of the bars.
    @MainActor
    private func open(_ id: String, in app: XCUIApplication) {
        let target = element(id, in: app)
        XCTAssertTrue(target.waitForExistence(timeout: Self.timeout), "\(id) is not on the hub")
        let tabBar = app.tabBars.firstMatch
        let bottom = (tabBar.exists ? tabBar.frame.minY : app.frame.maxY) - 76
        let top = app.buttons["progress.segment.overview"].firstMatch.frame.maxY + 16
        for _ in 0..<16 where target.frame.minY <= top || target.frame.minY >= bottom {
            // On iPad the hub is the leading column: swipe there.
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.6))
            let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.35))
            from.press(forDuration: 0.05, thenDragTo: end)
        }
        settle()
        target.tap()
    }

    @MainActor
    private func openWeek(in app: XCUIApplication) {
        open("progress.week", in: app)
        XCTAssertTrue(element("week.previous", in: app).waitForExistence(timeout: 30), "the week review did not open")
    }

    @MainActor
    private func audit(_ app: XCUIApplication) throws {
        settle()
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        // The two checks that grow the text move the page: the clipped-text one goes last (see `FitnessUITests`).
        try AuditRules.audit(
            app, for: XCUIAccessibilityAuditType.all.subtracting([.dynamicType, .textClipped]),
            skipUnattributedText: isPad, measuresContrast: true)
        try AuditRules.audit(app, for: .textClipped)
    }

    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    /// The arrows change the week; there is none after this one.
    @MainActor
    func testTheWeekReviewTurnsWeeksAndPassesTheAudit() throws {
        let app = launchProgress()
        openWeek(in: app)
        let next = element("week.next", in: app)
        XCTAssertFalse(next.isEnabled)
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'This week'")).firstMatch.exists)
        element("week.previous", in: app).tap()
        let last = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Last week'")).firstMatch
        XCTAssertTrue(last.waitForExistence(timeout: 30))
        XCTAssertTrue(next.isEnabled)
        try audit(app)
    }

    /// The sheet shows the picture with its words, passes the audit, and closes.
    @MainActor
    func testTheShareSheetShowsThePictureAndCloses() throws {
        let app = launchProgress()
        openWeek(in: app)
        element("week.share", in: app).tap()
        XCTAssertTrue(element("week.share.send", in: app).waitForExistence(timeout: 30))
        let picture = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Picture of your week'")).firstMatch
        XCTAssertTrue(picture.exists)
        try audit(app)
        app.buttons["Close"].firstMatch.tap()
        XCTAssertTrue(element("week.share.send", in: app).waitForNonExistence(timeout: 10))
    }

    @MainActor
    func testRunningLoadOpensAndPassesTheAudit() throws {
        let app = launchProgress()
        open("progress.tile.runningLoad", in: app)
        let threeMonths = element("metric.runningLoad.range.3m", in: app)
        XCTAssertTrue(threeMonths.waitForExistence(timeout: 30))
        XCTAssertTrue(threeMonths.isSelected)
        let fourWeeks = element("metric.runningLoad.range.4w", in: app)
        fourWeeks.tap()
        XCTAssertTrue(fourWeeks.isSelected)
        try audit(app)
    }

    @MainActor
    func testDurabilityOpensAndPassesTheAudit() throws {
        let app = launchProgress()
        open("progress.tile.durability", in: app)
        XCTAssertTrue(app.navigationBars["Long-run durability"].waitForExistence(timeout: 30))
        XCTAssertTrue(app.staticTexts["What it means"].waitForExistence(timeout: 30))
        try audit(app)
    }
}
