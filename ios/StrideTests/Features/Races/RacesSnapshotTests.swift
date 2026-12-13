import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Races & records (IOS-043): the PR table with its medals and the races with their verdicts and
/// buttons, on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size. The data is the
/// shared demo season on a pinned day, recomputed as the app's demo mode does, with one race rejected by the user.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Races snapshots", .serialized)
struct RacesSnapshotTests {
    /// Every snapshot renders at 2x, whatever the simulator's own screen scale.
    private static let displayScale: CGFloat = 2

    private enum Device {
        case iPhone
        case iPad

        var config: ViewImageConfig {
            switch self {
            case .iPhone: .iPhone13Pro
            case .iPad: .iPadPro12_9(.portrait)
            }
        }

        var idiom: UIUserInterfaceIdiom {
            switch self {
            case .iPhone: .phone
            case .iPad: .pad
            }
        }

        var sizeClass: UserInterfaceSizeClass {
            switch self {
            case .iPhone: .compact
            case .iPad: .regular
            }
        }
    }

    private static func model() throws -> RacesModel {
        let store = try RacesFixture.store()
        let context = RacesFixture.context(store)
        let first = try RacesLoader.load(context: context)
        if let race = first.races.first(where: \.isRace) {
            try RacesLoader.setVerdict(.rejected, activityId: race.id, context: context)
        }
        return try RacesLoader.load(context: context)
    }

    private static func traits(
        _ device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize
    ) -> UITraitCollection {
        UITraitCollection { traits in
            traits.userInterfaceStyle = style
            traits.preferredContentSizeCategory = UIContentSizeCategory(size)
            traits.displayScale = displayScale
            traits.horizontalSizeClass = UIUserInterfaceSizeClass(device.sizeClass)
        }
    }

    /// Each configuration is compared on its own simulator only: text renders slightly differently on the other.
    private static func runsHere(_ device: Device) -> Bool {
        device.idiom == UIDevice.current.userInterfaceIdiom
    }

    /// The whole screen's content, every record and race (near-misses shown), at the device's width.
    private static func assertScreen(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let width = device.config.size?.width ?? 0
        let screen = try model()
        let view = RacesContent(model: screen, showPossible: .constant(true))
            .frame(width: width)
            .background(BrandColors.background.color)
            .environment(\.horizontalSizeClass, device.sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: view,
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .sizeThatFits,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    @Test("Races & records, iPhone, light")
    func iPhoneLight() throws {
        try Self.assertScreen(on: .iPhone, style: .light)
    }

    @Test("Races & records, iPhone, dark")
    func iPhoneDark() throws {
        try Self.assertScreen(on: .iPhone, style: .dark)
    }

    @Test("Races & records, iPhone, largest accessibility text size")
    func iPhoneAccessibility5() throws {
        try Self.assertScreen(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Races & records, iPad, light")
    func iPadLight() throws {
        try Self.assertScreen(on: .iPad, style: .light)
    }

    @Test("Races & records, iPad, dark")
    func iPadDark() throws {
        try Self.assertScreen(on: .iPad, style: .dark)
    }

    @Test("Races & records, iPad, largest accessibility text size")
    func iPadAccessibility5() throws {
        try Self.assertScreen(on: .iPad, style: .light, size: .accessibility5)
    }

    @Test("An empty screen and a screen that could not be read show their messages")
    func messages() {
        guard Self.runsHere(.iPhone) else { return }
        let layout = SwiftUISnapshotLayout.device(config: .iPhone13Pro)
        let traits = Self.traits(.iPhone, style: .light, size: .large)
        let empty = RacesModel(records: [], missing: nil, races: [], attribution: RacesText.attribution(demo: true))
        assertSnapshot(
            of: NavigationStack { RacesListView(load: .loaded(empty), showPossible: .constant(false)) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "empty")
        assertSnapshot(
            of: NavigationStack { RacesListView(load: .failed, showPossible: .constant(false)) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "failed")
    }
}
