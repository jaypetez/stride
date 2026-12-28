import StrideEngine
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The full-screen map over a run's page (MAP-022), on a window as the app shows it.
@MainActor
@Suite("Run map cover", .serialized)
struct RunMapCoverTests {
    private static func view(_ model: RunDetailModel, mapOpen: Bool = false) -> some View {
        // Compact width: the map covers the page, also in a narrow window on an iPad.
        RunDetailView(load: .loaded(model), mapOpen: mapOpen)
            .environment(\.horizontalSizeClass, .compact)
            .environment(\.routeMapTiles, false)
    }

    @Test("A run without a route closes the open map, and it stays closed for the next run")
    func aRunWithoutARouteHasNoMap() async throws {
        let planned = try RunsFixture.planned("map-cover")
        let context = RunsFixture.context(planned.store, plan: planned.plan)
        let routed = try #require(try RunsLoader.detail(activityId: planned.run, context: context))
        #expect(routed.route != nil)
        let ids = try planned.store.read { db in try ActivityRecord.fetchAll(db) }.map(\.id)
        let plain = try #require(
            try ids.compactMap { try RunsLoader.detail(activityId: $0, context: context) }.first { $0.route == nil })

        let controller = UIHostingController(rootView: Self.view(routed, mapOpen: true))
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }
        try await Self.waitUntil { controller.presentedViewController != nil }
        #expect(controller.presentedViewController != nil)

        controller.rootView = Self.view(plain)
        try await Self.waitUntil { controller.presentedViewController == nil }
        #expect(controller.presentedViewController == nil)

        controller.rootView = Self.view(routed)
        try await Task.sleep(for: .seconds(1))
        #expect(controller.presentedViewController == nil)
    }

    /// SwiftUI presents and dismisses on later run-loop turns: wait for it, at most ten seconds.
    private static func waitUntil(_ condition: () -> Bool) async throws {
        for _ in 0..<200 where !condition() {
            try await Task.sleep(for: .milliseconds(50))
        }
    }
}
