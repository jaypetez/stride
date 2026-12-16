import Vision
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

    /// Text recognised on screen that no accessibility element around it has in its label or value.
    @MainActor
    private func unmatched(_ app: XCUIApplication) -> [String] {
        guard let image = app.screenshot().image.cgImage, let root = try? app.snapshot() else { return ["no image"] }
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = false
        do { try VNImageRequestHandler(cgImage: image).perform([request]) } catch { return ["vision: \(error)"] }
        var nodes: [(frame: CGRect, text: String)] = []
        func walk(_ node: any XCUIElementSnapshot) {
            nodes.append((node.frame, "\(node.label) \(node.value as? String ?? "")"))
            node.children.forEach(walk)
        }
        walk(root)
        func plain(_ text: String) -> String { text.lowercased().filter { $0.isLetter || $0.isNumber } }
        let size = app.windows.firstMatch.frame.size
        return (request.results ?? []).compactMap { result -> String? in
            guard let text = result.topCandidates(1).first?.string else { return nil }
            let box = result.boundingBox
            let frame = CGRect(
                x: box.minX * size.width, y: (1 - box.maxY) * size.height, width: box.width * size.width,
                height: box.height * size.height)
            let around = nodes.filter { $0.frame.insetBy(dx: -4, dy: -4).intersects(frame) }
            if around.contains(where: { plain($0.text).contains(plain(text)) }) { return nil }
            return "'\(text)'@\(Int(frame.minX)),\(Int(frame.minY))-\(Int(frame.maxX)),\(Int(frame.maxY))"
        }
    }

    @MainActor
    func testB_Variants() {
        let variants: [[String]] = [
            [], ["overlay"], ["shape"], ["noGraph"], ["short"], ["noSymbols"], ["noTick"], ["noRule"], ["pad8"], ["pad16"],
            ["noVTitle"], ["noVY"], ["noVChart"], ["noTodayLabel"], ["noIntensity", "noTodayLabel"], ["overlay", "noTodayLabel"],
        ]
        for variant in variants {
            let app = launch(variant)
            shoot(app, "variant-\(variant.joined())")
            print("PROBE \(variant) frames \(around(app))")
            for step in 0...2 {
                print("PROBE \(variant) \(step) -> \(Probe.audit(app, .elementDetection))")
                let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 720, dy: 600))
                start.press(
                    forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -60)), withVelocity: .slow,
                    thenHoldForDuration: 0.3)
                Probe.rest(1)
            }
        }
    }

    /// The VDOT card's elements with their frames.
    @MainActor
    private func around(_ app: XCUIApplication) -> [String] {
        guard let root = try? app.snapshot() else { return ["no snapshot"] }
        var found: [String] = []
        func walk(_ node: any XCUIElementSnapshot, _ inside: Bool) {
            let here = inside || node.identifier == "fitness.vdot"
            if here {
                let box = node.frame
                found.append(
                    "\(node.elementType.rawValue) \(node.identifier) '\(node.label.prefix(24))...\(node.label.suffix(40))' "
                        + "\(Int(box.minX)),\(Int(box.minY))-\(Int(box.maxX)),\(Int(box.maxY))")
            }
            node.children.forEach { walk($0, here) }
        }
        walk(root, false)
        return found
    }
}
