import Foundation
import GRDB
import StrideEngine

/// The rows an Apple Health read writes (IOS-090), in the tables Garmin sync fills. Rows only: the run, its streams
/// and route, and each day's resting heart rate come from the engine (ADR 0012).
extension StrideStore {
    /// The `source` of an activity read from Apple Health (core:model `DataSource.APPLE_HEALTH`).
    static let healthSource = "APPLE_HEALTH"

    /// Stores a workout in one transaction: its activity row, its streams and route (deleting stale ones), and deletes
    /// the poorer health copies of the same run it `replacing`.
    func saveHealthRun(_ run: HealthImportedRun, replacing: [Int64], fallbackZone: TimeZone) throws {
        try write { db in
            let id = run.activity.id
            try Self.replaceActivities(
                Dictionary(uniqueKeysWithValues: Set(replacing).subtracting([id]).map { ($0, id) }), in: db)
            try ActivityRecord(run.activity, fallbackZone: fallbackZone).save(db)
            if let streams = run.streams {
                try StreamRecord(streams).save(db)
            } else {
                _ = try StreamRecord.deleteOne(db, key: id)
            }
            if let route = run.route {
                try RouteRecord(route).save(db)
            } else {
                _ = try RouteRecord.deleteOne(db, key: id)
            }
        }
    }

    /// Every activity read from Apple Health, oldest first.
    func healthActivities() throws -> [ActivityRecord] {
        try read { db in
            try ActivityRecord.filter(Column("source") == StrideStore.healthSource)
                .order(Column("start_epoch_sec"), Column("id")).fetchAll(db)
        }
    }

    /// Stores Apple Health's resting heart rate for the days Garmin has none (IOS-090): a day Garmin already gave a
    /// resting heart rate keeps it. A day only Apple Health has is stored as its own row, which follows Apple Health's
    /// later value; a Garmin sync of that day replaces the row and keeps the value only while Garmin has none. Returns
    /// the dates that changed.
    @discardableResult
    func saveHealthRestingHr(_ days: [HealthRestingHr]) throws -> [String] {
        try write { db in
            var changed: [String] = []
            for day in days {
                var row: DailyWellnessRecord
                if let stored = try DailyWellnessRecord.fetchOne(db, key: day.date) {
                    let ours = stored.source == StrideStore.healthSource
                    guard ours || stored.restingHr == nil, stored.restingHr != day.restingHr else { continue }
                    row = stored
                    row.restingHr = day.restingHr
                } else {
                    row = DailyWellnessRecord(
                        date: day.date, restingHr: day.restingHr, hrvLastNightMs: nil, hrvWeeklyAvgMs: nil,
                        hrvStatus: nil, sleepSec: nil, sleepScore: nil, stressAvg: nil, bodyBatteryHigh: nil,
                        bodyBatteryLow: nil, steps: nil, weightKg: nil, source: StrideStore.healthSource)
                }
                try row.save(db)
                changed.append(day.date)
            }
            return changed
        }
    }
}
