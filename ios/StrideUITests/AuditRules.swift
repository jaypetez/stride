import UIKit
import XCTest

/// The shared rules for feature screens' accessibility audits.
///
/// - The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
/// - Contrast and Dynamic Type are judged only for text wholly in the clear area (``Layout/isInClearArea(_:)``): text
///   under a bar's glass or its scroll-edge fade, or cut by the window's edge, is measured against the blur.
///   Contrast issues the audit cannot attribute to an element come from that glass too. The brand colours
///   themselves are held to WCAG contrast by `DesignSystemTests`.
/// - A view switch pinned under the navigation bar (Progress's `progress.switch`, NAV-032) is a bar too: the page
///   scrolls on beneath it, and text it covers is measured against the switch (run 50631909448).
/// - Sidebar rows belong to the shell and are audited by `AppShellUITests`, so a feature test skips them.
///
/// Every other issue fails, naming the element, its id and frame, with one screenshot attached per audit.
///
/// The screen's bars and sidebar are read once, before the audit: querying the app inside the issue handler makes
/// the audit itself time out ("Audit failed to complete in time"). So is every element's frame, in one snapshot:
/// the audit scrolls a scroll view itself and can leave it elsewhere, so an issue's element may report a frame in
/// the clear area for text the audit measured under a bar (see ``Layout/framesBefore``).
enum AuditRules {
    /// How far the bars' scroll-edge effect fades the content next to them, in points.
    static let edgeEffect: CGFloat = 32
    /// Without a tab bar, the bottom edge: the home indicator's safe area plus the edge effect. Text there leaves the
    /// window when the audit grows it, so its Dynamic Type cannot be judged either.
    static let bottomEdge: CGFloat = 72
    /// The sidebar panel's margin past its rows' trailing edge, in points.
    static let sidebarMargin: CGFloat = 24
    /// Opaque views pinned under the navigation bar that the page scrolls beneath, by accessibility identifier.
    static let pinnedBars = ["progress.switch"]

    /// Audits what is on screen now with the shared rules, failing once per issue they do not skip. `types` lets a
    /// long screen run the slow Dynamic Type check on its own, each within the audit's time limit.
    /// `skipUnattributedText` drops "Potentially inaccessible text" that names no element: only for a screen where
    /// those reports are known to be false, whose test then checks the text itself (see `FitnessUITests`).
    /// `measuresContrast` checks each contrast report against the screen's pixels (see ``isReadable(_:in:_:)``): only
    /// for scrolled pages, where the audit has reported near-black text on white.
    @MainActor
    static func audit(
        _ app: XCUIApplication, for types: XCUIAccessibilityAuditType = .all, skipUnattributedText: Bool = false,
        measuresContrast: Bool = false
    ) throws {
        var layout = Layout(app)
        var failures: [String] = []
        var contrastReports: [ContrastReport] = []
        for attempt in 1...attempts {
            failures = []
            contrastReports = []
            do {
                try app.performAccessibilityAudit(for: types) { issue in
                    if skipUnattributedText, isUnattributedText(issue) { return true }
                    guard let failure = layout.failure(for: issue) else { return true }
                    if measuresContrast, issue.auditType == .contrast, let frame = layout.unmovedFrame(of: issue) {
                        contrastReports.append(ContrastReport(failure: failure, frame: frame))
                    } else {
                        failures.append(failure)
                    }
                    return true
                }
                break
            } catch let error as NSError where isTimeout(error) && attempt < attempts {
                XCTContext.runActivity(named: "The audit timed out; attempt \(attempt + 1) of \(attempts)") { _ in }
                layout = Layout(app)
            }
        }
        guard !failures.isEmpty || !contrastReports.isEmpty else { return }
        let screen = app.screenshot()
        failures += contrastReports.filter { !isReadable($0, in: screen.image, layout.window.width) }.map(\.failure)
        guard !failures.isEmpty else { return }
        let shot = XCTAttachment(screenshot: screen)
        shot.name = "audit issues"
        shot.lifetime = .keepAlways
        XCTContext.runActivity(named: "Audit issues") { $0.add(shot) }
        for failure in failures {
            XCTFail(failure)
        }
    }

    /// How many times an audit runs when it times out. On a busy CI simulator the audit can fail with "Audit failed
    /// to complete in time" (Runs' run detail in run 51044926952, Fitness in run 51045033083) on a screen that passes
    /// when it is run again. Only that error is retried: every issue the audit reports still fails the test.
    static let attempts = 3

    /// True for the audit's own time limit, `com.apple.xcode.xctest.accessibilityAudit` code -56.
    private static func isTimeout(_ error: NSError) -> Bool {
        error.domain == "com.apple.xcode.xctest.accessibilityAudit" && error.code == -56
    }

    /// A contrast issue on text that is still where it was when the audit began, so the screen shows what it measured.
    private struct ContrastReport {
        let failure: String
        let frame: CGRect
    }

    /// True when the reported text's pixels reach WCAG AA, which makes the report a false alarm. On Today the audit
    /// failed "This week" just above the tab bar where the recording shows 7.3:1 (run 49957971636), and on Fitness
    /// "Z1" on white (run 49935144709). Text that really falls short, or that cannot be measured, still fails.
    @MainActor
    private static func isReadable(_ report: ContrastReport, in screen: UIImage, _ windowWidth: CGFloat) -> Bool {
        guard let ratio = PixelContrast.ratio(in: screen, at: report.frame, windowWidth: windowWidth) else {
            return false
        }
        let measured = (ratio * 10).rounded() / 10
        XCTContext.runActivity(named: "Measured \(measured):1 for \(report.failure)") { _ in }
        return ratio >= PixelContrast.minimum
    }

    /// "Potentially inaccessible text" that the audit cannot place on any element.
    @MainActor
    private static func isUnattributedText(_ issue: XCUIAccessibilityAuditIssue) -> Bool {
        issue.auditType == .elementDetection && issue.element == nil
            && issue.compactDescription == "Potentially inaccessible text"
    }

    /// Where the system's bars and the shell's sidebar are, read once before an audit.
    struct Layout {
        let window: CGRect
        let navigationBars: [CGRect]
        /// The ``AuditRules/pinnedBars`` on screen.
        let pinnedBars: [CGRect]
        let titles: [CGRect]
        /// The tab bar's top edge, when there is a tab bar.
        let tabBarTop: CGFloat?
        let sidebarRows: [CGRect]
        /// Every element's frame when the audit began, by ``key(_:_:_:)``. The Dynamic Type and clipped-text checks
        /// grow the text and shrink it back, and the page can scroll as they do: on Fitness (iPhone) an audit that
        /// started at the end of the page, with the calendar's title under the navigation bar's glass, left the page
        /// about 170 pt higher, with it in the clear area. The issue's element and the screenshot are read after the
        /// audit, so only these frames show where it measured. A long screen runs those two checks apart from the
        /// others (see `FitnessUITests`).
        let framesBefore: [String: [CGRect]]

        @MainActor
        init(_ app: XCUIApplication) {
            window = app.windows.firstMatch.frame
            navigationBars = app.navigationBars.allElementsBoundByIndex.map(\.frame)
            pinnedBars = AuditRules.pinnedBars.map { app.descendants(matching: .any)[$0].firstMatch }
                .filter(\.exists).map(\.frame)
            titles = app.navigationBars.staticTexts.allElementsBoundByIndex.map(\.frame)
            let tabBar = app.tabBars.firstMatch
            tabBarTop = tabBar.exists ? tabBar.frame.minY : nil
            let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
            sidebarRows = rows.allElementsBoundByIndex.map(\.frame).filter { $0.width > 0 && $0.minX >= 0 }
            var frames: [String: [CGRect]] = [:]
            if let root = try? app.snapshot() {
                Self.collect(root, into: &frames)
            }
            framesBefore = frames
        }

        /// Identifies an element across the audit by its type, id and label.
        static func key(_ type: XCUIElement.ElementType, _ identifier: String, _ label: String) -> String {
            "\(type.rawValue)|\(identifier)|\(label)"
        }

        @MainActor
        private static func collect(_ snapshot: any XCUIElementSnapshot, into frames: inout [String: [CGRect]]) {
            frames[key(snapshot.elementType, snapshot.identifier, snapshot.label), default: []].append(snapshot.frame)
            for child in snapshot.children {
                collect(child, into: &frames)
            }
        }

        /// The failure message for an issue, or nil when the rules skip it.
        @MainActor
        func failure(for issue: XCUIAccessibilityAuditIssue) -> String? {
            guard let element = issue.element else {
                if issue.auditType == .contrast { return nil }
                return "\(issue.compactDescription) (no element): \(issue.detailedDescription)"
            }
            let frame = element.frame
            if titles.contains(frame) { return nil }
            let type = element.elementType
            let identifier = element.identifier
            let label = element.label
            let measuredAgainstGlass = issue.auditType == .contrast || issue.auditType == .dynamicType
            // Clear both where the element was when the audit began and where it is now.
            let frames = [frame] + (framesBefore[Self.key(type, identifier, label)] ?? [])
            if measuredAgainstGlass, !frames.allSatisfy(isInClearArea) { return nil }
            if sidebarRows.contains(where: { $0.contains(frame) }) { return nil }
            let kind = "type \(type.rawValue), id '\(identifier)'"
            return "\(issue.compactDescription): '\(label)' \(kind) at \(frame)"
        }

        /// The issue's element's frame, when it is the same as before the audit; nil when the page has moved.
        @MainActor
        func unmovedFrame(of issue: XCUIAccessibilityAuditIssue) -> CGRect? {
            guard let element = issue.element else { return nil }
            let frame = element.frame
            let before = framesBefore[Self.key(element.elementType, element.identifier, element.label)] ?? []
            return before.contains { $0.insetBy(dx: -1, dy: -1).contains(frame) } ? frame : nil
        }

        /// True when the frame lies wholly below every navigation bar above it (clear of the bars' scroll-edge effect)
        /// and every pinned bar, and above the tab bar (or the window's bottom). On iPad, the strip of the detail
        /// column next to the sidebar lies under the sidebar's glass edge and shadow, so it is not clear either.
        func isInClearArea(_ frame: CGRect) -> Bool {
            func spans(_ bar: CGRect) -> Bool { bar.minX <= frame.midX && bar.maxX >= frame.midX }
            let barTop = (navigationBars.filter(spans).map(\.maxY).max() ?? window.minY) + edgeEffect
            let top = max(barTop, pinnedBars.filter(spans).map(\.maxY).max() ?? window.minY)
            let bottom = tabBarTop.map { $0 - edgeEffect } ?? window.maxY - bottomEdge
            guard frame.minY >= top, frame.maxY <= bottom else { return false }
            guard let sidebarEdge else { return true }
            // Wholly in the sidebar's own column, or wholly past its glass edge; anything spanning the edge is covered.
            return frame.maxX <= sidebarEdge || frame.minX >= sidebarEdge + sidebarMargin + edgeEffect
        }

        /// The trailing edge of the shell's sidebar rows (`nav.*`), when the sidebar is on screen.
        var sidebarEdge: CGFloat? {
            tabBarTop == nil ? sidebarRows.map(\.maxX).max() : nil
        }
    }
}
