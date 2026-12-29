import XCTest

/// Helper branch only: what the iPad's two lists do on a tap and on an arrow key.
final class AgendaProbeUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch(_ extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES", "-navigation", "<data></data>", "-StrideDemo", "-StrideNow",
            "2026-12-10T12:00:00Z", "-StrideNoMapTiles",
        ]
        app.launchArguments += extra
        app.launch()
        return app
    }

    @MainActor
    private func row(_ prefix: String, _ place: Int, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", prefix))
            .element(boundBy: place)
    }

    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    private func openPlan(_ extra: [String] = []) -> XCUIApplication {
        let app = launch(extra)
        app.openDestination("Plan", id: "plan", timeout: Self.timeout)
        let any = app.descendants(matching: .any)
        let form = any["plan.kind"].firstMatch
        let hero = any["plan.hero"].firstMatch
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !hero.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if form.exists {
            let create = any["plan.create"].firstMatch
            var swipes = 0
            while !(create.exists && create.isHittable) && swipes < 12 {
                app.swipeUp()
                swipes += 1
            }
            create.tap()
        }
        XCTAssertTrue(row("plan.agenda.", 2, in: app).waitForExistence(timeout: Self.timeout))
        settle()
        return app
    }

    @MainActor
    private func tapVisiblePart(_ row: XCUIElement) {
        row.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)).tap()
        settle()
    }

    @MainActor
    func testATappedDayIsSelected() {
        let app = openPlan()
        tapVisiblePart(row("plan.agenda.", 2, in: app))
        XCTAssertTrue(row("plan.agenda.", 2, in: app).isSelected, "the tapped day")
        XCTAssertFalse(row("plan.agenda.", 0, in: app).isSelected, "the day before the tap")
    }

    @MainActor
    func testTheArrowKeyMovesTheDay() {
        let app = openPlan()
        tapVisiblePart(row("plan.agenda.", 1, in: app))
        app.typeKey(.downArrow, modifierFlags: [])
        settle()
        XCTAssertTrue(row("plan.agenda.", 2, in: app).isSelected, "the day after the tapped one")
    }

    @MainActor
    func testATappedRunIsSelected() {
        let app = launch()
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        let segment = app.buttons["progress.segment.runs"].firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: Self.timeout))
        segment.tap()
        XCTAssertTrue(row("runs.row.", 1, in: app).waitForExistence(timeout: Self.timeout))
        settle()
        tapVisiblePart(row("runs.row.", 1, in: app))
        XCTAssertTrue(row("runs.row.", 1, in: app).isSelected, "the tapped run")
    }

    @MainActor
    func testATappedDayIsSelectedWithoutTheGesture() {
        let app = openPlan(["-AgendaNoGesture"])
        tapVisiblePart(row("plan.agenda.", 2, in: app))
        XCTAssertTrue(row("plan.agenda.", 2, in: app).isSelected, "the tapped day")
    }

    @MainActor
    func testTheArrowKeyMovesTheDayWithoutTheGesture() {
        let app = openPlan(["-AgendaNoGesture"])
        tapVisiblePart(row("plan.agenda.", 1, in: app))
        app.typeKey(.downArrow, modifierFlags: [])
        settle()
        XCTAssertTrue(row("plan.agenda.", 2, in: app).isSelected, "the day after the tapped one")
    }

    /// The control: the simulator's keyboard reaches a list.
    @MainActor
    func testTheArrowKeyMovesTheRun() {
        let app = launch()
        app.openDestination("Progress", id: "progress", timeout: Self.timeout)
        let segment = app.buttons["progress.segment.runs"].firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: Self.timeout))
        segment.tap()
        XCTAssertTrue(row("runs.row.", 1, in: app).waitForExistence(timeout: Self.timeout))
        settle()
        tapVisiblePart(row("runs.row.", 1, in: app))
        app.typeKey(.downArrow, modifierFlags: [])
        settle()
        XCTAssertTrue(row("runs.row.", 2, in: app).isSelected, "the run after the tapped one")
    }
}
