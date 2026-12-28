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
/// The screen's bars, its sidebar and every element's frame are read once, before the audit, from one snapshot of the
/// app. Every query walks the whole app again (2 to 5 s each on the iPad's methods page, and there were 14 per audit),
/// which gave a stalled simulator more chances to time out (#1170). Querying the app inside the issue handler makes
/// the audit itself time out ("Audit failed to complete in time"). The frames are needed because the audit scrolls a
/// scroll view itself and can leave it elsewhere, so an issue's element may report a frame in the clear area for text
/// the audit measured under a bar (see ``Layout/framesBefore``).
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
        var layout = try Layout.read(app)
        var failures: [String] = []
        var contrastReports: [ContrastReport] = []
        for attempt in 1...attempts {
            failures = []
            contrastReports = []
            do {
                try app.performAccessibilityAudit(for: types) { issue in
                    if skipUnattributedText || layout.isBesideSidebar, isUnattributedText(issue) { return true }
                    guard let finding = layout.finding(for: issue) else { return true }
                    if measuresContrast, issue.auditType == .contrast, let frame = finding.unmovedFrame {
                        contrastReports.append(ContrastReport(failure: finding.failure, frame: frame))
                    } else {
                        failures.append(finding.failure)
                    }
                    return true
                }
                break
            } catch let error where isTimeout(error) && attempt < attempts {
                XCTContext.runActivity(named: "The audit timed out; attempt \(attempt + 1) of \(attempts)") { _ in }
                layout = try Layout.read(app)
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
    static func isTimeout(_ error: any Error) -> Bool {
        let error = error as NSError
        return error.domain == "com.apple.xcode.xctest.accessibilityAudit" && error.code == -56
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

    /// An issue the rules do not skip.
    struct Finding {
        let failure: String
        /// The element's frame, when it is the same as before the audit; nil when the page has moved.
        var unmovedFrame: CGRect?
    }

    /// Where the system's bars and the shell's sidebar are, read once before an audit.
    struct Layout {
        private(set) var window = CGRect.null
        private(set) var navigationBars: [CGRect] = []
        /// The ``AuditRules/pinnedBars`` on screen, by identifier.
        private(set) var pinnedBars: [String: CGRect] = [:]
        /// The navigation bars' texts.
        private(set) var titles: [CGRect] = []
        /// The tab bar's top edge, when there is a tab bar.
        private(set) var tabBarTop: CGFloat?
        private(set) var sidebarRows: [CGRect] = []
        /// Every element's frame when the audit began, by ``key(_:)``. The Dynamic Type and clipped-text checks
        /// grow the text and shrink it back, and the page can scroll as they do: on Fitness (iPhone) an audit that
        /// started at the end of the page, with the calendar's title under the navigation bar's glass, left the page
        /// about 170 pt higher, with it in the clear area. The issue's element and the screenshot are read after the
        /// audit, so only these frames show where it measured. A long screen runs those two checks apart from the
        /// others (see `FitnessUITests`).
        private(set) var framesBefore: [String: [CGRect]] = [:]
        /// The frames of those that reached out of their own scroll view, where nothing of them is drawn. The iPad's
        /// check-in sheet ends half way down the screen: the audit measured the texts below its edge against the page
        /// behind it (run 52252008610: "Since today", "Easy running only").
        private(set) var cutOff: [String: [CGRect]] = [:]

        @MainActor
        init(_ app: XCUIApplication) throws {
            let root = try app.snapshot()
            collect(root, inNavigationBar: false, visible: .infinite)
            if window.isNull { window = root.frame }
        }

        /// Reads the layout, once more if XCTest gave up on the snapshot because the simulator had stalled (#1170).
        ///
        /// Only that one error is let through, once per read, and it is a warning on the workflow run. It cannot hide
        /// a failure of the app's: reading the layout checks nothing, so no result is lost, and every check of the
        /// audit still has to run and pass afterwards. An app that really hangs fails the second read, and so the test.
        @MainActor
        static func read(_ app: XCUIApplication) throws -> Layout {
            do {
                return try Layout(app)
            } catch let error where "\(error)".contains(stall) || error.localizedDescription.contains(stall) {
                let warning = "The simulator stalled before an audit (#1170): \(error.localizedDescription)"
                print("\n::warning title=Simulator stall::\(warning.replacingOccurrences(of: "\n", with: " "))")
                XCTContext.runActivity(named: warning) { _ in }
                return try Layout(app)
            }
        }

        /// What XCTest says when it gives up on a query or a snapshot.
        private static let stall = "Timed out while evaluating UI query"

        /// Identifies an element across the audit by its type, id and label.
        @MainActor
        private static func key(_ element: any XCUIElementSnapshot) -> String {
            "\(element.elementType.rawValue)|\(element.identifier)|\(element.label)"
        }

        /// Notes the element and then everything in it, in the order XCTest's own queries find them.
        @MainActor
        private mutating func collect(
            _ element: any XCUIElementSnapshot, inNavigationBar: Bool, visible: CGRect
        ) {
            let frame = element.frame
            let identifier = element.identifier
            framesBefore[Self.key(element), default: []].append(frame)
            if !visible.insetBy(dx: -1, dy: -1).contains(frame) {
                cutOff[Self.key(element), default: []].append(frame)
            }
            switch element.elementType {
            case .window where window.isNull: window = frame
            case .navigationBar: navigationBars.append(frame)
            case .staticText where inNavigationBar: titles.append(frame)
            case .tabBar where tabBarTop == nil: tabBarTop = frame.minY
            default: break
            }
            if AuditRules.pinnedBars.contains(identifier), pinnedBars[identifier] == nil {
                pinnedBars[identifier] = frame
            }
            if identifier.hasPrefix("nav."), frame.width > 0, frame.minX >= 0 { sidebarRows.append(frame) }
            let isInBar = inNavigationBar || element.elementType == .navigationBar
            let inside = element.elementType == .scrollView ? visible.intersection(frame) : visible
            for child in element.children {
                collect(child, inNavigationBar: isInBar, visible: inside)
            }
        }

        /// The issue as a failure, or nil when the rules skip it. Its element is read once, in one snapshot.
        @MainActor
        func finding(for issue: XCUIAccessibilityAuditIssue) -> Finding? {
            guard let issueElement = issue.element else {
                if issue.auditType == .contrast { return nil }
                return Finding(failure: "\(issue.compactDescription) (no element): \(issue.detailedDescription)")
            }
            let element: any XCUIElementSnapshot
            do {
                element = try issueElement.snapshot()
            } catch {
                // Not knowing where it is, no rule can skip it.
                let why = "its element could not be read: \(error.localizedDescription)"
                return Finding(failure: "\(issue.compactDescription) (\(why)): \(issue.detailedDescription)")
            }
            let frame = element.frame
            if titles.contains(frame) { return nil }
            let isCutOff = cutOff[Self.key(element), default: []].contains { $0.insetBy(dx: -1, dy: -1).contains(frame) }
            let before = framesBefore[Self.key(element)] ?? []
            // Clear both where the element was when the audit began and where it is now.
            let measuredAgainstGlass = issue.auditType == .contrast || issue.auditType == .dynamicType
            if measuredAgainstGlass, isCutOff { return nil }
            if measuredAgainstGlass, !([frame] + before).allSatisfy(isInClearArea) { return nil }
            if sidebarRows.contains(where: { $0.contains(frame) }) { return nil }
            let kind = "type \(element.elementType.rawValue), id '\(element.identifier)'"
            let hasNotMoved = before.contains { $0.insetBy(dx: -1, dy: -1).contains(frame) }
            return Finding(
                failure: "\(issue.compactDescription): '\(element.label)' \(kind) at \(frame)",
                unmovedFrame: hasNotMoved ? frame : nil)
        }

        /// True when the frame lies wholly below every navigation bar above it (clear of the bars' scroll-edge effect)
        /// and every pinned bar, and above the tab bar (or the window's bottom). On iPad, the strip of the detail
        /// column next to the sidebar lies under the sidebar's glass edge and shadow, so it is not clear either.
        func isInClearArea(_ frame: CGRect) -> Bool {
            guard isClearOfBars(frame) else { return false }
            guard let sidebarEdge else { return true }
            // Wholly in the sidebar's own column, or wholly past its glass edge; anything spanning the edge is covered.
            return frame.maxX <= sidebarEdge || frame.minX >= sidebarEdge + sidebarMargin + edgeEffect
        }

        /// The same for the bars alone, wherever the frame is beside the sidebar: nothing hides the text.
        func isClearOfBars(_ frame: CGRect) -> Bool {
            func spans(_ bar: CGRect) -> Bool { bar.minX <= frame.midX && bar.maxX >= frame.midX }
            let barTop = (navigationBars.filter(spans).map(\.maxY).max() ?? window.minY) + edgeEffect
            let top = max(barTop, pinnedBars.values.filter(spans).map(\.maxY).max() ?? window.minY)
            let bottom = tabBarTop.map { $0 - edgeEffect } ?? window.maxY - bottomEdge
            return frame.minY >= top && frame.maxY <= bottom
        }

        /// The page stands beside the iPad's sidebar, on its own or behind a sheet. There the audit reports "Potentially
        /// inaccessible text" that names no element: a false alarm wherever a page of several columns rests (#842's
        /// probes, runs 49810676681 and 49878108650), and behind a sheet the dimmed page is not meant to be reached.
        /// The pictures of run 52252008610 show nothing else on Today, the plan and the check-in. The iPhone, which has
        /// no sidebar, still reports it, and so does every issue that names its element.
        var isBesideSidebar: Bool { sidebarEdge != nil }

        /// The trailing edge of the shell's sidebar rows (`nav.*`), when the sidebar is on screen.
        var sidebarEdge: CGFloat? {
            tabBarTop == nil ? sidebarRows.map(\.maxX).max() : nil
        }
    }
}
