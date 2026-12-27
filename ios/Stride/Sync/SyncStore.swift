import Foundation
import GRDB
import StrideEngine

/// The reads and writes sync needs (Android's `ActivityDao`, `SyncStateDao`, `MetricsDao`, `BestEffortDao`,
/// `RaceDao` and `PlanProgressDao`). Rows only: every value written here came from the engine (ADR 0012).
extension StrideStore {
    /// The single `sync_state` row's id.
    static let syncStateId: Int64 = 1

    /// The `source` of an activity imported from a FIT file (core:model `DataSource.FIT_IMPORT`, IOS-034).
    static let importSource = "FIT_IMPORT"

    /// Every activity, oldest first.
    func activitiesChronological() throws -> [ActivityRecord] {
        try read { db in
            try ActivityRecord.order(Column("start_epoch_sec"), Column("id")).fetchAll(db)
        }
    }

    /// An activity's streams as the engine reads them, or nil when it has none stored.
    func streams(of activityId: Int64) throws -> ActivityStreams? {
        try read { db in try StreamRecord.fetchOne(db, key: activityId) }.map(ActivityStreams.init)
    }

    /// The `source` of an activity synced from Garmin (core:model `DataSource.GARMIN`).
    static let garminSource = "GARMIN"

    /// Ids of Garmin runs whose FIT file has not been decoded yet, newest first. Runs from Apple Health (IOS-090) have
    /// no FIT file to download.
    func idsMissingStreams(sports: [String]) throws -> [Int64] {
        try read { db in
            try Int64.fetchAll(
                db,
                ActivityRecord.select(Column("id"))
                    .filter(
                        Column("has_streams") == false && Column("source") == StrideStore.garminSource
                            && sports.contains(Column("sport"))
                    )
                    .order(Column("start_epoch_sec").desc))
        }
    }

    func syncState() throws -> SyncStateRecord? {
        try read { db in try SyncStateRecord.fetchOne(db, key: Self.syncStateId) }
    }

    func saveSyncState(_ state: SyncStateRecord) throws {
        try write { db in try state.save(db) }
    }

    /// Upserts a window's activities and wellness in one transaction. An activity already stored keeps its
    /// `has_streams` (its FIT file was decoded); a day already stored keeps the wellness fields the new one lacks
    /// (#931). `replacing` maps imported runs (IOS-034) and Apple Health runs (IOS-090) to the Garmin copy replacing
    /// them (``replaceActivities(_:in:)``). Returns the ids that were new, and the
    /// stored ones whose summary changed (an edit in Garmin Connect, #934) with the day each was on before.
    func upsertWindow(
        _ activities: [RecordedActivity], wellness: [DailyWellness], fallbackZone: TimeZone,
        replacing replaced: [Int64: Int64] = [:]
    ) throws -> WindowUpsert {
        try write { db in
            try Self.replaceActivities(replaced, in: db)
            var upsert = WindowUpsert()
            for activity in activities {
                var row = ActivityRecord(activity, fallbackZone: fallbackZone)
                if let existing = try ActivityRecord.fetchOne(db, key: activity.id) {
                    row.hasStreams = existing.hasStreams
                    if row != existing {
                        upsert.edited[activity.id] = existing.localDate
                    }
                } else {
                    upsert.added.insert(activity.id)
                }
                try row.save(db)
            }
            for day in wellness {
                var row = DailyWellnessRecord(day)
                if let stored = try DailyWellnessRecord.fetchOne(db, key: day.date) {
                    row.keepFields(of: stored)
                }
                try row.save(db)
            }
            return upsert
        }
    }

    /// Stores a decoded FIT file: its laps (replacing any), its streams and its GPS route, and marks the activity as
    /// having streams.
    func saveFit(_ fit: FitActivity, activityId: Int64) throws {
        try write { db in try Self.saveFit(fit, activityId: activityId, in: db) }
    }

    /// ``saveFit(_:activityId:)`` inside a caller's transaction. The activity row must exist.
    static func saveFit(_ fit: FitActivity, activityId: Int64, in db: Database) throws {
        _ = try LapRecord.filter(Column("activity_id") == activityId).deleteAll(db)
        for lap in fit.laps {
            try LapRecord(lap).save(db)
        }
        try StreamRecord(fit.streams).save(db)
        // The GPS route (MAP-020) in the same transaction: a FIT file without GPS also drops a stale route.
        try saveRoute(of: fit, in: db)
        try db.execute(sql: "UPDATE activity SET has_streams = 1 WHERE id = ?", arguments: [activityId])
    }

    /// Stores a FIT file the runner imported (IOS-034) in one transaction: its activity row, laps, streams and route.
    /// `replacing` maps Apple Health copies of the same runs (IOS-090) to the import that replaces them.
    func saveImports(
        _ runs: [FitImportedRun], replacing replaced: [Int64: Int64] = [:], fallbackZone: TimeZone
    ) throws {
        try write { db in
            try Self.replaceActivities(replaced, in: db)
            for run in runs {
                try ActivityRecord(run.activity, fallbackZone: fallbackZone).save(db)
                try Self.saveFit(run.fit, activityId: run.activity.id, in: db)
            }
        }
    }

    /// The stored Garmin activities on the days `from` to `to` (YYYY-MM-DD), oldest first.
    func garminActivities(from start: String, to end: String) throws -> [ActivityRecord] {
        try read { db in
            try ActivityRecord
                .filter(Column("source") == "GARMIN" && Column("local_date") >= start && Column("local_date") <= end)
                .order(Column("start_epoch_sec"), Column("id")).fetchAll(db)
        }
    }

    /// Deletes each run that another record of the same run replaces (old id to new id), with its laps, streams, route
    /// and metrics. What the runner said about it (race verdict and conditions, how it felt, its shoe) moves to the new
    /// record; what is already on that one wins. A fuel log is about the day, so it only follows (as on Android).
    static func replaceActivities(_ replaced: [Int64: Int64], in db: Database) throws {
        for (old, new) in replaced {
            for table in runAnswerTables {
                try db.execute(
                    sql: "UPDATE OR IGNORE \(table) SET activity_id = ? WHERE activity_id = ?", arguments: [new, old])
            }
            try db.execute(sql: "UPDATE fuel_log SET activity_id = ? WHERE activity_id = ?", arguments: [new, old])
            try deleteRunAnswers([old], in: db)
            _ = try ActivityRecord.deleteOne(db, key: old)
        }
    }

    /// The tables with one row of the runner's answers per activity, which have no foreign key.
    private static let runAnswerTables = [
        RaceOverrideRecord.databaseTableName, RaceConditionsRecord.databaseTableName, RunFeelRecord.databaseTableName,
        RunShoeRecord.databaseTableName,
    ]

    private static func deleteRunAnswers(_ ids: [Int64], in db: Database) throws {
        _ = try RaceOverrideRecord.deleteAll(db, keys: ids)
        _ = try RaceConditionsRecord.deleteAll(db, keys: ids)
        _ = try RunFeelRecord.deleteAll(db, keys: ids)
        _ = try RunShoeRecord.deleteAll(db, keys: ids)
    }

    /// Deletes activities with everything stored for them; a fuel log stays, as on Android.
    func deleteActivities(ids: [Int64]) throws {
        guard !ids.isEmpty else { return }
        try write { db in
            try Self.deleteRunAnswers(ids, in: db)
            _ = try ActivityRecord.deleteAll(db, keys: ids)
        }
    }

    /// Every activity imported from a FIT file (IOS-034), oldest first.
    func importedActivities() throws -> [ActivityRecord] {
        try read { db in
            try ActivityRecord.filter(Column("source") == StrideStore.importSource)
                .order(Column("start_epoch_sec"), Column("id")).fetchAll(db)
        }
    }

    /// The stored metrics a pass needs to decide what is stale.
    func storedMetricsRefs() throws -> [StoredMetricsRef] {
        try read { db in try ActivityMetricsRecord.fetchAll(db) }.map {
            StoredMetricsRef(
                activityId: $0.activityId, load: $0.load, loadMethod: $0.loadMethod, engineVersion: $0.engineVersion,
                anchorsHash: $0.anchorsHash)
        }
    }

    func raceVerdicts() throws -> [StoredRaceVerdict] {
        try read { db in try RaceOverrideRecord.fetchAll(db) }.map {
            StoredRaceVerdict(activityId: $0.activityId, verdict: $0.verdict, setAt: $0.setAt)
        }
    }

    /// Stores a metrics pass in one transaction, as Android's ScienceMetricsRecomputer does.
    func saveMetrics(_ outcome: MetricsOutcome) throws {
        try write { db in
            for row in outcome.metrics {
                try ActivityMetricsRecord(row).save(db)
            }
            _ = try DailyLoadRecord.filter(Column("date") >= outcome.dailyLoadsFrom).deleteAll(db)
            for row in outcome.dailyLoads {
                try DailyLoadRecord(row).save(db)
            }
            _ = try BestEffortRecord.filter(outcome.computedActivityIds.contains(Column("activity_id"))).deleteAll(db)
            for row in outcome.bestEfforts {
                try BestEffortRecord(row).save(db)
            }
            _ = try RaceResultRecord.deleteAll(db)
            for row in outcome.races {
                try RaceResultRecord(row).save(db)
            }
        }
    }

    /// With no activities left, the daily series is cleared (the other derived rows cascade with the activities).
    func clearDailyLoads() throws {
        try write { db in _ = try DailyLoadRecord.deleteAll(db) }
    }

    /// The stored progress of a plan, entries sorted by session key.
    func planProgress(planId: String) throws -> ProgressRows {
        try read { db in
            let planColumn = Column("plan_id")
            let entries = try PlanProgressRecord.filter(planColumn == planId).order(Column("session_key")).fetchAll(db)
            let overrides = try PlanProgressOverrideRecord.filter(planColumn == planId).order(Column("session_key"))
                .fetchAll(db)
            return ProgressRows(
                entries: entries.map(ProgressRow.init), overrides: overrides.map(ProgressOverrideRow.init))
        }
    }

    /// Replaces a plan's progress rows.
    func replacePlanProgress(planId: String, with rows: ProgressRows) throws {
        try write { db in
            let planColumn = Column("plan_id")
            _ = try PlanProgressRecord.filter(planColumn == planId).deleteAll(db)
            _ = try PlanProgressOverrideRecord.filter(planColumn == planId).deleteAll(db)
            for entry in rows.entries {
                try PlanProgressRecord(entry).save(db)
            }
            for override in rows.overrides {
                try PlanProgressOverrideRecord(override).save(db)
            }
        }
    }
}

// MARK: - Rows ⇄ engine values (copied field by field, never computed)

extension RecordedActivity {
    init(_ row: ActivityRecord) {
        self.init(
            id: row.id, name: row.name, sport: row.sport, startEpochSec: row.startEpochSec, timeZone: row.timeZone,
            durationSec: row.durationSec, movingTimeSec: row.movingTimeSec, distanceM: row.distanceM,
            elevationGainM: row.elevationGainM, avgHr: row.avgHr, maxHr: row.maxHr, avgSpeedMps: row.avgSpeedMps,
            maxSpeedMps: row.maxSpeedMps, avgCadenceSpm: row.avgCadenceSpm, calories: row.calories, source: row.source,
            hasStreams: row.hasStreams, isRaceFlagged: row.isRaceFlagged)
    }
}

extension ActivityStreams {
    /// A stored row's channels, unpacked by ``StreamCodec`` (NaN gaps kept).
    init(_ row: StreamRecord) {
        self.init(
            activityId: row.activityId, timeSec: StreamCodec.decode(row.timeSec),
            heartRate: row.heartRate.map(StreamCodec.decode), speedMps: row.speedMps.map(StreamCodec.decode),
            distanceM: row.distanceM.map(StreamCodec.decode), altitudeM: row.altitudeM.map(StreamCodec.decode),
            cadenceSpm: row.cadenceSpm.map(StreamCodec.decode))
    }
}

extension ActivityMetricsRecord {
    init(_ row: ActivityMetricsRow) {
        self.init(
            activityId: row.activityId, load: row.load, loadMethod: row.loadMethod, ngpMps: row.ngpMps,
            intensityFactor: row.intensityFactor, trimp: row.trimp, hrZoneSeconds: row.hrZoneSeconds,
            efficiencyFactor: row.efficiencyFactor, decouplingPct: row.decouplingPct, vdot: row.vdot,
            engineVersion: row.engineVersion, anchorsHash: row.anchorsHash, easySec: row.easySec,
            moderateSec: row.moderateSec, hardSec: row.hardSec)
    }
}

extension DailyLoadRecord {
    init(_ row: DailyLoadRow) {
        self.init(
            date: row.date, load: row.load, ctl: row.ctl, atl: row.atl, tsb: row.tsb, acuteLoad: row.acuteLoad,
            chronicLoad: row.chronicLoad, acwr: row.acwr)
    }
}

extension BestEffortRecord {
    init(_ row: BestEffortRow) {
        self.init(
            activityId: row.activityId, distance: row.distance, meters: row.meters, timeSec: row.timeSec,
            activityName: row.activityName, date: row.date, startDate: row.startDate,
            startOffsetSec: row.startOffsetSec)
    }
}

extension RaceResultRecord {
    init(_ row: RaceResultRow) {
        self.init(
            activityId: row.activityId, date: row.date, startDate: row.startDate, startEpochSec: row.startEpochSec,
            name: row.name, sport: row.sport, distanceM: row.distanceM, movingTimeSec: row.movingTimeSec,
            elapsedTimeSec: row.elapsedTimeSec, vdot: row.vdot, score: row.score, isRace: row.isRace,
            reasons: row.reasons, detectedAt: row.detectedAt)
    }
}

extension PlanProgressRecord {
    init(_ row: ProgressRow) {
        self.init(
            planId: row.planId, sessionKey: row.sessionKey, date: row.date, sessionIndex: row.sessionIndex,
            status: row.status, activityId: row.activityId, actualDistanceM: row.actualDistanceM,
            actualDurationSec: row.actualDurationSec, actualPaceSecPerKm: row.actualPaceSecPerKm,
            matchedAt: row.matchedAt, overridden: row.overridden)
    }
}

extension ProgressRow {
    init(_ record: PlanProgressRecord) {
        self.init(
            planId: record.planId, sessionKey: record.sessionKey, date: record.date, sessionIndex: record.sessionIndex,
            status: record.status, activityId: record.activityId, actualDistanceM: record.actualDistanceM,
            actualDurationSec: record.actualDurationSec, actualPaceSecPerKm: record.actualPaceSecPerKm,
            matchedAt: record.matchedAt, overridden: record.overridden)
    }
}

extension PlanProgressOverrideRecord {
    init(_ row: ProgressOverrideRow) {
        self.init(planId: row.planId, sessionKey: row.sessionKey, action: row.action, setAt: row.setAt)
    }
}

extension ProgressOverrideRow {
    init(_ record: PlanProgressOverrideRecord) {
        self.init(planId: record.planId, sessionKey: record.sessionKey, action: record.action, setAt: record.setAt)
    }
}

extension DailyWellnessRecord {
    /// Fills the fields this day lacks from the stored row (#931). Each wellness endpoint is optional, so one that
    /// failed in this sync (a 5xx, a body that doesn't decode) leaves its fields nil; they must not erase what an
    /// earlier sync stored.
    mutating func keepFields(of stored: DailyWellnessRecord) {
        restingHr = restingHr ?? stored.restingHr
        hrvLastNightMs = hrvLastNightMs ?? stored.hrvLastNightMs
        hrvWeeklyAvgMs = hrvWeeklyAvgMs ?? stored.hrvWeeklyAvgMs
        hrvStatus = hrvStatus ?? stored.hrvStatus
        sleepSec = sleepSec ?? stored.sleepSec
        sleepScore = sleepScore ?? stored.sleepScore
        stressAvg = stressAvg ?? stored.stressAvg
        bodyBatteryHigh = bodyBatteryHigh ?? stored.bodyBatteryHigh
        bodyBatteryLow = bodyBatteryLow ?? stored.bodyBatteryLow
        steps = steps ?? stored.steps
        weightKg = weightKg ?? stored.weightKg
        healthConnectFields = healthConnectFields ?? stored.healthConnectFields
    }
}

/// What ``StrideStore/upsertWindow(_:wellness:fallbackZone:replacing:)`` changed.
struct WindowUpsert: Equatable, Sendable {
    /// Activities that were not stored before.
    var added = Set<Int64>()
    /// Stored activities whose summary changed (their metrics are computed again), each with the day it was on
    /// before the edit (an edited start can move it to another day).
    var edited: [Int64: String] = [:]
}
