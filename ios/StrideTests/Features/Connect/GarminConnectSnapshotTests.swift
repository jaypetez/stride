import SnapshotTesting
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Connect Garmin (IOS-033): the key form, the connected card and every problem state, and Today's
/// key-expiry banner, on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size. The
/// clock is pinned to 2026-12-10 and the Keychain is in memory.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Connect Garmin snapshots", .serialized, .appCheckInsStayEmpty)
struct GarminConnectSnapshotTests {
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

    /// The whole screen's cards, unscrolled, at the device's width.
    private static func assertScreen(
        _ model: GarminConnectModel, on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large,
        testName: String = #function
    ) {
        let view = GarminConnectContent(model: model)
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

    /// Today's banner in a navigation stack (its "Paste a new key" link needs one), on the device's screen.
    private static func assertBanner(
        expiringIn days: Int, on device: Device, style: UIUserInterfaceStyle, testName: String = #function
    ) throws {
        let expiry = try #require(GarminKeyDates.adding(.day, days, to: GarminConnectHarness.today))
        let connection = GarminConnection(hasKey: true, keyExpiry: expiry, keyRejected: false, keyLost: false)
        let reminder = try #require(GarminKeyReminder(connection: connection, today: GarminConnectHarness.today))
        let view = NavigationStack {
            ScrollView {
                GarminKeyExpiryBanner(reminder: reminder)
                    .padding(Spacing.step5)
            }
            .background(BrandColors.background.color.ignoresSafeArea())
        }
        .environment(\.colorScheme, style == .dark ? .dark : .light)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: .large)),
            testName: testName)
    }

    private static func newKey() throws -> GarminConnectModel {
        let harness = try GarminConnectHarness()
        harness.model.reload()
        return harness.model
    }

    private static func connected(expiringIn days: Int) throws -> GarminConnectModel {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: days)
        return harness.model
    }

    // MARK: - New key

    @Test("New key, iPhone, light")
    func newIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.newKey()
        Self.assertScreen(model, on: .iPhone, style: .light)
    }

    @Test("New key, iPhone, dark")
    func newIPhoneDark() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.newKey()
        Self.assertScreen(model, on: .iPhone, style: .dark)
    }

    @Test("New key, iPhone, largest accessibility text size")
    func newIPhoneAccessibility5() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.newKey()
        Self.assertScreen(model, on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("New key, iPad, light")
    func newIPadLight() throws {
        guard Self.runsHere(.iPad) else { return }
        let model = try Self.newKey()
        Self.assertScreen(model, on: .iPad, style: .light)
    }

    @Test("New key, iPad, dark")
    func newIPadDark() throws {
        guard Self.runsHere(.iPad) else { return }
        let model = try Self.newKey()
        Self.assertScreen(model, on: .iPad, style: .dark)
    }

    @Test("New key, iPad, largest accessibility text size")
    func newIPadAccessibility5() throws {
        guard Self.runsHere(.iPad) else { return }
        let model = try Self.newKey()
        Self.assertScreen(model, on: .iPad, style: .light, size: .accessibility5)
    }

    @Test("A key Garmin refused, iPhone, light")
    func refusedIPhoneLight() async throws {
        guard Self.runsHere(.iPhone) else { return }
        let harness = try GarminConnectHarness()
        harness.model.reload()
        await harness.client.refuse(with: .keyInvalid)
        harness.model.setKey("gpk-bad")
        await harness.model.connect()
        Self.assertScreen(harness.model, on: .iPhone, style: .light)
    }

    // MARK: - Connected

    @Test("Connected, iPhone, light")
    func connectedIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.connected(expiringIn: 40)
        Self.assertScreen(model, on: .iPhone, style: .light)
    }

    @Test("Connected, iPhone, largest accessibility text size")
    func connectedIPhoneAccessibility5() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.connected(expiringIn: 40)
        Self.assertScreen(model, on: .iPhone, style: .dark, size: .accessibility5)
    }

    @Test("Connected, iPad, dark")
    func connectedIPadDark() throws {
        guard Self.runsHere(.iPad) else { return }
        let model = try Self.connected(expiringIn: 40)
        Self.assertScreen(model, on: .iPad, style: .dark)
    }

    @Test("Expiring soon, iPhone, light")
    func expiringIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.connected(expiringIn: 5)
        Self.assertScreen(model, on: .iPhone, style: .light)
    }

    @Test("Expired, iPhone, dark")
    func expiredIPhoneDark() throws {
        guard Self.runsHere(.iPhone) else { return }
        let model = try Self.connected(expiringIn: -3)
        Self.assertScreen(model, on: .iPhone, style: .dark)
    }

    @Test("Expired, iPad, light")
    func expiredIPadLight() throws {
        guard Self.runsHere(.iPad) else { return }
        let model = try Self.connected(expiringIn: -3)
        Self.assertScreen(model, on: .iPad, style: .light)
    }

    // MARK: - Problems

    @Test("Rejected by sync, iPhone, light")
    func rejectedIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: 60)
        harness.preferences.garminKeyRejected = true
        harness.model.reload()
        Self.assertScreen(harness.model, on: .iPhone, style: .light)
    }

    @Test("Lost key, iPhone, light")
    func lostIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        let harness = try GarminConnectHarness()
        harness.preferences.garminKeySaved = true
        harness.model.reload()
        Self.assertScreen(harness.model, on: .iPhone, style: .light)
    }

    @Test("Load failed, iPhone, light")
    func loadFailedIPhoneLight() {
        guard Self.runsHere(.iPhone) else { return }
        let view = NavigationStack { GarminConnectLoadFailed {} }
        assertSnapshot(
            of: view,
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .device(config: .iPhone13Pro),
                traits: Self.traits(.iPhone, style: .light, size: .large)))
    }

    // MARK: - Today banner

    @Test("Banner, 5 days left, iPhone, light")
    func bannerSoonIPhoneLight() throws {
        guard Self.runsHere(.iPhone) else { return }
        try Self.assertBanner(expiringIn: 5, on: .iPhone, style: .light)
    }

    @Test("Banner, expired, iPhone, dark")
    func bannerExpiredIPhoneDark() throws {
        guard Self.runsHere(.iPhone) else { return }
        try Self.assertBanner(expiringIn: -2, on: .iPhone, style: .dark)
    }

    @Test("Banner, 7 days left, iPad, light")
    func bannerSoonIPadLight() throws {
        guard Self.runsHere(.iPad) else { return }
        try Self.assertBanner(expiringIn: 7, on: .iPad, style: .light)
    }

    @Test("Banner, 1 day left, iPad, dark")
    func bannerTomorrowIPadDark() throws {
        guard Self.runsHere(.iPad) else { return }
        try Self.assertBanner(expiringIn: 1, on: .iPad, style: .dark)
    }
}
