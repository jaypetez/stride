import XCTest

/// The readiness page and "How did it feel?" after a run (IOS-123) on the simulator the scheme runs on, in demo mode on a
/// pinned day: answers can be given, changed and removed, a stop leaves only the stop, and both pass the accessibility
/// audit on the iPhone and the iPad.
final class ReadinessUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday(textSize: String? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved (`NavigationStore.key`).
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z", "-StrideNoMapTiles",
        ]
        if let textSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", textSize]
        }
        app.launch()
        app.openDestination("Today", id: "today", timeout: Self.timeout)
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication) {
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 14 {
            app.swipeUp()
            swipes += 1
        }
        settle()
    }

    /// Taps something on a page, clear of the tab bar. A sheet has no bar under it: ``scroll(to:in:)`` is enough there.
    @MainActor
    private func tapOnPage(_ target: XCUIElement, in app: XCUIApplication) {
        scroll(to: target, in: app)
        app.scrollIntoClearArea(target)
        target.tap()
    }

    /// Lets a scroll or a push come to rest: an audit started before that measures moving text.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    @MainActor
    private func openReadiness(in app: XCUIApplication) {
        let card = element("today.readiness", in: app)
        tapOnPage(card, in: app)
        XCTAssertTrue(element("readiness.page", in: app).waitForExistence(timeout: Self.timeout))
        settle()
    }

    @MainActor
    func testReadinessShowsEverySignalAndPassesTheAudit() throws {
        let app = launchToday()
        openReadiness(in: app)
        XCTAssertTrue(element("readiness.hero", in: app).exists)
        try AuditRules.audit(app, measuresContrast: true)
        for id in ["resting_hr", "hrv", "sleep", "load", "self_report"] {
            let signal = element("readiness.signal.\(id)", in: app)
            scroll(to: signal, in: app)
            XCTAssertTrue(signal.exists, id)
        }
        let methods = element("readiness.methods", in: app)
        scroll(to: methods, in: app)
        try AuditRules.audit(app, measuresContrast: true)
        methods.tap()
        XCTAssertTrue(element("screen.methods", in: app).waitForExistence(timeout: 30))
    }

    @MainActor
    func testTheRunnersAnswersCanBeGivenAndRemoved() throws {
        let app = launchToday()
        openReadiness(in: app)
        // The demo keeps its answers between launches on the same day.
        let remove = element("today.feel.remove", in: app)
        if remove.exists {
            tapOnPage(remove, in: app)
            XCTAssertTrue(remove.waitForNonExistence(timeout: 30))
        }
        for id in ["feel.energy.1", "feel.soreness.5", "feel.stress.5"] {
            let bar = element(id, in: app)
            tapOnPage(bar, in: app)
        }
        XCTAssertTrue(remove.waitForExistence(timeout: 30))
        XCTAssertTrue(app.staticTexts["Ease off"].firstMatch.waitForExistence(timeout: 30))
        tapOnPage(remove, in: app)
        XCTAssertTrue(remove.waitForNonExistence(timeout: 30))
        XCTAssertTrue(element("feel.energy.1", in: app).waitForExistence(timeout: 30))
    }

    /// A warning sign leaves only the stop on the page, also when a link opens it.
    @MainActor
    func testAStopIsAllThatIsLeft() throws {
        let app = launchToday()
        let open = element("today.checkin", in: app)
        tapOnPage(open, in: app)
        let cardiac = element("checkin.option.cardiac", in: app)
        XCTAssertTrue(cardiac.waitForExistence(timeout: 30))
        cardiac.tap()
        let submit = element("checkin.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("checkin.hold.cleared", in: app).waitForExistence(timeout: Self.timeout))
        // A page opened under the sheet cannot be read.
        let close = element("checkin.close", in: app)
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 30))
        app.open(try XCTUnwrap(URL(string: "stride://today/readiness")))
        XCTAssertTrue(element("readiness.stop", in: app).waitForExistence(timeout: Self.timeout))
        for id in ["readiness.hero", "readiness.change", "readiness.signal.sleep", "today.feel"] {
            XCTAssertFalse(element(id, in: app).exists, id)
        }
        settle()
        try AuditRules.audit(app, measuresContrast: true)
    }

    @MainActor
    func testARunsAnswerCanBeGivenChangedAndRemoved() throws {
        let app = launchToday()
        let run = element("today.lastrun", in: app)
        tapOnPage(run, in: app)
        let card = element("run.feel", in: app)
        XCTAssertTrue(card.waitForExistence(timeout: Self.timeout))
        tapOnPage(card, in: app)
        let save = element("run.feel.save", in: app)
        XCTAssertTrue(save.waitForExistence(timeout: 30))
        let remove = element("run.feel.remove", in: app)
        if remove.exists {
            scroll(to: remove, in: app)
            remove.tap()
            XCTAssertTrue(save.waitForNonExistence(timeout: 30))
            card.tap()
            XCTAssertTrue(save.waitForExistence(timeout: 30))
        }
        XCTAssertFalse(save.isEnabled)
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        element("run.feel.effort.7", in: app).tap()
        scroll(to: save, in: app)
        save.tap()
        XCTAssertTrue(save.waitForNonExistence(timeout: 30))
        XCTAssertTrue(card.label.contains("7 of 10, hard"), card.label)

        card.tap()
        XCTAssertTrue(remove.waitForExistence(timeout: 30))
        scroll(to: remove, in: app)
        remove.tap()
        XCTAssertTrue(save.waitForNonExistence(timeout: 30))
        XCTAssertFalse(card.label.contains("of 10"), card.label)
    }

    /// Turning the device keeps the sheet and what is typed in it. The simulators CI runs on keep their size class when
    /// turned; `RunFeelSheetsTests.survivesTheSizeClass` changes it, as a large iPhone or a resized iPad window does.
    @MainActor
    func testATypedNoteOutlivesARotation() {
        defer { XCUIDevice.shared.orientation = .portrait }
        let app = launchToday()
        let run = element("today.lastrun", in: app)
        tapOnPage(run, in: app)
        let card = element("run.feel", in: app)
        XCTAssertTrue(card.waitForExistence(timeout: Self.timeout))
        tapOnPage(card, in: app)
        let note = element("run.feel.note", in: app)
        XCTAssertTrue(note.waitForExistence(timeout: 30))
        scroll(to: note, in: app)
        note.tap()
        note.typeText("Windy by the river")
        for orientation in [UIDeviceOrientation.landscapeLeft, .portrait] {
            XCUIDevice.shared.orientation = orientation
            settle()
            XCTAssertTrue(note.waitForExistence(timeout: 30))
            XCTAssertTrue("\(note.value ?? "")".contains("Windy by the river"), "\(note.value ?? "")")
        }
        element("run.feel.close", in: app).tap()
        XCTAssertTrue(note.waitForNonExistence(timeout: 30))
    }

    /// A warning sign in a run's note (#1313) is asked about with training stopped already; "yes" leads to Today.
    @MainActor
    func testAWarningSignInARunsNoteStopsTraining() throws {
        let app = launchToday()
        let run = element("today.lastrun", in: app)
        tapOnPage(run, in: app)
        let card = element("run.feel", in: app)
        XCTAssertTrue(card.waitForExistence(timeout: Self.timeout))
        tapOnPage(card, in: app)
        let note = element("run.feel.note", in: app)
        XCTAssertTrue(note.waitForExistence(timeout: 30))
        scroll(to: note, in: app)
        note.tap()
        note.typeText("chest pain, nearly passed out")
        let save = element("run.feel.save", in: app)
        scroll(to: save, in: app)
        save.tap()
        let yes = element("checkin.sign.yes", in: app)
        XCTAssertTrue(yes.waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app, measuresContrast: true)
        scroll(to: yes, in: app)
        yes.tap()
        let open = element("run.note.action", in: app)
        XCTAssertTrue(open.waitForExistence(timeout: 30))
        tapOnPage(open, in: app)
        XCTAssertTrue(element("checkin.hold.cleared", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("today.session", in: app).exists)
    }
}
