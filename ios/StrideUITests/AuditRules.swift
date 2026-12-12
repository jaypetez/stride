import XCTest

/// The shared rules for feature screens' accessibility audits.
///
/// - The navigation bar's title is drawn by the system over its glass, so its contrast and clipping are Apple's.
/// - Contrast and Dynamic Type are judged only for text wholly in the clear area (``isInClearArea(_:in:)``): text
///   under a bar's glass or its scroll-edge fade, or cut by the window's edge, is measured against the blur.
///   Contrast issues the audit cannot attribute to an element come from that glass too. The brand colours
///   themselves are held to WCAG contrast by `DesignSystemTests`.
/// - Sidebar rows belong to the shell and are audited by `AppShellUITests`, so a feature test skips them.
///
/// Every other issue fails, naming the element, its id and frame, with a screenshot attached.
enum AuditRules {
    /// How far the bars' scroll-edge effect fades the content next to them, in points.
    static let edgeEffect: CGFloat = 32
    /// Without a tab bar, the bottom edge: the home indicator's safe area plus the edge effect. Text there leaves the
    /// window when the audit grows it, so its Dynamic Type cannot be judged either.
    static let bottomEdge: CGFloat = 72

    /// Handles one audit issue for a feature screen; always returns true (the issue is either skipped or failed).
    @MainActor
    static func handle(_ issue: XCUIAccessibilityAuditIssue, in app: XCUIApplication) -> Bool {
        guard let element = issue.element else {
            if issue.auditType == .contrast { return true }
            XCTFail("\(issue.compactDescription) (no element): \(issue.detailedDescription)")
            return true
        }
        let frame = element.frame
        let titles = app.navigationBars.staticTexts.allElementsBoundByIndex
        if titles.contains(where: { $0.frame == frame }) { return true }
        let measuredAgainstGlass = issue.auditType == .contrast || issue.auditType == .dynamicType
        if measuredAgainstGlass, !isInClearArea(frame, in: app) { return true }
        if isInSidebarRow(frame, in: app) { return true }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "audit: \(element.label)"
        shot.lifetime = .keepAlways
        XCTContext.runActivity(named: "Audit issue") { $0.add(shot) }
        let kind = "type \(element.elementType.rawValue), id '\(element.identifier)'"
        XCTFail("\(issue.compactDescription): '\(element.label)' \(kind) at \(frame)")
        return true
    }

    /// The sidebar panel's margin past its rows' trailing edge, in points.
    static let sidebarMargin: CGFloat = 24

    /// True when the frame lies wholly below every navigation bar above it and above the tab bar (or the window's
    /// bottom), clear of the bars' scroll-edge effect. On iPad, the strip of the detail column next to the sidebar
    /// lies under the sidebar's glass edge and shadow, so it is not clear either.
    @MainActor
    static func isInClearArea(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let window = app.windows.firstMatch.frame
        let bars = app.navigationBars.allElementsBoundByIndex.filter {
            $0.frame.minX <= frame.midX && $0.frame.maxX >= frame.midX
        }
        let top = bars.map(\.frame.maxY).max() ?? window.minY
        let tabBar = app.tabBars.firstMatch
        let bottom = tabBar.exists ? tabBar.frame.minY - edgeEffect : window.maxY - bottomEdge
        guard frame.minY >= top + edgeEffect, frame.maxY <= bottom else { return false }
        guard let sidebarEdge = sidebarTrailingEdge(in: app) else { return true }
        // Wholly in the sidebar's own column, or wholly past its glass edge; anything spanning the edge is covered.
        return frame.maxX <= sidebarEdge || frame.minX >= sidebarEdge + sidebarMargin + edgeEffect
    }

    /// The trailing edge of the shell's sidebar rows (`nav.*`), when the sidebar is on screen.
    @MainActor
    static func sidebarTrailingEdge(in app: XCUIApplication) -> CGFloat? {
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        let frames = rows.allElementsBoundByIndex.map(\.frame).filter { $0.width > 0 && $0.minX >= 0 }
        guard !app.tabBars.firstMatch.exists, let edge = frames.map(\.maxX).max() else { return nil }
        return edge
    }

    /// True when the frame lies inside one of the shell's sidebar rows (`nav.*`).
    @MainActor
    static func isInSidebarRow(_ frame: CGRect, in app: XCUIApplication) -> Bool {
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'nav.'"))
        return rows.allElementsBoundByIndex.contains { $0.frame.contains(frame) }
    }
}
