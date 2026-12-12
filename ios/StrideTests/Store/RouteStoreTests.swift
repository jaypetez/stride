import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// GPS routes in the on-device database (MAP-020): the engine builds the
/// route from a FIT file's fixes, the store keeps it as Room v5 does, and a
/// file without GPS leaves no route behind.
@Suite("Route store")
struct RouteStoreTests {
    // MARK: - Rows

    @Test("A route maps to its row and back unchanged, its channels packed as Android packs them")
    func recordRoundTrip() throws {
        let route = ActivityRoute(
            activityId: 7, polyline: "_p~iF~ps|U_ulLnnqC_mqNvxq`@", pointCount: 3, timeSec: [0, 60.5, 121],
            distanceM: [.nan, 150.25, 300.5])
        let record = RouteRecord(route)
        #expect(record.activityId == 7)
        #expect(record.pointCount == 3)
        #expect(record.timeSec == StreamCodec.encode([0, 60.5, 121]))
        #expect(record.distanceM?.count == 3 * MemoryLayout<Float>.size)
        #expect(record.route == route)

        let untimed = ActivityRoute(activityId: 7, polyline: "??", pointCount: 1, timeSec: nil, distanceM: nil)
        #expect(RouteRecord(untimed).timeSec == nil)
        #expect(RouteRecord(untimed).distanceM == nil)
        #expect(RouteRecord(untimed).route == untimed)
    }

    // MARK: - FIT imports

    @Test("A FIT file with GPS stores its route, which decodes to the stored points")
    func gpsFileStoresRoute() throws {
        let fit = try Self.parse("gps-run-10min.fit", activityId: 9)
        let route = try #require(fit.route)
        let store = try Self.store(withActivity: 9)

        try store.saveRoute(of: fit)

        let stored = try #require(try store.route(activityId: 9))
        // Distances are kept as 32-bit floats, as Android's Room column keeps them.
        #expect(stored == RouteRecord(route).route)
        #expect(try StrideEngine.shared.decodeRoute(stored.polyline).count == stored.pointCount)
        #expect(stored.pointCount >= 2)
        let times = try #require(stored.timeSec)
        #expect(times.count == stored.pointCount)
        #expect(times == times.sorted())
        #expect(try store.routePolylines() == [9: route.polyline])
    }

    @Test("A FIT file with GPS dropouts still stores one point per kept fix")
    func dropoutFileStoresRoute() throws {
        let fit = try Self.parse("gps-dropouts-2min.fit", activityId: 3)
        let store = try Self.store(withActivity: 3)
        try store.saveRoute(of: fit)
        let stored = try #require(try store.route(activityId: 3))
        #expect(stored.timeSec?.count == stored.pointCount)
        if let distances = stored.distanceM {
            #expect(distances.count == stored.pointCount)
        }
    }

    @Test("A treadmill file stores no route and removes one left by an earlier import")
    func treadmillFileStoresNone() throws {
        let fit = try Self.parse("easy-run-30min.fit", activityId: 5)
        #expect(fit.positions == nil)
        #expect(fit.route == nil)
        let store = try Self.store(withActivity: 5)
        var stale = StoreSamples.route
        stale.activityId = 5
        try store.write { db in try stale.insert(db) }

        try store.saveRoute(of: fit)

        #expect(try store.route(activityId: 5) == nil)
        #expect(try store.routePolylines().isEmpty)
    }

    @Test("Saving a route again replaces it, inside a caller's transaction too")
    func saveReplaces() throws {
        let fit = try Self.parse("gps-run-10min.fit", activityId: 9)
        let store = try Self.store(withActivity: 9)
        var old = StoreSamples.route
        old.activityId = 9
        try store.write { db in
            try old.insert(db)
            try StrideStore.saveRoute(of: fit, in: db)
        }
        #expect(try store.read { db in try RouteRecord.fetchCount(db) } == 1)
        #expect(try store.route(activityId: 9) == fit.route.map { RouteRecord($0).route })
    }

    @Test("A route needs its activity, and goes with it")
    func routeFollowsActivity() throws {
        let fit = try Self.parse("gps-run-10min.fit", activityId: 9)
        let empty = try StrideStore.inMemory()
        #expect(throws: DatabaseError.self) { try empty.saveRoute(of: fit) }

        let store = try Self.store(withActivity: 9)
        try store.saveRoute(of: fit)
        try store.write { db in _ = try ActivityRecord.deleteOne(db, key: 9) }
        #expect(try store.route(activityId: 9) == nil)
        #expect(try store.routePolylines().isEmpty)
    }

    // MARK: - Helpers

    private static func parse(_ fixture: String, activityId: Int64) throws -> FitActivity {
        try FitParser.parse(GarminFixtures.data("fit/\(fixture)"), activityId: activityId, fallbackIsRun: true).get()
    }

    /// An in-memory store holding one activity, the parent a route row needs.
    private static func store(withActivity id: Int64) throws -> StrideStore {
        let store = try StrideStore.inMemory()
        var activity = StoreSamples.activity
        activity.id = id
        try store.write { db in try activity.insert(db) }
        return store
    }
}
