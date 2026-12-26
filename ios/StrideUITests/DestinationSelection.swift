import UIKit
import XCTest

extension XCUIApplication {
    /// How long a tapped tab or sidebar row gets to become selected.
    private static let selectionTimeout: TimeInterval = 10

    /// Opens a top-level destination, by its tab on iPhone or its sidebar row on iPad, and waits for its screen.
    ///
    /// It taps once. A second tap would hide a selection that the app itself takes back, so a failure says which of
    /// the three things went wrong (#1149):
    /// - "never selected": no check saw it selected, so the tap was lost, or the app took it back at once;
    /// - "selection reset": it became selected, and later another one was;
    /// - "did not open": it stayed selected, and its screen never came.
    @MainActor
    func openDestination(
        _ label: String, id: String, timeout: TimeInterval = 30, file: StaticString = #filePath, line: UInt = #line
    ) {
        guard let control = destinationControl(label, id: id, timeout: timeout) else {
            XCTFail("no tab or sidebar row for \(label)", file: file, line: line)
            return
        }
        control.tap()
        guard Self.poll(for: Self.selectionTimeout, until: { control.isSelected }) else {
            let seconds = Int(Self.selectionTimeout)
            let message = "never selected: \(label) in the \(seconds) s after its tap, \(selectedDestination) is"
            XCTFail(message, file: file, line: line)
            return
        }
        let screen = descendants(matching: .any)["screen.\(id)"].firstMatch
        let opened = screen.exists || screen.waitForExistence(timeout: timeout)
        if !control.isSelected {
            let message = "selection reset: \(label) was selected after its tap, and now \(selectedDestination) is"
            XCTFail(message, file: file, line: line)
        } else if !opened {
            XCTFail("\(label) is selected, but its screen did not open", file: file, line: line)
        }
    }

    /// The tab or the sidebar row, whichever this window shows. The device's usual one is looked up first.
    @MainActor
    private func destinationControl(_ label: String, id: String, timeout: TimeInterval) -> XCUIElement? {
        let tab = tabBars.buttons[label]
        let row = descendants(matching: .any)["nav.\(id)"].firstMatch
        let candidates = UIDevice.current.userInterfaceIdiom == .pad ? [row, tab] : [tab, row]
        var found: XCUIElement?
        _ = Self.poll(for: timeout) {
            found = candidates.first { $0.exists }
            return found != nil
        }
        return found
    }

    /// The selected tab or sidebar row's label, for a failure message.
    @MainActor
    private var selectedDestination: String {
        let tabs = tabBars.buttons.allElementsBoundByIndex
        let rows = descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        let selected = (tabs + rows.allElementsBoundByIndex).filter(\.isSelected).map(\.label)
        return selected.isEmpty ? "nothing" : selected.joined(separator: " and ")
    }

    /// Checks `condition` now and then twice a second until it holds or `timeout` has passed.
    @MainActor
    private static func poll(for timeout: TimeInterval, until condition: () -> Bool) -> Bool {
        let deadline = Date(timeIntervalSinceNow: timeout)
        while !condition() {
            guard Date() < deadline else { return false }
            Thread.sleep(forTimeInterval: 0.5)
        }
        return true
    }
}
