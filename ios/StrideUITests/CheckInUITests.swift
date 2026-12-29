import UIKit
import XCTest

/// The kept illness check-in (#1134) on Today, in demo mode on a pinned day: a warning sign pauses training there with
/// or without a plan, the sheet passes the accessibility audit, and only a clinician's clearance ends the pause.
final class CheckInUITests: XCTestCase {
    /// The first launch builds the demo season and recomputes it.
    private static let timeout: TimeInterval = 90

    @MainActor
    private func launchToday(textSize: String? = nil) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts on Today.
            "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        if let textSize {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", textSize]
        }
        app.launch()
        let tab = app.tabBars.buttons["Today"]
        if tab.exists {
            tab.tap()
        } else {
            let row = element("nav.today", in: app)
            XCTAssertTrue(row.waitForExistence(timeout: 30), "no tab or sidebar row for Today")
            row.tap()
        }
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: Self.timeout))
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication, upwards: Bool = false) {
        var swipes = 0
        while !app.canTap(target) && swipes < 12 {
            if upwards { app.swipeDown() } else { app.swipeUp() }
            swipes += 1
        }
    }

    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    /// Swipes slowly, first up the page and then down it, until `target` is clear of the bars.
    @MainActor
    private func scrollIntoClearArea(_ target: XCUIElement, in app: XCUIApplication) throws {
        for swipe in 0..<24 {
            if target.exists, try AuditRules.Layout.read(app).isClearOfBars(target.frame) { return }
            if swipe < 8 { app.swipeDown(velocity: .slow) } else { app.swipeUp(velocity: .slow) }
            settle()
        }
        XCTFail("\(target) never came clear of the bars")
    }

    @MainActor
    private func keepScreenshot(_ name: String, of app: XCUIApplication) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    /// While training is stopped, the card's title is shown whole at the largest text size. Its label would read
    /// "Training is paused" even if the screen showed "Training is…", so the test measures the room it takes. The
    /// snapshots give the page a fixed height; in the app it scrolls.
    @MainActor
    func testTheStopTitleIsWholeAtTheLargestTextSize() throws {
        let app = launchToday(textSize: "UICTContentSizeCategoryAccessibilityXXXL")
        settle()
        keepScreenshot("Today at the largest text size", of: app)
        let open = element("today.checkin", in: app)
        scroll(to: open, in: app)
        settle()
        open.tap()
        let cardiac = element("checkin.option.cardiac", in: app)
        XCTAssertTrue(cardiac.waitForExistence(timeout: 30))
        scroll(to: cardiac, in: app)
        cardiac.tap()
        let submit = element("checkin.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("checkin.hold.cleared", in: app).waitForExistence(timeout: Self.timeout))
        let close = element("checkin.close", in: app)
        scroll(to: close, in: app)
        settle()
        close.tap()
        XCTAssertTrue(close.waitForNonExistence(timeout: 30))

        let words = "Training is paused"
        let card = element("checkin.hold", in: app)
        XCTAssertTrue(card.waitForExistence(timeout: 30))
        let title = card.staticTexts[words].firstMatch
        try scrollIntoClearArea(title, in: app)
        keepScreenshot("The stop title at the largest text size", of: app)

        // The title's step is 16 points and grows like body text. The system font is close enough to tell one line
        // from two.
        let largest = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
        let font = UIFontMetrics(forTextStyle: .body)
            .scaledFont(for: .systemFont(ofSize: 16, weight: .semibold), compatibleWith: largest)
        let wordsWidth = (words as NSString).size(withAttributes: [.font: font]).width
        XCTAssertGreaterThan(title.frame.height, font.lineHeight * 0.8, "the text size was not applied")
        XCTAssertGreaterThanOrEqual(title.frame.minX, card.frame.minX)
        XCTAssertLessThanOrEqual(title.frame.maxX, card.frame.maxX)
        // The title's room is the card without its padding, which is as wide after the title as before it.
        let room = card.frame.width - 2 * (title.frame.minX - card.frame.minX)
        if UIDevice.current.userInterfaceIdiom == .phone {
            XCTAssertGreaterThan(wordsWidth, room, "the title fits on one line, so this proves nothing")
        }
        if wordsWidth > room {
            XCTAssertGreaterThan(title.frame.height, font.lineHeight * 1.5, "the stop title is cut to one line")
        }
        try AuditRules.audit(app, for: .textClipped)
    }

    @MainActor
    func testAWarningSignPausesTrainingUntilCleared() throws {
        let app = launchToday()
        let open = element("today.checkin", in: app)
        scroll(to: open, in: app)
        settle()
        open.tap()
        let cardiac = element("checkin.option.cardiac", in: app)
        XCTAssertTrue(cardiac.waitForExistence(timeout: 30))
        cardiac.tap()
        let submit = element("checkin.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("checkin.hold.cleared", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app)
        let close = element("checkin.close", in: app)
        scroll(to: close, in: app)
        settle()
        close.tap()

        // Today says so first, and a clinician's clearance ends it.
        let cleared = element("checkin.hold.cleared", in: app)
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: 30))
        scroll(to: cleared, in: app, upwards: true)
        settle()
        cleared.tap()
        let confirm = app.buttons["Yes, I am cleared to train"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 30))
        confirm.tap()
        XCTAssertTrue(element("checkin.hold", in: app).waitForNonExistence(timeout: Self.timeout))
    }

    @MainActor
    private func openCheckIn(_ topic: String, in app: XCUIApplication) {
        let open = element("today.checkin", in: app)
        scroll(to: open, in: app)
        settle()
        open.tap()
        let tab = element("checkin.tab.\(topic)", in: app)
        XCTAssertTrue(tab.waitForExistence(timeout: 30))
        tab.tap()
    }

    /// Pain (IOS-121): the advice changes the plan only when asked to, and its card stays on Today until it is deleted.
    @MainActor
    func testPainRestsTodayUntilDeleted() throws {
        let app = launchToday()
        openCheckIn("pain", in: app)
        let severe = element("checkin.pain.severity.severe", in: app)
        XCTAssertTrue(severe.waitForExistence(timeout: 30))
        severe.tap()
        let knee = element("checkin.pain.area.knee", in: app)
        scroll(to: knee, in: app)
        knee.tap()
        settle()
        try auditSheet(app)
        let submit = element("checkin.pain.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("checkin.pain.advice", in: app).waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app)
        element("checkin.close", in: app).tap()

        let delete = element("checkin.pain.hold.delete", in: app)
        XCTAssertTrue(element("today.ready", in: app).waitForExistence(timeout: 30))
        scroll(to: delete, in: app)
        settle()
        delete.tap()
        let confirm = element("checkin.hold.confirm", in: app)
        XCTAssertTrue(confirm.waitForExistence(timeout: 30))
        confirm.tap()
        XCTAssertTrue(element("checkin.pain.hold", in: app).waitForNonExistence(timeout: Self.timeout))
    }

    /// Pulls the sheet down by its title, twice for the iPhone's half height, and on the iPad taps beside it.
    @MainActor
    private func leaveBySwipeAndTap(_ app: XCUIApplication) {
        let window = app.windows.firstMatch.frame
        let origin = app.coordinate(withNormalizedOffset: .zero)
        for _ in 0..<2 {
            let close = element("checkin.close", in: app)
            XCTAssertTrue(close.exists, "a swipe closed the sheet")
            let title = origin.withOffset(CGVector(dx: window.midX, dy: close.frame.midY))
            title.press(
                forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: window.midX, dy: window.maxY - 20)))
            settle()
        }
        if UIDevice.current.userInterfaceIdiom == .pad {
            origin.withOffset(CGVector(dx: window.maxX - 12, dy: window.midY)).tap()
            settle()
        }
        XCTAssertTrue(element("checkin.sheet", in: app).exists, "the sheet closed with a note in it")
    }

    /// A warning sign in the note is asked about alone, with when to call for help; a "no" gives the advice for the pain.
    @MainActor
    func testAWarningSignInTheNoteIsAskedAbout() throws {
        let app = launchToday()
        openCheckIn("pain", in: app)
        let mild = element("checkin.pain.severity.mild", in: app)
        XCTAssertTrue(mild.waitForExistence(timeout: 30))
        mild.tap()
        let knee = element("checkin.pain.area.knee", in: app)
        scroll(to: knee, in: app)
        knee.tap()
        let note = element("checkin.pain.note", in: app)
        scroll(to: note, in: app)
        note.tap()
        note.typeText("I fainted on Tuesday")
        leaveBySwipeAndTap(app)
        XCTAssertEqual(note.value as? String, "I fainted on Tuesday", "the sheet closed and lost the note")
        let submit = element("checkin.pain.submit", in: app)
        scroll(to: submit, in: app)
        submit.tap()
        XCTAssertTrue(element("checkin.sign", in: app).waitForExistence(timeout: Self.timeout))
        let help = app.staticTexts.containing(NSPredicate(format: "label CONTAINS[c] 'emergency'")).firstMatch
        XCTAssertTrue(help.exists)
        XCTAssertFalse(element("checkin.pain.submit", in: app).exists)
        settle()
        try auditSheet(app)
        let denied = element("checkin.sign.no", in: app)
        scroll(to: denied, in: app)
        denied.tap()
        XCTAssertTrue(element("checkin.pain.advice", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(element("checkin.sign", in: app).exists)
    }

    /// The three answers save by themselves and pass the audit.
    @MainActor
    func testEnergyIsSavedAfterTheThirdAnswer() throws {
        let app = launchToday()
        openCheckIn("energy", in: app)
        for id in ["feel.energy.4", "feel.soreness.2", "feel.stress.3"] {
            // Today's own card, behind the sheet, has the same bars.
            let bar = element("checkin.sheet", in: app).buttons[id].firstMatch
            scroll(to: bar, in: app)
            XCTAssertTrue(app.canTap(bar), id)
            bar.tap()
        }
        XCTAssertTrue(app.staticTexts["Saved for today"].firstMatch.waitForExistence(timeout: Self.timeout))
        settle()
        try AuditRules.audit(app)
    }
}

extension CheckInUITests {
    /// Audits the sheet as it stands, and its text for clipping at full height. At the iPhone's half height iOS draws
    /// the whole sheet a little smaller, and there the audit calls texts clipped that the screen shows whole.
    @MainActor
    fileprivate func auditSheet(_ app: XCUIApplication) throws {
        try AuditRules.audit(app, for: XCUIAccessibilityAuditType.all.subtracting(.textClipped))
        openFully(app)
        try AuditRules.audit(app, for: .textClipped)
    }

    /// Pulls the half-height sheet up by its title. A sheet that is at full height already stays there.
    @MainActor
    fileprivate func openFully(_ app: XCUIApplication) {
        guard UIDevice.current.userInterfaceIdiom == .phone else { return }
        let window = app.windows.firstMatch.frame
        let close = element("checkin.close", in: app)
        let origin = app.coordinate(withNormalizedOffset: .zero)
        origin.withOffset(CGVector(dx: window.midX, dy: close.frame.midY))
            .press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: window.midX, dy: window.minY + 60)))
        settle()
        XCTAssertLessThan(close.frame.midY, window.midY, "the sheet did not open fully")
    }
}

extension CheckInUITests {
    /// Helper branch only: the same page, first at half height and then at full height. The first is expected to fail.
    @MainActor
    func testProbeTheHalfSheet() throws {
        let app = launchToday()
        openCheckIn("pain", in: app)
        let severe = element("checkin.pain.severity.severe", in: app)
        XCTAssertTrue(severe.waitForExistence(timeout: 30))
        severe.tap()
        settle()
        print("PROBE half: \(severe.frame)")
        try AuditRules.audit(app, for: .textClipped)
        print("PROBE half audited")
        openFully(app)
        print("PROBE full: \(severe.frame)")
        try AuditRules.audit(app, for: .textClipped)
        print("PROBE full audited")
    }

    /// Helper branch only: pictures of the half-height sheet at two larger text sizes.
    @MainActor
    func testProbeLargeTextInTheHalfSheet() throws {
        for size in ["UICTContentSizeCategoryXXXL", "UICTContentSizeCategoryAccessibilityL"] {
            let app = launchToday(textSize: size)
            openCheckIn("pain", in: app)
            let severe = element("checkin.pain.severity.severe", in: app)
            XCTAssertTrue(severe.waitForExistence(timeout: 30))
            severe.tap()
            settle()
            print("PROBE \(size) chip: \(severe.frame)")
            keepScreenshot("PROBE pain \(size)", of: app)
            let knee = element("checkin.pain.area.knee", in: app)
            scroll(to: knee, in: app)
            knee.tap()
            let note = element("checkin.pain.note", in: app)
            scroll(to: note, in: app)
            note.tap()
            note.typeText("I fainted on Tuesday")
            leaveBySwipeAndTap(app)
            let submit = element("checkin.pain.submit", in: app)
            scroll(to: submit, in: app)
            submit.tap()
            XCTAssertTrue(element("checkin.sign", in: app).waitForExistence(timeout: Self.timeout))
            settle()
            print("PROBE \(size) title: \(app.staticTexts["A question about what you wrote"].firstMatch.frame)")
            keepScreenshot("PROBE sign \(size)", of: app)
        }
    }
}
