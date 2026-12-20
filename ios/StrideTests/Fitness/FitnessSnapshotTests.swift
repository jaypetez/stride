import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the Fitness tab as the Progress hub (NAV-031) for the synced demo season: the hub on iPhone, and the
/// hub beside the Form page on iPad, light and dark and at the largest accessibility Dynamic Type size; metric pages
/// on iPhone; and the hub of an empty database, every tile showing its empty reason.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Fitness snapshots", .serialized)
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
        assertSnapshot(
            of: UIHostingController(rootView: root),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    private static func hub(imperial: Bool = false) throws -> FitnessScreen {
        FitnessScreen(model: try FitnessFixture.syncedModel(imperial: imperial))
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
        Self.assertView(FitnessScreen(model: model), on: Self.pad, style: .dark)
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
        Self.assertView(FitnessScreen(model: model), on: Self.phone, style: .light)
    }

    @Test("HRV page of an empty database, iPhone")
    func hrvPageIPhoneEmpty() {
        let model = ProgressModel(source: FitnessFixture.source(nil))
        model.loadNow()
        Self.assertView(MetricDetailScreen(model: model, id: .hrv), on: .iPhone13Pro, style: .light)
    }
}
