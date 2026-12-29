import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of the VDOT card (IOS-045) for the synced demo season with its saved half-marathon plan, the table
/// open: iPhone and iPad, light and dark, and the largest accessibility Dynamic Type size. `FitnessSnapshotTests`
/// shows the card in place on the VDOT page with the table closed.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("VDOT card snapshots", .serialized, .appCheckInsStayEmpty)
struct VdotSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private static let phone = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 390, height: 2_400), traits: UITraitCollection(userInterfaceIdiom: .phone))
    private static let phoneTall = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 390, height: 8_000), traits: UITraitCollection(userInterfaceIdiom: .phone))
    private static let pad = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 1_024, height: 1_800), traits: UITraitCollection(userInterfaceIdiom: .pad))
    private static let padTall = ViewImageConfig(
        safeArea: .zero, size: CGSize(width: 1_024, height: 5_000), traits: UITraitCollection(userInterfaceIdiom: .pad))

    /// The card as the engine makes it, or as it is while a check-in stops training.
    private static func card(stopped: Bool) throws -> VdotCardModel {
        let snapshot = try FitnessFixture.syncedSource().snapshot()
        return try #require(try snapshot.fitness.cards(range: nil, stopped: stopped, units: .metric).vdot)
    }

    private static func assertCard(
        on config: ViewImageConfig,
        style: UIUserInterfaceStyle,
        size: DynamicTypeSize = .large,
        stopped: Bool = false,
        testName: String = #function
    ) throws {
        // Each configuration is compared on its own simulator only, as in `FitnessSnapshotTests`.
        if config.traits.userInterfaceIdiom != UIDevice.current.userInterfaceIdiom {
            return
        }
        let model = try Self.card(stopped: stopped)
        let traits = UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
        }
        let view = ScrollView {
            VdotCard(card: model, isStopped: stopped, tableOpen: true)
                .padding(Spacing.step5)
                .frame(maxWidth: FitnessLayout.maxContentWidth)
                .frame(maxWidth: .infinity)
        }
        .background(FloodlitColors.background.color)
        .environment(\.colorScheme, style == .dark ? .dark : .light)
        .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(on: config, precision: 0.99, perceptualPrecision: 0.98, traits: traits),
            testName: testName
        )
    }

    @Test("iPhone, light, table open")
    func iPhoneLight() throws {
        try Self.assertCard(on: Self.phone, style: .light)
    }

    @Test("iPhone, dark, table open")
    func iPhoneDark() throws {
        try Self.assertCard(on: Self.phone, style: .dark)
    }

    @Test("iPhone, largest accessibility text size, table open")
    func iPhoneAccessibility5() throws {
        try Self.assertCard(on: Self.phoneTall, style: .light, size: .accessibility5)
    }

    @Test("iPhone, light, while a check-in stops training")
    func iPhoneStopped() throws {
        try Self.assertCard(on: Self.phone, style: .light, stopped: true)
    }

    @Test("iPad, light, table open")
    func iPadLight() throws {
        try Self.assertCard(on: Self.pad, style: .light)
    }

    @Test("iPad, dark, table open")
    func iPadDark() throws {
        try Self.assertCard(on: Self.pad, style: .dark)
    }

    @Test("iPad, largest accessibility text size, table open")
    func iPadAccessibility5() throws {
        try Self.assertCard(on: Self.padTall, style: .dark, size: .accessibility5)
    }
}
