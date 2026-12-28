import UIKit
import XCTest

/// The Floodlit components (IOS-110) in the running app, before any screen uses them: `-StrideFloodlit` opens their
/// samples one page at a time. Each page passes the accessibility audit, and VoiceOver finds the names, values and
/// states the components promise.
final class FloodlitUITests: XCTestCase {
    private static let timeout: TimeInterval = 60
    /// `FloodlitSample`'s cases, in order.
    private static let samples = [
        "hero", "heroTones", "numbers", "cards", "buttons", "controls", "choices", "rows", "status", "skeletons",
        "states", "stepBars", "rangeLanes", "seasonBars", "splitBars", "lineCharts", "lineChartStates", "linkedCharts",
        "trends",
    ]

    /// On iPad the audit reports "Potentially inaccessible text" with no element, a false alarm (see
    /// `AccessibilityAuditTests`).
    @MainActor
    private static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    @MainActor
    private func launch(dark: Bool = false) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-StrideFloodlit", "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
            "-StrideAppearance", dark ? "dark" : "light",
        ]
        app.launch()
        return app
    }

    /// Shows the samples in turn, from the first up to and including `last`, and runs `check` on each one.
    @MainActor
    private func visit(upTo last: String, in app: XCUIApplication, check: (String) throws -> Void) throws {
        for sample in Self.samples {
            XCTAssertTrue(
                app.navigationBars[sample].waitForExistence(timeout: Self.timeout), "\(sample) did not show")
            try check(sample)
            if sample == last { return }
            app.buttons["floodlit.next"].firstMatch.tap()
        }
    }

    @MainActor
    private func auditEverySample(dark: Bool) throws {
        let app = launch(dark: dark)
        try visit(upTo: "trends", in: app) { sample in
            // Lets the page's change settle before it is measured.
            _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 1)
            try XCTContext.runActivity(named: "Audit \(sample)") { _ in
                try AuditRules.audit(app, skipUnattributedText: Self.isPad, measuresContrast: true)
            }
        }
    }

    @MainActor
    func testEverySamplePassesTheAccessibilityAudit() throws {
        try auditEverySample(dark: false)
    }

    @MainActor
    func testEverySamplePassesTheAccessibilityAuditInDark() throws {
        try auditEverySample(dark: true)
    }

    @MainActor
    func testVoiceOverFindsNamesValuesAndStates() throws {
        let app = launch()
        try visit(upTo: "rows", in: app) { sample in
            switch sample {
            case "hero":
                XCTAssertTrue(app.staticTexts["26 km"].exists, "the number and its unit are one text")
                XCTAssertTrue(app.staticTexts["Today"].exists, "the tag is read as written, not in capitals")
                XCTAssertTrue(app.buttons["Adjust"].exists)
            case "numbers":
                XCTAssertTrue(app.staticTexts["3 hours 28 minutes 41 seconds"].exists)
            case "buttons":
                XCTAssertEqual(app.buttons["Connecting"].value as? String, "Loading")
                XCTAssertFalse(app.buttons["Not possible now"].isEnabled)
            case "controls":
                checkControls(in: app)
            case "rows":
                XCTAssertTrue(app.buttons["Appearance, Follows the phone"].isSelected)
                XCTAssertFalse(app.buttons["Notifications, Morning report"].isSelected)
                XCTAssertTrue(app.staticTexts["Sam Rivers"].exists, "the avatar's initials are not read")
            case "choices":
                XCTAssertTrue(app.buttons["floodlit.effort.okay"].isSelected)
                app.buttons["floodlit.effort.hard"].tap()
                XCTAssertTrue(app.buttons["floodlit.effort.hard"].isSelected)
                XCTAssertFalse(app.buttons["floodlit.effort.okay"].isSelected)
            default:
                break
            }
        }
    }

    /// The moment an element of a chart reads, "Point 25" of "Point 25, 5:20 /km".
    @MainActor
    private func moment(of chart: XCUIElement) -> String {
        let value = chart.value as? String ?? ""
        return String(value.prefix { $0 != "," })
    }

    @MainActor
    func testChartsWithOneScrubberShowTheSameMoment() throws {
        let app = launch()
        try visit(upTo: "linkedCharts", in: app) { _ in }
        let pace = app.descendants(matching: .any)["floodlit.linked.pace"].firstMatch
        let heartRate = app.descendants(matching: .any)["floodlit.linked.heartRate"].firstMatch
        XCTAssertTrue(pace.waitForExistence(timeout: Self.timeout))
        XCTAssertEqual(moment(of: pace), "Point 25")
        XCTAssertEqual(moment(of: heartRate), "Point 25")

        let start = pace.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.4))
        start.press(forDuration: 0.1, thenDragTo: pace.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.4)))
        let dragged = moment(of: pace)
        XCTAssertNotEqual(dragged, "Point 25", "a sideways drag picks another moment")
        XCTAssertEqual(moment(of: heartRate), dragged)

        heartRate.coordinate(withNormalizedOffset: CGVector(dx: 0.4, dy: 0.4)).tap()
        let tapped = moment(of: heartRate)
        XCTAssertNotEqual(tapped, dragged, "a tap picks another moment")
        XCTAssertEqual(moment(of: pace), tapped)

        // The iPhone simulator has no hardware keyboard that moves the focus.
        guard Self.isPad else { return }
        // The first key connects the simulator's keyboard; a tap moves the focus only once there is one. It stays
        // connected for the tests after this one, with the keyboard on screen put away.
        app.typeKey(.escape, modifierFlags: [])
        heartRate.coordinate(withNormalizedOffset: CGVector(dx: 0.6, dy: 0.4)).tap()
        let next = moment(of: heartRate)
        XCTAssertNotEqual(next, tapped)
        let number = try XCTUnwrap(Int(next.filter(\.isNumber)))
        app.typeKey(.rightArrow, modifierFlags: [])
        XCTAssertEqual(moment(of: heartRate), "Point \(number + 1)", "the arrow keys go on from the tap")
        XCTAssertEqual(moment(of: pace), "Point \(number + 1)")
    }

    @MainActor
    func testAChartDoesNotStopThePageFromScrolling() throws {
        // On the iPad the page fits its window, so there is nothing to scroll.
        try XCTSkipIf(Self.isPad)
        let app = launch()
        // Taller than the phone's window: the page before it fits, and would not move whatever the chart does.
        try visit(upTo: "lineChartStates", in: app) { _ in }
        let chart = app.descendants(matching: .any)["floodlit.chart.pace"].firstMatch
        XCTAssertTrue(chart.waitForExistence(timeout: Self.timeout))
        let top = chart.frame.minY
        let picked = chart.value as? String
        chart.swipeUp()
        let scrolled = chart.frame.minY
        XCTAssertLessThan(scrolled, top - 40, "a quick swipe scrolls the page")
        let start = chart.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 200)))
        XCTAssertGreaterThan(chart.frame.minY, scrolled + 40, "and so does a slower drag, back down")
        XCTAssertEqual(chart.value as? String, picked, "and the scrubber stayed")
    }

    @MainActor
    private func checkControls(in app: XCUIApplication) {
        XCTAssertTrue(app.buttons["floodlit.segment.runs"].isSelected)
        app.buttons["floodlit.segment.records"].tap()
        XCTAssertTrue(app.buttons["floodlit.segment.records"].isSelected)
        XCTAssertFalse(app.buttons["floodlit.segment.runs"].isSelected)
        XCTAssertTrue(app.buttons["Send to watch, FIT file"].exists)
        let bib = app.buttons["Pin the bib, The night before"]
        XCTAssertEqual(bib.value as? String, "Not done")
        bib.tap()
        XCTAssertEqual(bib.value as? String, "Done")
    }
}
