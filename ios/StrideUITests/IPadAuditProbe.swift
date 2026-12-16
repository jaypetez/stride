import XCTest

/// Temporary probe, never merged: what does the iPad audit report on Fitness's multi-column layout?
@MainActor
enum Probe {
    static func rest(_ seconds: TimeInterval) {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "rest")], timeout: seconds)
    }

    static func nudge(_ app: XCUIApplication) {
        let start = app.coordinate(withNormalizedOffset: .zero)
            .withOffset(CGVector(dx: app.windows.firstMatch.frame.width - 10, dy: 600))
        let end = start.withOffset(CGVector(dx: 0, dy: -18))
        start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.3)
        rest(0.7)
    }

    /// Static texts cut by the window's bottom edge, and those wholly in its last 40 points.
    static func edgeText(in app: XCUIApplication) -> (cut: [String], low: [String]) {
        guard let root = try? app.snapshot() else { return (["no snapshot"], []) }
        let edge = app.windows.firstMatch.frame.maxY
        var cut: [String] = []
        var low: [String] = []
        func walk(_ node: any XCUIElementSnapshot) {
            let frame = node.frame
            if node.elementType == .staticText, frame.height > 0 {
                let text = "\(node.label.prefix(22))@\(Int(frame.minX)),\(Int(frame.minY))-\(Int(frame.maxY))"
                if frame.minY < edge, frame.maxY > edge { cut.append(text) }
                if frame.maxY <= edge, frame.maxY > edge - 40 { low.append(text) }
            }
            node.children.forEach(walk)
        }
        walk(root)
        return (cut, low)
    }

    static func audit(_ app: XCUIApplication, _ type: XCUIAccessibilityAuditType) -> String {
        var found: [String] = []
        let start = Date()
        do {
            try app.performAccessibilityAudit(for: type) { issue in
                found.append("\(issue.compactDescription)[\(issue.element?.label.prefix(20) ?? "no element")]")
                return true
            }
        } catch {
            found.append("TIMEOUT")
        }
        let seconds = String(format: "%.1fs", Date().timeIntervalSince(start))
        return (found.isEmpty ? "clean" : found.joined(separator: ",")) + " " + seconds
    }
}

final class IPadAuditProbe: XCTestCase {
    @MainActor
    private func launch(_ switches: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES", "-navigation", "<data></data>",
            "-StrideDemo", "-StrideNow", "2026-12-10T12:00:00Z",
        ] + switches.map { "-p-" + $0 }
        app.launch()
        let row = app.descendants(matching: .any)["nav.fitness"].firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 30))
        row.tap()
        XCTAssertTrue(app.descendants(matching: .any)["fitness.pmc"].firstMatch.waitForExistence(timeout: 90))
        Probe.rest(2)
        return app
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    @MainActor
    func testA_Variants() {
        let variants: [[String]] = [
            [], ["fixToday"], ["fixWeek"], ["fixToday", "fixWeek"], ["noTodayLabel"], ["noVdot"], ["noIntensity"],
            ["noVChart"], ["noVX"], ["noVY"], ["noVX", "noVY"], ["noVLegend"], ["noNote"], ["noVTitle"], [],
        ]
        for (index, variant) in variants.enumerated() {
            let app = launch(variant)
            shoot(app, "variant-\(index)-\(variant.joined(separator: "+"))")
            print("PROBE variant \(index) \(variant) -> \(Probe.audit(app, .elementDetection))")
        }
    }

    /// Which drags scroll the page on iPad.
    @MainActor
    func testB_Nudge() {
        let app = launch()
        let top = app.descendants(matching: .any)["fitness.pmc"].firstMatch
        let width = app.windows.firstMatch.frame.width
        for (across, down) in [(width - 10, -18), (width - 10, -40), (width * 0.7, -18), (width * 0.7, -40)] {
            let before = top.frame.minY
            let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: across, dy: 600))
            start.press(
                forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: down)), withVelocity: .slow,
                thenHoldForDuration: 0.3)
            Probe.rest(1)
            print("PROBE nudge x=\(across) dy=\(down) moved=\(top.frame.minY - before)")
        }
    }
}
