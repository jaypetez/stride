import XCTest

/// Fitness (IOS-044) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day:
/// every card appears, the range chips switch the charts, and the accessibility audit passes on each part of the
/// screen (iPhone and iPad runs).
final class FitnessUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchFitness() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        let tab = app.tabBars.buttons["Fitness"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.fitness"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Fitness")
            row.tap()
        }
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    func testDemoSeasonShowsEveryCard() {
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        let sixWeeks = element("fitness.range.SIX_WEEKS", in: app)
        XCTAssertTrue(sixWeeks.exists)
        sixWeeks.tap()
        XCTAssertTrue(sixWeeks.isSelected)
        for id in ["fitness.acwr", "fitness.restingHr", "fitness.intensity", "fitness.calendar", "fitness.zones"] {
            let card = element(id, in: app)
            var swipes = 0
            while !card.exists && swipes < 12 {
                app.swipeUp()
                swipes += 1
            }
            XCTAssertTrue(card.exists, id)
        }
    }

    @MainActor
    func testFitnessPassesTheAccessibilityAudit() throws {
        let app = launchFitness()
        XCTAssertTrue(element("fitness.pmc", in: app).waitForExistence(timeout: Self.timeout))
        // Audit each screenful from the top to the zones at the bottom.
        for _ in 0..<6 {
            try app.performAccessibilityAudit { issue in
                Self.handle(issue, in: app)
            }
            app.swipeUp()
        }
    }

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's;
    /// every other issue fails, naming the element.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else { return false }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }
}
