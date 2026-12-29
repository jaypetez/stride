import XCTest

/// Plan → Paces (IOS-127) in demo mode on a pinned day: it passes the accessibility audit with the heat on, and a time trial
/// can be added and removed.
final class PlanPacesUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES", "-navigation", "<data></data>", "-StrideDemo", "-StrideNow",
            "2026-12-10T12:00:00Z",
        ]
        app.launch()
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication) {
        // On iPad's split the window's centre is over the agenda: the swipes go to the page beside it.
        let detail = element("plan.detail", in: app)
        let page = detail.exists ? detail : app
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            page.swipeUp()
            swipes += 1
        }
    }

    /// The demo keeps a plan between launches; without one the form makes it.
    @MainActor
    private func showPaces(in app: XCUIApplication) {
        let form = element("plan.builder.hero", in: app)
        let content = element("plan.hero", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if form.exists {
            let create = element("plan.create", in: app)
            scroll(to: create, in: app)
            app.tapWhenEnabled(create, timeout: Self.timeout)
        }
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout))
        element("plan.segment.paces", in: app).tap()
        XCTAssertTrue(element("plan.paces", in: app).waitForExistence(timeout: Self.timeout))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    func testThePacesPassTheAccessibilityAudit() throws {
        let app = launch()
        showPaces(in: app)
        let heat = app.switches["plan.heat.switch"].firstMatch
        scroll(to: heat, in: app)
        // The switch itself: a tap on the middle of its row is on the text.
        let knob = heat.switches.firstMatch
        if knob.exists { knob.tap() } else { heat.tap() }
        XCTAssertTrue(element("plan.heat.result", in: app).waitForExistence(timeout: Self.timeout))
        for check: XCUIAccessibilityAuditType in [
            .contrast, .elementDetection, .hitRegion, .sufficientElementDescription, .trait, .textClipped,
            .dynamicType,
        ] {
            try AuditRules.audit(app, for: check)
        }
    }

    @MainActor
    func testATimeTrialIsAddedAndRemoved() throws {
        let app = launch()
        showPaces(in: app)
        let add = app.buttons["plan.trial.add"].firstMatch
        scroll(to: add, in: app)
        add.tap()
        let time = app.textFields["plan.trial.time"].firstMatch
        XCTAssertTrue(time.waitForExistence(timeout: Self.timeout))
        for check: XCUIAccessibilityAuditType in [.contrast, .hitRegion, .sufficientElementDescription, .trait] {
            try AuditRules.audit(app, for: check)
        }
        time.tap()
        time.typeText("22:15")
        XCTAssertEqual(time.value as? String, "22:15", "the form lost what was typed")
        time.typeText("\n")
        let save = app.buttons["plan.trial.save"].firstMatch
        scroll(to: save, in: app)
        save.tap()
        let notice = element("plan.trial.notice", in: app)
        XCTAssertTrue(notice.waitForExistence(timeout: Self.timeout))
        let remove = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'plan.trial.remove.'")).firstMatch
        scroll(to: remove, in: app)
        remove.tap()
        XCTAssertTrue(app.buttons["plan.trial.undo"].firstMatch.waitForExistence(timeout: Self.timeout))
    }
}
