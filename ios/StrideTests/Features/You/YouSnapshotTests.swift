import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of You (IOS-050): every card, the profile form and the licences, on iPhone and iPad, light and dark,
/// and at the largest accessibility Dynamic Type size. The state is fixed (a named runner in demo mode, Garmin
/// connected, the coach on, the morning report on with notifications off) so every card shows its fullest form.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("You snapshots", .serialized)
struct YouSnapshotTests {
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

    private static var state: YouState {
        var profile = RunnerProfile()
        profile.name = "Ada"
        profile.birthYear = 1990
        profile.maxHr = 190
        profile.raceGoal = ProfileRaceGoal(distanceM: 10_000, date: "2027-03-14")
        return YouState(
            profile: profile, units: .metric, routeTrimMetres: 0, syncWindowDays: 180, garminConnected: true,
            garminKeyRejected: false, demoOn: true, coachOn: true, version: "0.3.0", morningReportOn: true,
            notificationsDenied: true)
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

    /// Every card, at the device's width.
    private static func assertCards(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) {
        guard runsHere(device) else { return }
        let sync = YouSyncInfo(progress: .idle, lastSync: nil)
        let view = YouCards(state: state, sync: sync, locale: Locale(identifier: "en_GB"))
            .padding(Spacing.step5)
            .frame(width: device.config.size?.width ?? 0)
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

    @Test("Cards, iPhone, light")
    func cardsIPhoneLight() {
        Self.assertCards(on: .iPhone, style: .light)
    }

    @Test("Cards, iPhone, dark")
    func cardsIPhoneDark() {
        Self.assertCards(on: .iPhone, style: .dark)
    }

    @Test("Cards, iPhone, largest accessibility text size")
    func cardsIPhoneAccessibility5() {
        Self.assertCards(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Cards, iPad, light")
    func cardsIPadLight() {
        Self.assertCards(on: .iPad, style: .light)
    }

    @Test("Cards, iPad, dark")
    func cardsIPadDark() {
        Self.assertCards(on: .iPad, style: .dark)
    }

    @Test("Cards, iPad, largest accessibility text size")
    func cardsIPadAccessibility5() {
        Self.assertCards(on: .iPad, style: .light, size: .accessibility5)
    }

    @Test("The profile form with an error, and the licences")
    func profileAndLicences() throws {
        guard Self.runsHere(.iPhone) else { return }
        let harness = try YouHarness()
        defer { harness.remove() }
        let model = YouProfileModel(services: harness.services)
        model.load()
        model.form.name = "Ada"
        _ = model.save()
        let layout = SwiftUISnapshotLayout.device(config: .iPhone13Pro)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = Self.traits(.iPhone, style: style, size: .large)
            let scheme: ColorScheme = style == .dark ? .dark : .light
            assertSnapshot(
                of: NavigationStack { YouProfileForm(model: model) {} }.environment(\.colorScheme, scheme),
                as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
                named: "profile-\(scheme)")
            assertSnapshot(
                of: NavigationStack { YouLicencesScreen() }.environment(\.colorScheme, scheme),
                as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
                named: "licences-\(scheme)")
        }
    }
}
