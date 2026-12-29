import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of You and its pages (IOS-134): on iPhone in light, dark and at the largest accessibility text size, on
/// iPad in light and dark, and the iPad's first page with a page beside it. The state is fixed.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand. The iPhone's are compared on the iPhone simulator and the iPad's on the
/// iPad: each draws text a little differently.
@MainActor
@Suite("You snapshots", .serialized, .appCheckInsStayEmpty)
struct YouSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    /// How a picture is taken.
    private struct Look {
        let style: UIUserInterfaceStyle
        var text = DynamicTypeSize.large
        var name: String

        static let dark = Look(style: .dark, name: "dark")
        static let light = Look(style: .light, name: "light")
        static let largest = Look(style: .light, text: .accessibility5, name: "accessibility5")
    }

    // MARK: - States

    /// A runner with Garmin connected, a plan's race ahead and the morning report on.
    private static var state: YouState {
        var profile = RunnerProfile()
        profile.name = "Ada"
        profile.birthYear = 1990
        profile.maxHr = 190
        return YouState(
            profile: profile, units: .metric, routeTrimMetres: 0, syncWindowDays: 180, garminConnected: true,
            demoOn: false, coachOn: true, version: "0.3.0",
            goal: GoalRace(
                raceDate: "2027-03-14", daysToGo: 94, distance: "half", goalTimeText: "1:45:00", weekNumber: 3,
                weekCount: 16, fromPlan: true), morningReportOn: true)
    }

    private static func data(_ change: (inout YouState) -> Void = { _ in }, message: String? = nil) -> YouPageData {
        var state = Self.state
        change(&state)
        // 10 December 2026, 06:31 UTC.
        let sync = YouSyncInfo(
            progress: .succeeded(atEpochSec: 1_796_884_260, newActivities: 2),
            lastSync: Date(timeIntervalSince1970: 1_796_884_260))
        return YouPageData(
            state: state, message: message, sync: sync, locale: Locale(identifier: "en_GB"), zone: .gmt)
    }

    /// Before anything is set up.
    nonisolated private static func empty(_ state: inout YouState) {
        state = YouState(
            profile: RunnerProfile(), units: .metric, routeTrimMetres: 0, syncWindowDays: 180, garminConnected: false,
            demoOn: false, coachOn: false, version: "0.3.0")
    }

    // MARK: - Drawing

    private static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    private static func assertPicture(_ content: some View, size: CGSize, look: Look, name: String, testName: String) {
        let idiom = UIDevice.current.userInterfaceIdiom
        let sizeClass: UserInterfaceSizeClass = isPad ? .regular : .compact
        let traits = UITraitCollection { traits in
            traits.userInterfaceIdiom = idiom
            traits.userInterfaceStyle = look.style
            traits.preferredContentSizeCategory = UIContentSizeCategory(look.text)
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(sizeClass)
        }
        let config = ViewImageConfig(safeArea: .zero, size: size, traits: UITraitCollection(userInterfaceIdiom: idiom))
        let view = content.environment(\.colorScheme, look.style == .dark ? .dark : .light)
            .environment(\.horizontalSizeClass, sizeClass)
            .environment(\.dynamicTypeSize, look.text)
            .environment(\.reduceMotionOverride, true)
            .ignoresSafeArea()
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            named: "\(name)-\(isPad ? "iPad" : "iPhone")-\(look.name)",
            testName: testName)
    }

    /// Room for the navigation bar, which keeps its place above a page while hidden. More than it needs: the end of the
    /// page has to be in the picture.
    private static let barHeight: CGFloat = 120

    /// How high the page is when nothing scrolls: a scroll view's ideal height is its content's.
    private static func height(_ page: some View, width: CGFloat, look: Look) -> CGFloat {
        let whole = page.fixedSize(horizontal: false, vertical: true)
            .environment(\.horizontalSizeClass, isPad ? .regular : .compact)
            .environment(\.dynamicTypeSize, look.text)
            .ignoresSafeArea()
        let size = UIHostingController(rootView: whole)
            .sizeThatFits(in: CGSize(width: width, height: .greatestFiniteMagnitude))
        return min(max(size.height.rounded(.up), 200), 8_000)
    }

    /// The page in this device's looks, as high as it needs to be, or `height` high.
    private static func assertPage(
        _ page: some View, _ name: String, height: CGFloat? = nil, largest: Bool = false, testName: String = #function
    ) {
        let width: CGFloat = isPad ? 678 : 390
        // A navigation stack, so the links are drawn as in the app; its bar is the system's.
        let screen = NavigationStack { page.toolbar(.hidden, for: .navigationBar) }
        for look in [Look.light, .dark] + (largest && !isPad ? [Look.largest] : []) {
            let size = CGSize(width: width, height: height ?? Self.height(page, width: width, look: look) + barHeight)
            assertPicture(screen, size: size, look: look, name: name, testName: testName)
        }
    }

    // MARK: - The first page

    @Test("The first page: a race ahead, no race yet, and a key that expires soon")
    func hub() {
        Self.assertPage(YouHub(data: Self.data()), "race", largest: true)
        Self.assertPage(YouHub(data: Self.data(Self.empty)), "empty")
        Self.assertPage(YouHub(data: Self.data { $0.attention = .keyExpiring }), "expiring")
    }

    /// As Android's `you_race_held`: the race and its date, and no countdown.
    @Test("The first page while a check-in rules the race out or training is stopped")
    func hubHeld() {
        let held = Self.data { $0.goal = GoalRace(raceDate: "2027-03-14", daysToGo: nil, distance: "half") }
        Self.assertPage(YouHub(data: held), "held", largest: true)
    }

    @Test("The first page with a page beside it, full screen on iPad")
    func split() {
        guard Self.isPad else { return }
        for look in [Look.light, .dark] {
            let split = YouSplit(data: Self.data(), width: 1_000, selected: .constant(.connections))
            Self.assertPicture(
                NavigationStack { split.toolbar(.hidden, for: .navigationBar) },
                size: CGSize(width: 1_000, height: 1_100), look: look, name: "split", testName: "split")
        }
    }

    @Test("After deleting everything: open Stride again, or it is not finished yet")
    func restart() {
        Self.assertPage(YouRestartScreen(reason: .deleted), "restart", largest: true)
        Self.assertPage(YouRestartScreen(reason: .unfinished), "unfinished", largest: true)
    }

    // MARK: - Its pages

    @Test("Connections: Garmin on, nothing connected, and the demo")
    func connections() {
        func page(_ data: YouPageData) -> some View { YouPageContent(route: .connections, data: data) }
        Self.assertPage(page(Self.data()), "garmin", largest: true)
        Self.assertPage(page(Self.data(Self.empty)), "none")
        Self.assertPage(page(Self.data({ $0.demoOn = true }, message: YouText.demoLoaded)), "demo")
        let health = YouPageContent(route: .connectHealth, data: Self.data { $0.healthOn = true })
        Self.assertPage(health, "health", largest: true)
    }

    @Test("Units and appearance")
    func appearance() {
        let page = YouPageContent(route: .appearance, data: Self.data { $0.theme = .dark })
        Self.assertPage(page, "appearance", largest: true)
    }

    @Test("Notifications: on, and refused in Settings")
    func notifications() {
        let page = YouPageContent(route: .notifications, data: Self.data())
        Self.assertPage(page, "on", largest: true)
        let denied = Self.data {
            $0.morningReportOn = false
            $0.notificationsDenied = true
        }
        Self.assertPage(YouPageContent(route: .notifications, data: denied), "denied")
    }

    @Test("Data and privacy")
    func dataPrivacy() {
        let page = YouPageContent(route: .dataPrivacy, data: Self.data(message: YouText.notDeleted))
        Self.assertPage(page, "data", largest: true)
        let demo = YouPageContent(route: .dataPrivacy, data: Self.data { $0.demoOn = true })
        Self.assertPage(demo, "demo")
    }

    @Test("About and licences")
    func about() {
        let page = YouPageContent(route: .about, data: Self.data())
        Self.assertPage(page, "about", largest: true)
        Self.assertPage(YouLicencesScreen(), "licences", height: 900)
    }

    @Test("The goal race, with and without a plan, and the profile form with an error")
    func forms() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let goal = YouProfileModel(services: harness.services)
        goal.load()
        Self.assertPage(YouGoalForm(model: goal, planHasRace: false) {}, "goal", largest: true)
        goal.selectRace("half")
        goal.form.raceDate = "2027-03-14"
        Self.assertPage(YouGoalForm(model: goal, planHasRace: true) {}, "goal-plan")

        let profile = YouProfileModel(services: harness.services)
        profile.load()
        profile.form.name = "Ada"
        _ = profile.save()
        Self.assertPage(YouProfileForm(model: profile) {}, "profile", largest: true)
    }
}
