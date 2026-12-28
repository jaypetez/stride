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
        "states",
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
        try visit(upTo: "states", in: app) { sample in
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
        try visit(upTo: "choices", in: app) { sample in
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
