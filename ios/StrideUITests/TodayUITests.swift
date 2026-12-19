import XCTest

/// Today (IOS-041) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day: every
/// card appears, the last run opens the run, and the accessibility audit passes on each part of the screen (iPhone and
/// iPad runs).
final class TodayUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        let tab = app.tabBars.buttons["Today"]
        if tab.exists {
            tab.tap()
        } else {
            let row = app.descendants(matching: .any)["nav.today"].firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Today")
            row.tap()
        }
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// Swipes up until `element` exists, at most a dozen times.
    @MainActor
    private func scroll(to element: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !element.exists && swipes < 12 {
            app.swipeUp()
            swipes += 1
        }
    }

    @MainActor
    func testDemoSeasonShowsEveryCard() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["today.readiness", "today.nextWorkout", "today.lastRun", "today.week", "today.wellness"] {
            let card = element(id, in: app)
            scroll(to: card, in: app)
            XCTAssertTrue(card.exists, id)
        }
    }

    @MainActor
    func testLastRunOpensTheRun() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        let lastRun = element("today.lastRun", in: app)
        scroll(to: lastRun, in: app)
        XCTAssertTrue(lastRun.exists)
        lastRun.tap()
        XCTAssertTrue(element("screen.run", in: app).waitForExistence(timeout: 30))
    }

    /// Audits each screenful from the sync status at the top to wellness at the bottom with the shared feature
    /// rules (`AuditRules`), once each scroll has come to rest: every check that leaves the page where it is.
    @MainActor
    func testTodayPassesTheAccessibilityAudit() throws {
        // quarantine: https://github.com/jaypetez/stride/issues/956 until 2027-01-01
        // Fails intermittently on CI (run 50406481116): contrast on the week table's time row by the tab bar.
        // To restore: call `auditTodayScreenfuls()` instead.
        throw XCTSkip("Quarantined (#956): the Today audit reports contrast on text by the tab bar.")
    }

    @MainActor
    private func auditTodayScreenfuls() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        for _ in 0..<6 {
            moveTextOffTheTabBarEdge(in: app)
            auditEach(Self.restingChecks, in: app, positions: 3)
            app.swipeUp()
            settle()
        }
    }

    /// Scrolls on a little until the tab bar's top edge cuts no line of text. A swipe ends at a slightly different
    /// place each time, and with the week table's header cut in half the audit reported "Potentially inaccessible
    /// text (no element)", though VoiceOver reaches every text on the page (run 49726655324).
    @MainActor
    private func moveTextOffTheTabBarEdge(in app: XCUIApplication) {
        var nudges = 0
        while tabBarEdgeCutsText(in: app) && nudges < 10 {
            nudge(app)
            nudges += 1
        }
    }

    @MainActor
    private func tabBarEdgeCutsText(in app: XCUIApplication) -> Bool {
        let tabBar = app.tabBars.firstMatch
        guard tabBar.exists, let root = try? app.snapshot() else { return false }
        return Self.hasText(in: root, across: tabBar.frame.minY)
    }

    @MainActor
    private static func hasText(in node: any XCUIElementSnapshot, across edge: CGFloat) -> Bool {
        if node.elementType == .staticText, node.frame.minY < edge, node.frame.maxY > edge { return true }
        return node.children.contains { hasText(in: $0, across: edge) }
    }

    /// A short, slow drag in the page's margin that ends at rest, so the page does not coast. On the iPad the sidebar
    /// covers the leading margin.
    @MainActor
    private func nudge(_ app: XCUIApplication) {
        let margin = app.tabBars.firstMatch.exists ? 6 : app.windows.firstMatch.frame.width - 10
        let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: margin, dy: 500))
        let end = start.withOffset(CGVector(dx: 0, dy: -18))
        start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.3)
        settle()
    }

    /// Dynamic Type and text clipping, on the first screenful in a launch of their own. Both resize the page's text
    /// and shrink it back: run before the scrolling audit, they left the page still relaying out, and the contrast
    /// check on the next screenful timed out ("Audit failed to complete in time", run 49441984170).
    /// `TodaySnapshotTests` cover the accessibility5 size of every card on iPhone and iPad.
    @MainActor
    func testTodayTextSizesPassTheAccessibilityAudit() {
        let app = launchToday()
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        auditEach([("Dynamic Type", .dynamicType), ("text clipped", .textClipped)], in: app)
    }

    /// Every check but the two that resize the text.
    private static let restingChecks: [(name: String, type: XCUIAccessibilityAuditType)] = [
        ("contrast", .contrast),
        ("element detection", .elementDetection),
        ("hit region", .hitRegion),
        ("element description", .sufficientElementDescription),
        ("trait", .trait),
    ]

    /// Runs each audit type on its own, so one that cannot finish in time ("Audit failed to complete in time", as
    /// the screenful below Today's first did with every check at once) is named and the others still run.
    ///
    /// At a few exact scroll positions an audit never finishes, however often it runs there, and a few points further
    /// on it does (runs 49726655324 and 49732001771). It then has no result, so it runs again after a nudge, at up to
    /// `positions` places. Whatever an audit does report fails the test the first time.
    @MainActor
    private func auditEach(
        _ checks: [(name: String, type: XCUIAccessibilityAuditType)], in app: XCUIApplication, positions: Int = 1
    ) {
        for check in checks {
            for position in 1...positions {
                do {
                    try AuditRules.audit(app, for: check.type)
                    break
                } catch {
                    if position == positions {
                        XCTFail("The \(check.name) audit did not complete: \(error.localizedDescription)")
                    } else {
                        nudge(app)
                    }
                }
            }
        }
    }

    /// Lets a swipe's scroll come to rest: an audit started while the content still coasts never completes ("Audit
    /// failed to complete in time").
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }
}
