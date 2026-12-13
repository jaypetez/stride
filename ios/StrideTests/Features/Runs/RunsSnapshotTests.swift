import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Runs (IOS-042): the month-grouped list, the activity detail and the offline route (the map card's
/// fallback, MAP-021), on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size. The
/// data is the shared demo season on a pinned day, with one run's metrics and race verdict stored as the recompute
/// would.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Runs snapshots", .serialized)
struct RunsSnapshotTests {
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

    private struct Models {
        let list: RunsListModel
        let detail: RunDetailModel
    }

    private static func data() throws -> Models {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let context = RunsFixture.context(store)
        let detail = try #require(try RunsLoader.detail(activityId: run.id, context: context))
        return Models(list: try RunsLoader.list(context: context), detail: detail)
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

    private static func assertList(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let list = try data().list
        let view = NavigationStack { RunsListView(load: .loaded(list)) }
            .environment(\.horizontalSizeClass, device.sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
            .environment(\.dynamicTypeSize, size)
        assertSnapshot(
            of: UIHostingController(rootView: view),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: size)),
            testName: testName)
    }

    /// The whole detail, every card, at the device's width.
    private static func assertDetail(
        on device: Device, style: UIUserInterfaceStyle, size: DynamicTypeSize = .large, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let width = device.config.size?.width ?? 0
        let model = try data().detail
        let view = RunDetailContent(model: model)
            .frame(width: width)
            .background(BrandColors.background.color)
            .environment(\.routeMapTiles, false)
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

    /// The route card on its own, as drawn offline: MapKit tiles never load in tests (MAP-021), so this is the
    /// fallback the card shows offline, while loading and when the tiles fail.
    private static func assertRoute(
        on device: Device, style: UIUserInterfaceStyle, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let route = try #require(try data().detail.route)
        let view = RouteCard(route: route)
            .environment(\.routeMapTiles, false)
            .padding(Spacing.step5)
            .frame(width: device.config.size?.width ?? 0)
            .background(BrandColors.background.color)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
        assertSnapshot(
            of: view,
            as: .image(
                precision: 0.99, perceptualPrecision: 0.98, layout: .sizeThatFits,
                traits: traits(device, style: style, size: .large)),
            testName: testName)
    }

    // MARK: - List

    @Test("List, iPhone, light")
    func listIPhoneLight() throws {
        try Self.assertList(on: .iPhone, style: .light)
    }

    @Test("List, iPhone, dark")
    func listIPhoneDark() throws {
        try Self.assertList(on: .iPhone, style: .dark)
    }

    @Test("List, iPhone, largest accessibility text size")
    func listIPhoneAccessibility5() throws {
        try Self.assertList(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("List, iPad, light")
    func listIPadLight() throws {
        try Self.assertList(on: .iPad, style: .light)
    }

    @Test("List, iPad, dark")
    func listIPadDark() throws {
        try Self.assertList(on: .iPad, style: .dark)
    }

    @Test("List, iPad, largest accessibility text size")
    func listIPadAccessibility5() throws {
        try Self.assertList(on: .iPad, style: .light, size: .accessibility5)
    }

    // MARK: - Detail

    @Test("Detail, iPhone, light")
    func detailIPhoneLight() throws {
        try Self.assertDetail(on: .iPhone, style: .light)
    }

    @Test("Detail, iPhone, dark")
    func detailIPhoneDark() throws {
        try Self.assertDetail(on: .iPhone, style: .dark)
    }

    @Test("Detail, iPhone, largest accessibility text size")
    func detailIPhoneAccessibility5() throws {
        try Self.assertDetail(on: .iPhone, style: .light, size: .accessibility5)
    }

    @Test("Detail, iPad, light")
    func detailIPadLight() throws {
        try Self.assertDetail(on: .iPad, style: .light)
    }

    @Test("Detail, iPad, dark")
    func detailIPadDark() throws {
        try Self.assertDetail(on: .iPad, style: .dark)
    }

    @Test("Detail, iPad, largest accessibility text size")
    func detailIPadAccessibility5() throws {
        try Self.assertDetail(on: .iPad, style: .light, size: .accessibility5)
    }

    // MARK: - Route

    @Test("Route, iPhone, light")
    func routeIPhoneLight() throws {
        try Self.assertRoute(on: .iPhone, style: .light)
    }

    @Test("Route, iPhone, dark")
    func routeIPhoneDark() throws {
        try Self.assertRoute(on: .iPhone, style: .dark)
    }

    @Test("Route, iPad, light")
    func routeIPadLight() throws {
        try Self.assertRoute(on: .iPad, style: .light)
    }

    @Test("Route, iPad, dark")
    func routeIPadDark() throws {
        try Self.assertRoute(on: .iPad, style: .dark)
    }

    // MARK: - States

    @Test("An empty list, a list that could not be read, and a missing run show their messages")
    func messages() {
        guard Self.runsHere(.iPhone) else { return }
        let layout = SwiftUISnapshotLayout.device(config: .iPhone13Pro)
        let traits = Self.traits(.iPhone, style: .light, size: .large)
        assertSnapshot(
            of: NavigationStack { RunsListView(load: .loaded(RunsListModel(months: []))) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "empty")
        assertSnapshot(
            of: NavigationStack { RunsListView(load: .failed) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "failed")
        assertSnapshot(
            of: NavigationStack { RunDetailView(load: .loaded(nil)) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "missing")
    }
}
