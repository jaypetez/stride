import XCTest

/// The shared rules for feature screens' accessibility audits.
///
/// - The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
/// - Contrast and Dynamic Type are judged only for text wholly in the clear area (``Layout/isInClearArea(_:)``): text
///   under a bar's glass or its scroll-edge fade, or cut by the window's edge, is measured against the blur.
///   Contrast issues the audit cannot attribute to an element come from that glass too. The brand colours
///   themselves are held to WCAG contrast by `DesignSystemTests`.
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

    /// Audits what is on screen now with the shared rules, failing once per issue they do not skip. `types` lets a
    /// long screen run the slow Dynamic Type check on its own, each within the audit's time limit.
    /// `skipUnattributedText` drops "Potentially inaccessible text" that names no element: only for a screen where
    /// those reports are known to be false, whose test then checks the text itself (see `FitnessUITests`).
    @MainActor
    static func audit(
        _ app: XCUIApplication, for types: XCUIAccessibilityAuditType = .all, skipUnattributedText: Bool = false
    ) throws {
        let layout = Layout(app)
        var failures: [String] = []
        try app.performAccessibilityAudit(for: types) { issue in
            if skipUnattributedText, isUnattributedText(issue) { return true }
            if let failure = layout.failure(for: issue) { failures.append(failure) }
            return true
        }
        guard !failures.isEmpty else { return }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "audit issues"
        shot.lifetime = .keepAlways
        XCTContext.runActivity(named: "Audit issues") { $0.add(shot) }
        for failure in failures {
            XCTFail(failure)
        }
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

        /// True when the frame lies wholly below every navigation bar above it and above the tab bar (or the
        /// window's bottom), clear of the bars' scroll-edge effect. On iPad, the strip of the detail column next to
        /// the sidebar lies under the sidebar's glass edge and shadow, so it is not clear either.
        func isInClearArea(_ frame: CGRect) -> Bool {
            let above = navigationBars.filter { $0.minX <= frame.midX && $0.maxX >= frame.midX }
            let top = above.map(\.maxY).max() ?? window.minY
            let bottom = tabBarTop.map { $0 - edgeEffect } ?? window.maxY - bottomEdge
            guard frame.minY >= top + edgeEffect, frame.maxY <= bottom else { return false }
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
