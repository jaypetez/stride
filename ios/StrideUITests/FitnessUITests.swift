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
        // Audit each screenful from the top to the zones at the bottom, once the scroll has come to rest.
        for _ in 0..<8 {
            settle()
            try app.performAccessibilityAudit { issue in
                Self.handle(issue, in: app)
            }
            app.swipeUp()
        }
    }

    /// Lets a scroll come to rest: mid-scroll the audit measures text against the moving blur of the bars.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    /// The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
    /// Contrast and Dynamic Type are not judged for text that is not wholly in the clear area (``isInClearArea``):
    /// under a bar's glass or cut by the window's edge. Sidebar rows are the shell's and are skipped (AppShellUITests
    /// audits them). Every other issue fails, naming the element, with a screenshot attached.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else { return false }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        // The sidebar is the shell's, audited by AppShellUITests.
        if isInSidebarRow(frame, in: app) { return true }
        let partlyCovered = issue.auditType == .contrast || issue.auditType == .dynamicType
        if partlyCovered && !isInClearArea(frame, in: app) { return true }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "audit: \(element.label)"
        shot.lifetime = .keepAlways
        XCTContext.runActivity(named: "Audit issue") { $0.add(shot) }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }

    /// How far the bars' scroll-edge effect fades the content next to them, in points. Under the navigation bar the
    /// iOS 26 soft edge reaches much further on this long scroll view: the audit's screenshots show content blurred
    /// and tinted down to about 130 pt below the bar, where the audit measured card titles against the fade. Each
    /// swipe moves the content about 210 pt, so every text still crosses the clear area in some screenful.
    private static let edgeEffect: CGFloat = 32
    private static let topEdgeEffect: CGFloat = 140

    /// True when the frame lies wholly in the clear part of the window: below every navigation bar and above the
    /// tab bar (or the window's bottom), clear of the bars' scroll-edge effect.
    @MainActor
    private static func isInClearArea(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let window = app.windows.firstMatch.frame
        let bars = app.navigationBars.allElementsBoundByIndex.filter {
            $0.frame.minX <= frame.midX && $0.frame.maxX >= frame.midX
        }
        let top = bars.map(\.frame.maxY).max() ?? window.minY
        let tabBar = app.tabBars.firstMatch
        let bottom = tabBar.exists ? tabBar.frame.minY : window.maxY
        return frame.minY >= top + topEdgeEffect && frame.maxY <= bottom - edgeEffect
    }

    @MainActor
    private static func isInSidebarRow(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        return rows.allElementsBoundByIndex.contains { $0.frame.contains(frame) }
    }
}
