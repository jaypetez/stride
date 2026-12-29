import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the first start (IOS-135): every step on iPhone in light, dark and at the largest accessibility text
/// size, and on iPad in light and dark, as high as the page is. Each page is a fixed state on a pinned day.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand. The iPhone's are compared on the iPhone simulator and the iPad's on the
/// iPad: each draws text a little differently.
@MainActor
@Suite("Onboarding snapshots", .serialized, .appCheckInsStayEmpty)
struct OnboardingSnapshotTests {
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

    /// What the runner filled in, as a first start that was cut off would hand it over.
    private static func draft(
        _ step: OnboardingStep, source: OnboardingSource = .garmin, yes: Set<Int> = []
    ) -> OnboardingDraft {
        var profile = ProfileEntry()
        profile.name = "Ada"
        profile.birthYear = "1990"
        profile.sex = .female
        profile.raceDistance = "half"
        profile.raceDate = "2027-03-14"
        return OnboardingDraft(
            step: step, source: source, profile: profile, parqAnswers: (0..<7).map { yes.contains($0) },
            disclaimerAccepted: true)
    }

    /// The model going on from `draft`, on 10 December 2026.
    private static func model(_ draft: OnboardingDraft) throws -> OnboardingModel {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.services.you.drafts.save(draft)
        harness.relaunch()
        return harness.model
    }

    private static func page(
        _ model: OnboardingModel, _ state: OnboardingImport = .notConnected
    ) -> some View {
        OnboardingStepPage(step: model.step, model: model) {
            OnboardingFinish(model: model, state: state, locale: Locale(identifier: "en_GB"))
        }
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

    // MARK: - The steps

    @Test("Welcome")
    func welcome() {
        Self.assertPage(OnboardingWelcome {}, "welcome", largest: true)
    }

    @Test("About you: as it opens, with everything wrong, and with the heart rates")
    func profile() throws {
        Self.assertPage(Self.page(try Self.model(OnboardingDraft(step: .profile))), "empty", largest: true)
        let wrong = try Self.model(OnboardingDraft(step: .profile))
        wrong.next(from: .profile)
        Self.assertPage(Self.page(wrong), "errors")
        var draft = Self.draft(.profile)
        draft.profile.maxHr = "190"
        Self.assertPage(Self.page(try Self.model(draft)), "heartRates", largest: true)
    }

    @Test("Health check: open, and with a yes")
    func healthCheck() throws {
        var open = Self.draft(.parq)
        open.parqAnswers = [false, false, nil, nil, nil, nil, nil]
        Self.assertPage(Self.page(try Self.model(open)), "open")
        Self.assertPage(Self.page(try Self.model(Self.draft(.parq, yes: [1]))), "flagged", largest: true)
    }

    @Test("Before you start")
    func disclaimer() throws {
        var draft = Self.draft(.disclaimer)
        Self.assertPage(Self.page(try Self.model(draft)), "accepted", largest: true)
        draft.disclaimerAccepted = false
        Self.assertPage(Self.page(try Self.model(draft)), "open")
    }

    @Test("The source")
    func source() throws {
        Self.assertPage(Self.page(try Self.model(Self.draft(.source, source: .appleHealth))), "source", largest: true)
    }

    @Test("The goal: a race, one without its day, and none")
    func goal() throws {
        Self.assertPage(Self.page(try Self.model(Self.draft(.goal))), "race", largest: true)
        var noDay = Self.draft(.goal)
        noDay.profile.raceDate = nil
        let asks = try Self.model(noDay)
        asks.next(from: .goal)
        Self.assertPage(Self.page(asks), "noDay", largest: true)
        var none = Self.draft(.goal)
        none.profile.raceDistance = nil
        none.profile.raceDate = nil
        Self.assertPage(Self.page(try Self.model(none)), "none")
    }

    @Test("The calendar for the race day")
    func raceDaySheet() throws {
        let today = try #require(YouDays.date("2026-12-10"))
        Self.assertPage(YouRaceDaySheet(today: today) { _ in }, "calendar", height: 700)
    }

    // MARK: - The last step

    @Test("The last step before anything is connected", arguments: OnboardingSource.allCases)
    func connect(source: OnboardingSource) throws {
        let model = try Self.model(Self.draft(.finish, source: source))
        Self.assertPage(Self.page(model), source.rawValue, largest: source == .appleHealth)
    }

    @Test("The last step with a health question answered yes")
    func finishFlagged() throws {
        let model = try Self.model(Self.draft(.finish, source: .later, yes: [1, 4]))
        Self.assertPage(Self.page(model), "flagged", largest: true)
    }

    @Test("The import: waiting, under way, stopped, and what it found")
    func importing() throws {
        let model = try Self.model(Self.draft(.finish))
        let found = ImportedRuns(runs: 103, since: "2026-06-09", longest: "20.5", distanceUnit: "km", races: 2)
        let running = OnboardingImport.running(
            label: SyncPhase.details.label, share: .init(done: 24, total: 96), runs: 24)
        Self.assertPage(Self.page(model, .starting), "starting")
        Self.assertPage(Self.page(model, running), "running", largest: true)
        Self.assertPage(
            Self.page(model, .failed(message: SyncFailure.offline.message, reconnect: false)), "failed", largest: true)
        Self.assertPage(Self.page(model, .done(found)), "found", largest: true)
        Self.assertPage(Self.page(model, .done(ImportedRuns())), "nothing")
    }
}
