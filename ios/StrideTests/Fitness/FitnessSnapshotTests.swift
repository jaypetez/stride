import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the Fitness tab as the Progress hub (#1244) for the synced demo season: the hub on iPhone, and the
/// hub beside a metric page on iPad, light and dark and at the largest accessibility Dynamic Type size; metric pages
/// on iPhone; a picked day; the hub and a page while a check-in stops training; and an empty database.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Fitness snapshots", .serialized, .appCheckInsStayEmpty)
struct FitnessSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private static let phone = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 390, height: 2_000),
        traits: UITraitCollection(userInterfaceIdiom: .phone))
    private static let phoneTall = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 390, height: 9_000),
        traits: UITraitCollection(userInterfaceIdiom: .phone))
    private static let pad = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 1_024, height: 2_600), traits: UITraitCollection(userInterfaceIdiom: .pad))
    private static let padTall = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 1_024, height: 9_000), traits: UITraitCollection(userInterfaceIdiom: .pad))

    private static func assertView(
        _ view: some View,
        on config: ViewImageConfig,
        style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large,
        testName: String = #function
    ) {
        // Each configuration is compared on its own simulator only: text renders slightly differently on the
        // other host, and a baseline is recorded once.
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
        }
        let pad = config.traits.userInterfaceIdiom == .pad
        let root = NavigationStack { view }
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
            .environment(\.horizontalSizeClass, pad ? .regular : .compact)
            // The charts are drawn from the start.
            .environment(\.reduceMotionOverride, true)
        assertSnapshot(
            of: UIHostingController(rootView: root),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    private static func hub(imperial: Bool = false) throws -> FitnessScreen {
        FitnessScreen(
            model: try FitnessFixture.syncedModel(imperial: imperial), review: try ReviewFixture.hub(imperial: imperial)
        )
    }

    @Test("Hub, iPhone, light")
    func hubIPhoneLight() throws {
        Self.assertView(try Self.hub(), on: Self.phone, style: .light)
    }

    @Test("Hub, iPhone, dark")
    func hubIPhoneDark() throws {
        Self.assertView(try Self.hub(), on: Self.phone, style: .dark)
    }

    @Test("Hub, iPhone, largest accessibility text size, miles")
    func hubIPhoneAccessibility5() throws {
        Self.assertView(try Self.hub(imperial: true), on: Self.phoneTall, style: .light, size: .accessibility5)
    }

    @Test("Hub beside the Form page, iPad, light")
    func hubIPadLight() throws {
        Self.assertView(try Self.hub(), on: Self.pad, style: .light)
    }

    @Test("Hub beside the VDOT page, iPad, dark")
    func hubIPadDark() throws {
        let model = try FitnessFixture.syncedModel()
        model.selected = .vdot
        Self.assertView(FitnessScreen(model: model, review: try ReviewFixture.hub()), on: Self.pad, style: .dark)
    }

    @Test("Hub beside the Form page, iPad, largest accessibility text size")
    func hubIPadAccessibility5() throws {
        Self.assertView(try Self.hub(), on: Self.padTall, style: .dark, size: .accessibility5)
    }

    @Test("Form page, iPhone, light")
    func formPageIPhoneLight() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(MetricDetailScreen(model: model, id: .form), on: Self.phone, style: .light)
    }

    @Test("Form page with a day picked, iPhone, dark")
    func formPagePickedIPhoneDark() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(
            MetricDetailScreen(model: model, id: .form, scrubber: ChartScrubber(index: 40)), on: Self.phone,
            style: .dark)
    }

    @Test("Form page, iPhone, largest accessibility text size")
    func formPageIPhoneAccessibility5() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(
            MetricDetailScreen(model: model, id: .form), on: Self.phoneTall, style: .dark, size: .accessibility5)
    }

    @Test("The hero with a day picked, iPhone, light")
    func heroPickedIPhoneLight() throws {
        let model = try FitnessFixture.syncedModel()
        let hero = FloodlitPage {
            FitnessHero(model: model, action: .push, scrubber: ChartScrubber(index: 40))
        }
        Self.assertView(hero, on: .iPhone13Pro, style: .light)
    }

    @Test("Hub while a check-in stops training, iPhone, light")
    func hubIPhoneStopped() throws {
        let model = try FitnessFixture.syncedModel(checkIn: .cardiac)
        let review = try ReviewFixture.hub(checkIn: .cardiac)
        Self.assertView(FitnessScreen(model: model, review: review), on: Self.phone, style: .light)
    }

    @Test("Training paces while a check-in stops training, iPhone, dark")
    func pacesPageIPhoneStopped() throws {
        let model = try FitnessFixture.syncedModel(checkIn: .cardiac)
        Self.assertView(MetricDetailScreen(model: model, id: .trainingPaces), on: .iPhone13Pro, style: .dark)
    }

    @Test("Weekly volume page, bars, iPhone, light")
    func volumePageIPhoneLight() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(MetricDetailScreen(model: model, id: .weeklyVolume), on: Self.phone, style: .light)
    }

    @Test("Weeks on plan page, iPhone, light")
    func weeksPageIPhoneLight() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(MetricDetailScreen(model: model, id: .streak), on: Self.phone, style: .light)
    }

    @Test("Weeks on plan page, iPhone, largest accessibility text size")
    func weeksPageIPhoneAccessibility5() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(
            MetricDetailScreen(model: model, id: .streak), on: Self.phoneTall, style: .dark, size: .accessibility5)
    }

    @Test("Hub beside the weeks on plan, iPad, dark")
    func weeksPageIPadDark() throws {
        let model = try FitnessFixture.syncedModel()
        model.selected = .streak
        Self.assertView(FitnessScreen(model: model, review: try ReviewFixture.hub()), on: Self.pad, style: .dark)
    }

    @Test("Weeks on plan page without a plan, iPhone, light")
    func weeksPageIPhoneNoPlan() throws {
        let model = ProgressModel(source: FitnessFixture.source(nil))
        model.loadNow()
        Self.assertView(MetricDetailScreen(model: model, id: .streak), on: .iPhone13Pro, style: .light)
    }

    @Test("Easy running page, iPhone, dark")
    func intensityPageIPhoneDark() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(MetricDetailScreen(model: model, id: .intensity), on: Self.phone, style: .dark)
    }

    @Test("HRV page over 4 weeks, iPhone, dark")
    func hrvPageIPhoneDark() throws {
        let model = try FitnessFixture.syncedModel()
        model.select(.fourWeeks, for: .hrv)
        Self.assertView(MetricDetailScreen(model: model, id: .hrv), on: Self.phone, style: .dark)
    }

    @Test("Race estimate page, iPhone, largest accessibility text size")
    func racePageIPhoneAccessibility5() throws {
        let model = try FitnessFixture.syncedModel()
        Self.assertView(
            MetricDetailScreen(model: model, id: .racePrediction), on: Self.phoneTall, style: .light,
            size: .accessibility5)
    }

    @Test("Hub of an empty database, iPhone")
    func hubIPhoneEmpty() {
        let model = ProgressModel(source: FitnessFixture.source(nil))
        model.loadNow()
        let review = HubReviews.loader(FitnessFixture.source(nil))
        review.loadNow()
        Self.assertView(FitnessScreen(model: model, review: review), on: Self.phone, style: .light)
    }

    @Test("HRV page of an empty database, iPhone")
    func hrvPageIPhoneEmpty() {
        let model = ProgressModel(source: FitnessFixture.source(nil))
        model.loadNow()
        Self.assertView(MetricDetailScreen(model: model, id: .hrv), on: .iPhone13Pro, style: .light)
    }
}
