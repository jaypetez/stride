import Foundation
import GRDB
import StrideEngine

/// GPS routes (MAP-020), as Android's `RouteDao` keeps them: one row per
/// activity with GPS. The route itself (cleaning, simplification, encoding,
/// each point's time and distance) comes from the engine with the FIT file
/// (``FitActivity/route``); the store only saves and loads it (ADR 0012).
extension StrideStore {
    /// Saves the route of an imported FIT file, or deletes any stored route
    /// when the file has none (a treadmill or indoor run), so an earlier
    /// import cannot leave a stale line behind (Android `GarminSyncer`).
    func saveRoute(of fit: FitActivity) throws {
        try write { db in try Self.saveRoute(of: fit, in: db) }
    }

    /// ``saveRoute(of:)`` inside a caller's transaction, for a sync that also
    /// writes the file's laps and streams. The activity row must exist.
    static func saveRoute(of fit: FitActivity, in db: Database) throws {
        if let route = fit.route {
            try RouteRecord(route).save(db)
        } else {
            _ = try RouteRecord.deleteOne(db, key: fit.streams.activityId)
        }
    }

    /// An activity's stored route, or nil when it has none.
    func route(activityId: Int64) throws -> ActivityRoute? {
        try read { db in try RouteRecord.fetchOne(db, key: activityId)?.route }
    }

    /// Every stored route line by activity, without the timing channels (the
    /// runs-list thumbnails, Android `RouteDao.observePolylines`).
    func routePolylines() throws -> [Int64: String] {
        try read { db in
            let rows = try Row.fetchAll(db, sql: "SELECT activity_id, polyline FROM activity_route")
            let pairs = rows.map { row -> (Int64, String) in (row["activity_id"], row["polyline"]) }
            return Dictionary(uniqueKeysWithValues: pairs)
        }
    }
}
