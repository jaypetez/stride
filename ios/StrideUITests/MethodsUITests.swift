import UIKit
import XCTest

/// The methods page (IOS-048) on the simulator the scheme runs on, in demo mode on a pinned day: a deep link and the
/// plan's "Why this pace?" link open the bundled page scrolled to their section, and the page passes the
/// accessibility audit on the iPhone and the iPad.
final class MethodsUITests: XCTestCase {
    private static let timeout: TimeInterval = 60

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
        ]
        app.launch()
        return app
    }

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// Waits out a scroll's coast or a push's animation before the screen is measured or audited.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    /// Opens the page through `stride://plan/methods/<anchor>` and waits for the section.
    @MainActor
    private func openMethods(at anchor: String, in app: XCUIApplication) throws -> XCUIElement {
        let link = try XCTUnwrap(URL(string: "stride://plan/methods/\(anchor)"))
        app.open(link)
        XCTAssertTrue(element("screen.methods", in: app).waitForExistence(timeout: Self.timeout))
        let section = element("methods.section.\(anchor)", in: app)
        XCTAssertTrue(section.waitForExistence(timeout: Self.timeout), "#\(anchor) is on the page")
        settle()
        return section
    }

    @MainActor
    private func openPlan(in app: XCUIApplication) {
        let tab = app.tabBars.buttons["Plan"]
        if tab.exists {
            tab.tap()
        } else {
            let row = element("nav.plan", in: app)
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no tab or sidebar row for Plan")
            row.tap()
        }
        XCTAssertTrue(element("screen.plan", in: app).waitForExistence(timeout: Self.timeout))
    }

    /// Shows the saved plan, making one from the form when there is none yet.
    @MainActor
    private func showPlan(in app: XCUIApplication) {
        openPlan(in: app)
        let form = element("plan.kind", in: app)
        let content = element("plan.summary", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if form.exists {
            let create = element("plan.create", in: app)
            scrollTo(create, in: app)
            create.tap()
        }
        XCTAssertTrue(content.waitForExistence(timeout: Self.timeout))
    }

    /// Swipes up until `target` can be tapped. On iPad's split (IOS-060) the window's centre is over the week agenda,
    /// so the swipes go to the detail pane, which holds the pace ladder.
    @MainActor
    private func scrollTo(_ target: XCUIElement, in app: XCUIApplication) {
        let detail = element("plan.detail", in: app)
        let page = detail.exists ? detail : app
        var swipes = 0
        while !(target.exists && target.isHittable) && swipes < 12 {
            page.swipeUp()
            swipes += 1
        }
        settle()
    }

    @MainActor
    func testDeepLinkOpensThePageAtItsSection() throws {
        // quarantine: https://github.com/jaypetez/stride/issues/944 until 2026-12-31
        if UIDevice.current.userInterfaceIdiom == .pad { throw XCTSkip("Flaky on the CI iPad simulator (#944)") }
        let app = launch()
        for anchor in ["caps", "season", "vdot"] {
            let section = try openMethods(at: anchor, in: app)
            XCTAssertTrue(section.isHittable, "the page scrolled to #\(anchor)")
        }
    }

    @MainActor
    func testWhyThisPaceOpensTheTrainingPaces() {
        let app = launch()
        showPlan(in: app)
        let why = element("methods.link.paces", in: app)
        scrollTo(why, in: app)
        XCTAssertTrue(why.isHittable, "the pace ladder has a Why this pace? link")
        why.tap()
        XCTAssertTrue(element("screen.methods", in: app).waitForExistence(timeout: Self.timeout))
        let section = element("methods.section.paces", in: app)
        XCTAssertTrue(section.waitForExistence(timeout: Self.timeout))
        settle()
        XCTAssertTrue(section.isHittable, "the page scrolled to #paces")
    }

    @MainActor
    func testMethodsPassesTheAccessibilityAudit() throws {
        let app = launch()
        _ = try openMethods(at: "paces", in: app)
        auditEachType(app)
    }

    /// Runs each audit type on its own: the page is long text, and every check at once did not finish in time
    /// ("Audit failed to complete in time"). One that still cannot finish is named and the others still run.
    /// The Dynamic Type and clipped-text checks re-lay out every paragraph of the whole document and never finish
    /// in time even alone; `MethodsSnapshotTests` covers both at the largest accessibility size on iPhone and iPad.
    @MainActor
    private func auditEachType(_ app: XCUIApplication) {
        let types: [(name: String, type: XCUIAccessibilityAuditType)] = [
            ("contrast", .contrast),
            ("element detection", .elementDetection),
            ("hit region", .hitRegion),
            ("element description", .sufficientElementDescription),
            ("trait", .trait),
        ]
        for check in types {
            do {
                try AuditRules.audit(app, for: check.type)
            } catch {
                XCTFail("The \(check.name) audit did not complete: \(error.localizedDescription)")
            }
        }
    }
}
