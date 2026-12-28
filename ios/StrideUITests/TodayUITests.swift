import XCTest

/// Today (IOS-120) on the simulator the scheme runs on, in demo mode with the clock pinned to the goldens' day: every
/// card appears, the last run opens the run, "Something off?" opens the check-in, and the accessibility audit passes on
/// each part of the screen (iPhone and iPad runs).
final class TodayUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday(textSize: String? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        if let textSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", textSize]
        }
        app.launch()
        app.openDestination("Today", id: "today", timeout: Self.timeout)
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
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        for id in [
            "today.session", "today.readiness", "today.checkin", "today.coach.ask", "today.week", "today.lastrun",
            "today.body.restingHr", "today.body.sleep",
        ] {
            let card = element(id, in: app)
            scroll(to: card, in: app)
            XCTAssertTrue(card.exists, id)
        }
    }

    /// Today is drawn at the largest text size. The app shell's snapshot at that size showed only the tab bar, so this
    /// looks at the screen too: an element can exist and take taps while nothing of it is drawn.
    @MainActor
    func testTheHeroIsDrawnAtTheLargestTextSize() throws {
        let app = launchToday(textSize: "UICTContentSizeCategoryAccessibilityXXXL")
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        let screen = app.screenshot()
        let shot = XCTAttachment(screenshot: screen)
        shot.name = "Today at the largest text size"
        shot.lifetime = .keepAlways
        add(shot)

        let hero = element("today.session", in: app)
        XCTAssertTrue(hero.exists)
        XCTAssertTrue(hero.isHittable)
        let layout = try AuditRules.Layout.read(app)
        let texts = hero.staticTexts.allElementsBoundByIndex.map(\.frame).filter(layout.isInClearArea)
        XCTAssertFalse(texts.isEmpty, "no text of the hero is on the first screen")
        let contrasts = texts.compactMap {
            PixelContrast.ratio(in: screen.image, at: $0, windowWidth: layout.window.width)
        }
        XCTAssertGreaterThanOrEqual(contrasts.max() ?? 0, PixelContrast.minimum, "the hero's texts are not drawn")
    }

    @MainActor
    func testLastRunOpensTheRun() {
        let app = launchToday()
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        let lastRun = element("today.lastrun", in: app)
        scroll(to: lastRun, in: app)
        XCTAssertTrue(lastRun.exists)
        lastRun.tap()
        XCTAssertTrue(element("screen.run", in: app).waitForExistence(timeout: 30))
    }

    @MainActor
    func testSomethingOffOpensTheCheckIn() {
        let app = launchToday()
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        let checkIn = element("today.checkin", in: app)
        scroll(to: checkIn, in: app)
        checkIn.tap()
        XCTAssertTrue(element("plan.checkIn.submit", in: app).waitForExistence(timeout: 30))
    }

    /// Audits each screenful from the hero at the top to last night's readings at the bottom with the shared feature
    /// rules (`AuditRules`), once each scroll has come to rest: every check that leaves the page where it is.
    @MainActor
    func testTodayPassesTheAccessibilityAudit() {
        let app = launchToday()
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        for _ in 0..<6 {
            moveTextOffTheTabBarEdge(in: app)
            auditEach(Self.restingChecks, in: app, positions: 3)
            app.swipeUp()
            settle()
        }
    }

    /// Scrolls on a little until the tab bar's top edge cuts no line of text. A swipe ends at a slightly different
    /// place each time, and with a line of text cut in half the audit reported "Potentially inaccessible
    /// text (no element)", though VoiceOver reaches every text on the page (run 49726655324).
    @MainActor
    private func moveTextOffTheTabBarEdge(in app: XCUIApplication) {
        var nudges = 0
        while tabBarEdgeCutsText(in: app) && nudges < 10 {
            app.nudgePage()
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

    /// Dynamic Type and text clipping, on the first screenful in a launch of their own. Both resize the page's text
    /// and shrink it back: run before the scrolling audit, they left the page still relaying out, and the contrast
    /// check on the next screenful timed out ("Audit failed to complete in time", run 49441984170).
    /// `TodaySnapshotTests` cover the accessibility5 size of every card on iPhone and iPad.
    @MainActor
    func testTodayTextSizesPassTheAccessibilityAudit() {
        let app = launchToday()
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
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
    /// `positions` places. Whatever an audit does report fails the test the first time, except low contrast that the
    /// screen's pixels disprove (`AuditRules`).
    @MainActor
    private func auditEach(
        _ checks: [(name: String, type: XCUIAccessibilityAuditType)], in app: XCUIApplication, positions: Int = 1
    ) {
        for check in checks {
            for position in 1...positions {
                do {
                    try AuditRules.audit(app, for: check.type, measuresContrast: true)
                    break
                } catch {
                    if position == positions || !AuditRules.isTimeout(error) {
                        XCTFail("The \(check.name) audit did not complete: \(error.localizedDescription)")
                        break
                    } else {
                        app.nudgePage()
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
