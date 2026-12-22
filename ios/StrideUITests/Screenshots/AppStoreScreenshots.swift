import ImageIO
import UIKit
import UniformTypeIdentifiers
import XCTest

/// The App Store screenshots (IOS-083): walks the demo season on a pinned day and saves one PNG per screen at the
/// size App Store Connect takes, in light mode and with no alpha channel. Only the iOS workflow's `screenshots` run
/// takes them (`gh workflow run ios.yml --ref <branch> -f screenshots=true`), on the 6.9" iPhone and the 13" iPad;
/// it sets `STRIDE_SCREENSHOTS_DIR`, and every other run skips this test. `scripts/ios-screenshots.mjs` then checks
/// the set and the workflow uploads it as the `ios-app-store-screenshots` artifact.
///
/// | File | Screen |
/// |---|---|
/// | `01-today` | Today |
/// | `02-plan-season` | Plan, a new plan made from the demo season (the week beside the day on iPad) |
/// | `03-adapted-week` | Plan, the adapted week after a head-cold check-in |
/// | `04-vdot` | Progress, the VDOT page and its chart |
/// | `05-run-route` | A demo run with its route card |
/// | `06-run-map-split` | iPad only: the full map beside the run's stats |
final class AppStoreScreenshots: XCTestCase {
    private static let timeout: TimeInterval = 90

    /// The pixel sizes App Store Connect takes, portrait (width × height): iPhone 6.9" and iPad 13".
    static let sizes: [UIUserInterfaceIdiom: CGSize] = [
        .phone: CGSize(width: 1320, height: 2868),
        .pad: CGSize(width: 2064, height: 2752),
    ]

    /// `STRIDE_SCREENSHOTS_DIR/<iphone or ipad>`, set up before each test.
    private var directory = URL(fileURLWithPath: NSTemporaryDirectory())

    /// XCTest calls it on the main thread, where the device and the simulator's appearance live.
    override func setUpWithError() throws {
        let path = ProcessInfo.processInfo.environment["STRIDE_SCREENSHOTS_DIR"] ?? ""
        try XCTSkipIf(path.isEmpty, "Only the iOS workflow's screenshots run takes the App Store screenshots")
        continueAfterFailure = false
        directory = try MainActor.assumeIsolated {
            let device = UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone"
            let folder = URL(fileURLWithPath: path).appendingPathComponent(device, isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            XCUIDevice.shared.appearance = .light
            XCUIDevice.shared.orientation = .portrait
            return folder
        }
    }

    @MainActor
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = [
            "-onboardingComplete", "YES",
            // Empty data hides the navigation an earlier test saved, so the shell starts fresh.
            "-navigation", "<data></data>",
            "-StrideDemo",
            "-StrideNow", "2026-12-10T12:00:00Z",
            // Offline, like every UI test: the route draws without MapKit tiles (MAP-021).
            "-StrideNoMapTiles",
        ]
        app.launch()
        return app
    }

    @MainActor
    func testTakeTheAppStoreScreenshots() throws {
        var app = launch()
        let isPad = UIDevice.current.userInterfaceIdiom == .pad

        select("Today", id: "today", in: app)
        XCTAssertTrue(element("today.form", in: app).waitForExistence(timeout: Self.timeout))
        try shoot("01-today")

        select("Plan", id: "plan", in: app)
        showForm(in: app)
        let create = element("plan.create", in: app)
        scroll(to: create, in: app)
        create.tap()
        XCTAssertTrue(element("plan.summary", in: app).waitForExistence(timeout: Self.timeout))
        // The demo keeps the plan: a fresh launch shows it from the top, with no pull to refresh on the way.
        app.terminate()
        app = launch()
        select("Plan", id: "plan", in: app)
        XCTAssertTrue(element("plan.summary", in: app).waitForExistence(timeout: Self.timeout))
        try shoot("02-plan-season")

        let checkIn = element("plan.checkIn", in: app)
        scroll(to: checkIn, in: app)
        settle()
        checkIn.tap()
        let headCold = element("plan.checkIn.ABOVE_NECK", in: app)
        XCTAssertTrue(headCold.waitForExistence(timeout: Self.timeout))
        headCold.tap()
        element("plan.checkIn.submit", in: app).tap()
        XCTAssertTrue(app.staticTexts["What changed and why"].firstMatch.waitForExistence(timeout: Self.timeout))
        try shoot("03-adapted-week")
        let close = element("plan.checkIn.close", in: app)
        scroll(to: close, in: app)
        close.tap()

        app.open(try XCTUnwrap(URL(string: "stride://progress/metric/vdot")))
        XCTAssertTrue(element("metric.vdot.range.3m", in: app).waitForExistence(timeout: Self.timeout))
        try shoot("04-vdot")

        try openRunWithRoute(in: app)
        try shoot("05-run-route")

        if isPad {
            let open = app.buttons["run.openMap"]
            scroll(to: open, in: app)
            open.tap()
            XCTAssertTrue(element("run.map.area", in: app).waitForExistence(timeout: Self.timeout))
            try shoot("06-run-map-split")
        }
    }

    // MARK: - Taking a screenshot

    /// Saves the screen as `<name>.png` with no alpha channel (`opaquePNG`), at the device's pixel size,
    /// which must be the one App Store Connect takes. Also attached to the result bundle.
    @MainActor
    private func shoot(_ name: String) throws {
        settle()
        let png = try Self.opaquePNG(XCUIScreen.main.screenshot().image)
        let pixels = try XCTUnwrap(UIImage(data: png)?.cgImage)
        XCTAssertTrue(
            [.none, .noneSkipLast, .noneSkipFirst].contains(pixels.alphaInfo), "\(name) still has an alpha channel")
        let expected = try XCTUnwrap(Self.sizes[UIDevice.current.userInterfaceIdiom])
        XCTAssertEqual(
            CGSize(width: pixels.width, height: pixels.height), expected,
            "\(name) is not at App Store Connect's size: run it on the iPhone 17 Pro Max or the iPad Pro 13-inch")
        try png.write(to: directory.appendingPathComponent("\(name).png"))
        let attachment = XCTAttachment(data: png, uniformTypeIdentifier: "public.png")
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// The screenshot as a PNG with no alpha channel: redrawn into an RGB context that skips alpha and written with
    /// ImageIO, which then stores RGB. (A `UIGraphicsImageRenderer` marked opaque still writes RGBA, run 50669776657.)
    private static func opaquePNG(_ image: UIImage) throws -> Data {
        let source = try XCTUnwrap(image.cgImage)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let context = try XCTUnwrap(
            CGContext(
                data: nil, width: source.width, height: source.height, bitsPerComponent: 8, bytesPerRow: 0,
                space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        context.draw(source, in: CGRect(x: 0, y: 0, width: source.width, height: source.height))
        let opaque = try XCTUnwrap(context.makeImage())
        let data = NSMutableData()
        let destination = try XCTUnwrap(
            CGImageDestinationCreateWithData(data, UTType.png.identifier as CFString, 1, nil))
        CGImageDestinationAddImage(destination, opaque, nil)
        XCTAssertTrue(CGImageDestinationFinalize(destination), "the PNG did not encode")
        return data as Data
    }

    /// Lets animations, the scroll indicator and the sidebar's selection finish before a screenshot.
    @MainActor
    private func settle() {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
    }

    // MARK: - Getting around

    @MainActor
    private func element(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// The tab on iPhone, the sidebar row on iPad.
    @MainActor
    private func select(_ label: String, id: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[label]
        if tab.waitForExistence(timeout: 5) {
            tab.tap()
        } else {
            let row = element("nav.\(id)", in: app)
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no tab or sidebar row for \(label)")
            row.tap()
        }
        XCTAssertTrue(element("screen.\(id)", in: app).waitForExistence(timeout: Self.timeout), "\(label) did not open")
    }

    /// The demo database keeps a plan between launches on the same day: delete it so the builder form shows.
    @MainActor
    private func showForm(in app: XCUIApplication) {
        let form = element("plan.kind", in: app)
        let content = element("plan.summary", in: app)
        let deadline = Date().addingTimeInterval(Self.timeout)
        while !form.exists && !content.exists && Date() < deadline {
            _ = form.waitForExistence(timeout: 1)
        }
        if content.exists {
            let delete = app.buttons["plan.delete"].firstMatch
            XCTAssertTrue(delete.waitForExistence(timeout: Self.timeout))
            delete.tap()
            let confirm = app.buttons["Delete"].firstMatch
            XCTAssertTrue(confirm.waitForExistence(timeout: Self.timeout))
            confirm.tap()
        }
        XCTAssertTrue(form.waitForExistence(timeout: Self.timeout))
    }

    /// Progress → Runs, then the first of the newest runs that has a route card, scrolled to it.
    @MainActor
    private func openRunWithRoute(in app: XCUIApplication) throws {
        app.open(try XCTUnwrap(URL(string: "stride://progress/runs")))
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'runs.row.'"))
        let route = element("run.route", in: app)
        for index in 0..<3 {
            let row = rows.element(boundBy: index)
            XCTAssertTrue(row.waitForExistence(timeout: Self.timeout), "no run row \(index)")
            row.tap()
            XCTAssertTrue(element("run.askCoach", in: app).waitForExistence(timeout: Self.timeout))
            scroll(to: route, in: app, swipes: 4)
            if route.exists {
                return
            }
            if UIDevice.current.userInterfaceIdiom != .pad {
                app.navigationBars.buttons.element(boundBy: 0).tap()
            }
        }
        XCTFail("none of the three newest demo runs has a route card")
    }

    /// Swipes up until `target` is on screen and hittable, at most `swipes` times.
    @MainActor
    private func scroll(to target: XCUIElement, in app: XCUIApplication, swipes: Int = 12) {
        var done = 0
        while !(target.exists && target.isHittable) && done < swipes {
            app.swipeUp()
            done += 1
        }
    }
}
