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
/// the audit itself time out ("Audit failed to complete in time").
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
    @MainActor
    static func audit(_ app: XCUIApplication, for types: XCUIAccessibilityAuditType = .all) throws {
        let layout = Layout(app)
        var failures: [String] = []
        try app.performAccessibilityAudit(for: types) { issue in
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

    /// Where the system's bars and the shell's sidebar are, read once before an audit.
    struct Layout {
        let window: CGRect
        let navigationBars: [CGRect]
        let titles: [CGRect]
        /// The tab bar's top edge, when there is a tab bar.
        let tabBarTop: CGFloat?
        let sidebarRows: [CGRect]

        @MainActor
        init(_ app: XCUIApplication) {
            window = app.windows.firstMatch.frame
            navigationBars = app.navigationBars.allElementsBoundByIndex.map(\.frame)
            titles = app.navigationBars.staticTexts.allElementsBoundByIndex.map(\.frame)
            let tabBar = app.tabBars.firstMatch
            tabBarTop = tabBar.exists ? tabBar.frame.minY : nil
            let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
            sidebarRows = rows.allElementsBoundByIndex.map(\.frame).filter { $0.width > 0 && $0.minX >= 0 }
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
            let measuredAgainstGlass = issue.auditType == .contrast || issue.auditType == .dynamicType
            if measuredAgainstGlass, !isInClearArea(frame) { return nil }
            if sidebarRows.contains(where: { $0.contains(frame) }) { return nil }
            let kind = "type \(element.elementType.rawValue), id '\(element.identifier)'"
            return "\(issue.compactDescription): '\(element.label)' \(kind) at \(frame)"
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
