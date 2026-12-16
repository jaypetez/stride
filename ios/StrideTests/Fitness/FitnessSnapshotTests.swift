import SnapshotTesting
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Fitness (IOS-044) for the synced demo season: iPhone and iPad, light and dark, and the largest
/// accessibility Dynamic Type size, each tall enough to show every card; plus the empty state.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Fitness snapshots", .serialized)
struct FitnessSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private static let phone = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 390, height: 4_400), traits: UITraitCollection(userInterfaceIdiom: .phone))
    private static let phoneTall = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 390, height: 12_000),
        traits: UITraitCollection(userInterfaceIdiom: .phone))
    private static let pad = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 1_024, height: 3_900), traits: UITraitCollection(userInterfaceIdiom: .pad))
    private static let padTall = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 1_024, height: 9_500), traits: UITraitCollection(userInterfaceIdiom: .pad))

    private static func assertFitness(
        _ model: FitnessModel,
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
        let view = NavigationStack { FitnessScreen(model: model) }
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    @Test("iPhone, light")
    func iPhoneLight() throws {
        Self.assertFitness(try FitnessFixture.syncedModel(), on: Self.phone, style: .light)
    }

    @Test("iPhone, dark, six weeks")
    func iPhoneDark() throws {
        let model = try FitnessFixture.syncedModel()
        model.select(range: "SIX_WEEKS")
        Self.assertFitness(model, on: Self.phone, style: .dark)
    }

    @Test("iPhone, largest accessibility text size, miles")
    func iPhoneAccessibility5() throws {
        Self.assertFitness(
            try FitnessFixture.syncedModel(imperial: true), on: Self.phoneTall, style: .light, size: .accessibility5)
    }

    @Test("iPad, light")
    func iPadLight() throws {
        Self.assertFitness(try FitnessFixture.syncedModel(), on: Self.pad, style: .light)
    }

    @Test("iPad, dark, one year")
    func iPadDark() throws {
        let model = try FitnessFixture.syncedModel()
        model.select(range: "ONE_YEAR")
        Self.assertFitness(model, on: Self.pad, style: .dark)
    }

    @Test("iPad, largest accessibility text size")
    func iPadAccessibility5() throws {
        Self.assertFitness(try FitnessFixture.syncedModel(), on: Self.padTall, style: .dark, size: .accessibility5)
    }

    @Test("iPhone, empty")
    func iPhoneEmpty() {
        let model = FitnessModel(source: FitnessFixture.source(nil))
        model.loadNow()
        Self.assertFitness(model, on: .iPhone13Pro, style: .light)
    }
}
