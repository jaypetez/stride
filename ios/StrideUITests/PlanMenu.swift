import XCTest

extension XCUIApplication {
    /// Opens the plan's one menu and returns its item `id`.
    @MainActor
    func openPlanMenu(to id: String, timeout: TimeInterval) -> XCUIElement {
        let menu = buttons["plan.export"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: timeout))
        menu.tap()
        let item = buttons[id].firstMatch
        if !item.waitForExistence(timeout: 5) {
            // The first tap after launch can be lost on CI: open the menu again.
            menu.tap()
        }
        XCTAssertTrue(item.waitForExistence(timeout: timeout))
        return item
    }
}
