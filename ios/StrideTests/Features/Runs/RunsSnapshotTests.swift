import SnapshotTesting
import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// Snapshots of Runs (IOS-042, IOS-131): the list with its filters, month totals and marks, and the full-screen route
/// map drawn offline (MAP-022), on iPhone and iPad, light and dark, and at the largest accessibility Dynamic Type size.
/// A run's page is in RunDetailSnapshotTests. The data is the shared demo season on a pinned day, with one run's metrics
/// and race verdict stored as the recompute would.
///
/// Baselines live in `__Snapshots__/` next to this file and are recorded on CI only (the `iOS` workflow's
/// `record-snapshots` input), never by hand.
@MainActor
@Suite("Runs snapshots", .serialized, .appCheckInsStayEmpty)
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

    /// The season with a plan whose sessions a sync matched, and the newest routed run a race.
    private static func list(_ name: String) throws -> RunsListModel {
        let store = try PlanFixture.adaptStore("runs-snapshot-\(name)").0
        try RunsFixture.addDerivedRows(for: try RunsFixture.routedRun(in: store).id, in: store)
        return try RunsLoader.list(context: RunsFixture.context(store))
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
        let list = try list(testName)
        let view = NavigationStack { RunsListView(load: .loaded(list), filter: .constant("all")) }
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

    /// The routed run with timing on its route, so that the full-screen map has markers and pace colours.
    private static func mapModel() throws -> RunDetailModel {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try RunsFixture.addDerivedRows(for: run.id, in: store)
        try RunsFixture.addRouteTiming(for: run.id, in: store)
        return try #require(try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(store)))
    }

    /// The full-screen map as drawn offline (MapKit tiles never load in tests): on iPhone the cover with the pace
    /// colours, legend and markers; on iPad in regular width the map beside the stats.
    private static func assertMap(
        on device: Device, style: UIUserInterfaceStyle, testName: String = #function
    ) throws {
        guard runsHere(device) else { return }
        let model = try mapModel()
        let route = try #require(model.route)
        let cover = AnyView(RouteMapCover(title: model.page.name, route: route) {})
        let split = AnyView(NavigationStack { RunDetailView(load: .loaded(model), mapOpen: true) })
        let screen = device == .iPad ? split : cover
        assertSnapshot(
            of: UIHostingController(rootView: offlineMap(screen, device, style: style)),
            as: .image(
                on: device.config, precision: 0.99, perceptualPrecision: 0.98,
                traits: traits(device, style: style, size: .large)),
            testName: testName)
    }

    private static func offlineMap(_ view: AnyView, _ device: Device, style: UIUserInterfaceStyle) -> some View {
        view
            .environment(\.routeMapTiles, false)
            .environment(\.horizontalSizeClass, device.sizeClass)
            .environment(\.colorScheme, style == .dark ? .dark : .light)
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

    // MARK: - Full-screen map

    @Test("Full-screen map, iPhone, light")
    func mapIPhoneLight() throws {
        try Self.assertMap(on: .iPhone, style: .light)
    }

    @Test("Full-screen map, iPhone, dark")
    func mapIPhoneDark() throws {
        try Self.assertMap(on: .iPhone, style: .dark)
    }

    @Test("Map beside the stats, iPad, light")
    func mapIPadLight() throws {
        try Self.assertMap(on: .iPad, style: .light)
    }

    @Test("Map beside the stats, iPad, dark")
    func mapIPadDark() throws {
        try Self.assertMap(on: .iPad, style: .dark)
    }

    @Test("The timed route has markers and more than one pace band")
    func mapModelHasLayers() throws {
        let layers = try #require(try Self.mapModel().route?.layers)
        #expect(!layers.markers.isEmpty)
        #expect(layers.bands.count >= 2)
    }

    // MARK: - States

    @Test("An empty list, a list that could not be read, and a missing run show their messages")
    func messages() {
        guard Self.runsHere(.iPhone) else { return }
        let layout = SwiftUISnapshotLayout.device(config: .iPhone13Pro)
        let traits = Self.traits(.iPhone, style: .light, size: .large)
        assertSnapshot(
            of: NavigationStack { RunsListView(load: .loaded(RunsListModel()), filter: .constant("all")) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "empty")
        assertSnapshot(
            of: NavigationStack { RunsListView(load: .failed, filter: .constant("all")) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "failed")
        assertSnapshot(
            of: NavigationStack { RunDetailView(load: .loaded(nil)) },
            as: .image(precision: 0.99, perceptualPrecision: 0.98, layout: layout, traits: traits),
            named: "missing")
    }
}
