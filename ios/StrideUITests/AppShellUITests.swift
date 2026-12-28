import XCTest

/// The app shell (IOS-023, NAV-032) on the simulator the scheme runs on: four tabs on the iPhone, the
/// sidebar on a full-screen iPad. Onboarding is set with a launch argument (the `UserDefaults` argument
/// domain), so the tests need no hooks in the app.
///
/// Each window restores its last screen, so no test assumes where the app opens: each one
/// selects what it checks first.
final class AppShellUITests: XCTestCase {
    private static let timeout: TimeInterval = 30

    /// Launches the app. `savedNavigation` is the `NavigationStore` record to start from (JSON), empty for a fresh
    /// shell: empty data in the argument domain hides the navigation an earlier test saved.
    @MainActor
    private func launch(onboardingComplete: Bool = true, savedNavigation: String = "") -> XCUIApplication {
        let app = XCUIApplication()
        let data = Data(savedNavigation.utf8).base64EncodedString()
        let navigation = ["-\(Self.navigationKey)", "<data>\(data)</data>"]
        app.launchArguments = Self.arguments(onboardingComplete: onboardingComplete) + navigation
        app.launch()
        return app
    }

    /// `NavigationStore.key`; the UI test target cannot import the app.
    private static let navigationKey = "navigation"

    /// Demo mode is off whatever an earlier suite saved (`DemoPreferences`' key): the shell is tested on the real
    /// store, which is empty, so no test depends on the suites before it (#975). A first start opens at its first page.
    private static func arguments(onboardingComplete: Bool) -> [String] {
        ["-onboardingComplete", onboardingComplete ? "YES" : "NO", "-demoMode", "NO", "-StrideFreshStart"]
    }

    @MainActor
    private func screen(_ name: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)["screen.\(name)"].firstMatch
    }

    /// Taps a segment of the Progress switch (`progress.segment.<view>`) and waits for its screen. A tap right
    /// after the hub appears can be lost on a slow simulator (run 50640516168: Runs never opened), so it taps once
    /// more if the screen has not opened.
    @MainActor
    private func openView(_ view: String, screen id: String, in app: XCUIApplication) {
        let segment = app.buttons["progress.segment.\(view)"].firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: Self.timeout), "no \(view) segment")
        segment.tap()
        if !screen(id, in: app).waitForExistence(timeout: 10) {
            segment.tap()
        }
        XCTAssertTrue(screen(id, in: app).waitForExistence(timeout: Self.timeout), "\(view) did not open")
        XCTAssertTrue(segment.isSelected, "\(view) is not announced as selected")
    }

    @MainActor
    func testFourDestinationsOpenTheirScreens() {
        let app = launch()
        // Label and identifier: each destination's screen is `screen.<id>`.
        let destinations = [
            ("Today", "today"),
            ("Plan", "plan"),
            ("Progress", "progress"),
            ("You", "you"),
        ]
        for (label, id) in destinations {
            app.openDestination(label, id: id)
        }
        // The five-tab app's Runs and Fitness tabs are gone.
        XCTAssertFalse(app.tabBars.buttons["Runs"].exists)
        XCTAssertFalse(app.tabBars.buttons["Fitness"].exists)
        XCTAssertFalse(app.descendants(matching: .any)["nav.runs"].exists)
        XCTAssertFalse(app.descendants(matching: .any)["nav.fitness"].exists)
    }

    /// The tab map (docs/design/progress.md §5): Progress's switch shows the former Fitness, Runs and Races & records
    /// screens, and You has the methods page.
    @MainActor
    func testEveryFormerScreenIsReachable() {
        let app = launch()
        app.openDestination("Progress", id: "progress")
        XCTAssertTrue(screen("fitness", in: app).waitForExistence(timeout: Self.timeout), "Progress opens on Overview")
        openView("runs", screen: "runs", in: app)
        openView("records", screen: "races", in: app)
        openView("overview", screen: "fitness", in: app)

        app.openDestination("You", id: "you")
        let methods = app.descendants(matching: .any)["you.methods"].firstMatch
        for _ in 0..<8 where !methods.isHittable {
            app.swipeUp()
        }
        methods.tap()
        XCTAssertTrue(screen("methods", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testProgressKeepsItsViewAcrossTabs() {
        let app = launch()
        app.openDestination("Progress", id: "progress")
        openView("records", screen: "races", in: app)
        app.openDestination("Plan", id: "plan")
        app.openDestination("Progress", id: "progress")
        XCTAssertTrue(screen("races", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.buttons["progress.segment.records"].firstMatch.isSelected)
    }

    @MainActor
    func testShellSurvivesRotation() {
        let app = launch()
        app.openDestination("Progress", id: "progress")
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(screen("progress", in: app).waitForExistence(timeout: Self.timeout))
        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(screen("progress", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testDeepLinkOpensTheMatchingScreen() throws {
        let link = try XCTUnwrap(URL(string: "stride://plan/day/2026-12-14"))
        let app = launch()
        app.openDestination("Progress", id: "progress")
        app.open(link)
        // The day's session, with a way to the plan when that day has none (IOS-122).
        let page = app.descendants(matching: .any)["session.page"].firstMatch
        XCTAssertTrue(page.waitForExistence(timeout: Self.timeout))
        XCTAssertFalse(screen("planDay", in: app).exists)
    }

    @MainActor
    func testOldDeepLinksOpenTheirNewPlaces() throws {
        let app = launch()
        app.openDestination("Plan", id: "plan")
        app.open(try XCTUnwrap(URL(string: "stride://runs/races")))
        XCTAssertTrue(screen("races", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(screen("progress", in: app).exists)
        app.open(try XCTUnwrap(URL(string: "stride://runs")))
        XCTAssertTrue(screen("runs", in: app).waitForExistence(timeout: Self.timeout))
        app.open(try XCTUnwrap(URL(string: "stride://fitness")))
        XCTAssertTrue(screen("fitness", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testUnknownDeepLinkOpensToday() throws {
        let link = try XCTUnwrap(URL(string: "stride://nowhere/at/all"))
        let app = launch()
        app.openDestination("Progress", id: "progress")
        app.open(link)
        XCTAssertTrue(screen("today", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// A window saved by the five-tab app on its Runs tab, with Races & records pushed, opens on Progress's Records
    /// view (a new window falls back to the last saved navigation).
    @MainActor
    func testRestoresAnOldRunsTabAsProgress() {
        let old = #"{"paths":{"runs":[{"races":{}}]},"selected":"runs"}"#
        let app = launch(savedNavigation: #"{"last":"# + old + #","revision":1,"windows":{}}"#)
        XCTAssertTrue(screen("progress", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(screen("races", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testRestoresAnOldFitnessTabAsProgress() {
        let old = #"{"paths":{},"selected":"fitness"}"#
        let app = launch(savedNavigation: #"{"last":"# + old + #","revision":1,"windows":{}}"#)
        XCTAssertTrue(screen("progress", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(screen("fitness", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testRestoresTheScreenAfterRelaunch() {
        let app = launch()
        app.openDestination("Plan", id: "plan")
        // The selection is written to `NavigationStore` as it changes, so the app can be killed on screen. Sending it
        // to the background first only added a wait for "suspended", which it never reached, and once the simulator
        // then failed to terminate it (run 49737791602).
        app.terminate()
        // Relaunch without the empty-navigation argument, so the app reads what it saved.
        app.launchArguments = Self.arguments(onboardingComplete: true)
        app.launch()
        XCTAssertTrue(screen("plan", in: app).waitForExistence(timeout: Self.timeout))
    }

    @MainActor
    func testOnboardingComesBeforeTheShell() {
        let app = launch(onboardingComplete: false)
        XCTAssertTrue(screen("onboarding", in: app).waitForExistence(timeout: Self.timeout))
        XCTAssertTrue(app.buttons["onboarding.next"].exists)
        XCTAssertFalse(app.tabBars.firstMatch.exists)
        XCTAssertFalse(app.descendants(matching: .any)["nav.today"].exists)
    }

    @MainActor
    func testShellPassesTheAccessibilityAudit() throws {
        let app = launch()
        app.openDestination("Today", id: "today")
        XCTAssertTrue(app.descendants(matching: .any)["today.ready"].firstMatch.waitForExistence(timeout: Self.timeout))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
        let layout = try AuditRules.Layout.read(app)
        // The contrast first and alone: the checks that resize the text move the page, and then the pixels are not
        // those of the text the audit named.
        var measured: [String: CGRect] = [:]
        try app.performAccessibilityAudit(for: .contrast) { issue in
            guard let element = issue.element else { return true }
            let frame = element.frame
            if Self.isInSidebarRow(frame, layout) {
                measured[element.label] = frame
            } else if let finding = layout.finding(for: issue) {
                if let unmoved = finding.unmovedFrame {
                    measured[element.label] = unmoved
                } else {
                    XCTFail(finding.failure)
                }
            }
            return true
        }
        try checkContrast(of: measured, in: app)
        try app.performAccessibilityAudit(for: .all.subtracting(.contrast)) { Self.handle($0, layout) }
    }

    /// Measures the labels whose contrast the audit reported: on the sidebar, and on the page, where it named the dark
    /// text of Today's sync card on its pale ground (run 52252008610). The report comes and goes from run to run with
    /// identical code: the sidebar's glass takes a tint from the detail column behind it, and the audit flagged
    /// "Fitness" while the recording showed it at 17:1. So the pixels decide, and a faint label still fails.
    @MainActor
    private func checkContrast(of labels: [String: CGRect], in app: XCUIApplication) throws {
        guard !labels.isEmpty else { return }
        let shot = app.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = "measured contrast"
        attachment.lifetime = .keepAlways
        add(attachment)
        let width = app.windows.firstMatch.frame.width
        for (label, frame) in labels {
            let ratio = try XCTUnwrap(PixelContrast.ratio(in: shot.image, at: frame, windowWidth: width))
            print("Measured contrast: '\(label)' measures \(ratio)")
            XCTAssertGreaterThanOrEqual(ratio, PixelContrast.minimum, "Contrast of '\(label)' at \(frame)")
        }
    }

    /// The navigation bar's title is drawn by the system over its glass, so its
    /// contrast and clipping are Apple's. The iPad sidebar rows are system list rows
    /// in the system font: their "Text clipped" report comes and goes from run to run
    /// with identical code while the label is visibly whole, so only that check is
    /// skipped for them (their contrast is measured, see `checkContrast`). A contrast issue the audit
    /// cannot attribute to an element is measured against the sidebar's glass, which
    /// refracts the detail column behind it (Today's cards and its cyan button), as
    /// `AuditRules` says, so it is skipped. Every other issue fails, naming the element.
    @MainActor
    private static func handle(_ issue: XCUIAccessibilityAuditIssue, _ layout: AuditRules.Layout) -> Bool {
        guard let element = issue.element else { return issue.auditType == .contrast }
        let frame = element.frame
        if layout.titles.contains(frame) { return true }
        if issue.auditType == .textClipped, isInSidebarRow(frame, layout) { return true }
        XCTFail("\(issue.compactDescription): '\(element.label)' type \(element.elementType.rawValue) at \(frame)")
        return true
    }

    @MainActor
    private static func isInSidebarRow(_ frame: CGRect, _ layout: AuditRules.Layout) -> Bool {
        layout.sidebarRows.contains { $0.contains(frame) }
    }

    @MainActor
    func testOnboardingPassesTheAccessibilityAudit() throws {
        let app = launch(onboardingComplete: false)
        XCTAssertTrue(screen("onboarding", in: app).waitForExistence(timeout: Self.timeout))
        try app.performAccessibilityAudit()
    }
}
