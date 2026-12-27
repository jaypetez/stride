import Foundation
import GRDB
import StrideEngine
import SwiftUI
import UniformTypeIdentifiers

/// You → Export all data (IOS-050, Android `DataExporter`): the profile and what is in the open database, as the
/// engine's export document (core:shared `DataExport`), so it validates against the same schema as Android's. Swift
/// only reads the rows and copies them; the engine builds and writes the JSON, and leaves out what a pain or illness
/// answer was about (ADR 0011). The check-in answers themselves are never read here, nor are secrets.
/// Android also exports its coach chat; this app does not keep one.
enum YouDataExporter {
    /// The tables whose rows are in the export.
    static let exportedTables: Set<String> = [
        "activity", "activity_metrics", "lap", "daily_wellness", "daily_load", "race_override", "fuel_product",
        "fuel_log", "fuel_settings", "race_checklist", "self_report", "time_trial", "race_conditions", "run_feel",
        "strength_preferences", "strength_log", "race_plan", "shoe", "shoe_default", "run_shoe", "saved_plan",
        "plan_progress", "plan_progress_override",
    ]

    /// The tables that are not in the export, as on Android, each with the reason. A new table must be added here or
    /// to ``exportedTables`` (`ExportRowsTests` checks).
    static let tablesNotExported: [String: String] = [
        "stream": "every second of a run: too large for the document, and in the FIT file it came from",
        "activity_route": "where the runner ran: a file they may share must not hold it, and the FIT file does",
        "race_result": "worked out again from the activities",
        "best_effort": "worked out again from the activities",
        "sync_state": "how far the sync got, not the runner's data",
        "strength_recorded": "a copy of what the watch's own app keeps",
    ]

    /// The export's file name for `day` (`yyyy-MM-dd`), as Android names it.
    static func fileName(day: String) -> String { "stride-export-\(day).json" }

    /// The export of the open database with the stored profile, as JSON.
    static func json(services: YouServices) throws -> String {
        guard let store = services.holder?.current else { throw YouError.noDatabase }
        var profile = services.syncPreferences.profile
        profile.unitSystem = services.units.units == .imperial ? "IMPERIAL" : "METRIC"
        return try json(store, profile: profile, at: services.clock.nowISO, engine: services.engine)
    }

    /// The export of `store` with `profile`, written at `time` (ISO-8601).
    static func json(
        _ store: StrideStore, profile: RunnerProfile, at time: String, engine: StrideEngine = .shared
    ) throws -> String {
        let request = try store.read { db in
            DataExportRequest(
                exportedAt: time, demo: store.mode == .demo, profile: profile,
                activities: try ActivityRecord.order(Column("start_epoch_sec"), Column("id")).fetchAll(db)
                    .map(RecordedActivity.init),
                metrics: try ActivityMetricsRecord.fetchAll(db).map(StoredActivityMetrics.init),
                laps: try LapRecord.order(Column("activity_id"), Column("lap_index")).fetchAll(db).map(Lap.init),
                wellness: try DailyWellnessRecord.order(Column("date")).fetchAll(db).map(DailyWellness.init),
                dailyLoads: try DailyLoadRecord.order(Column("date")).fetchAll(db).map(StoredDailyLoad.init),
                raceOverrides: try RaceOverrideRecord.fetchAll(db).map {
                    StoredRaceVerdict(activityId: $0.activityId, verdict: $0.verdict, setAt: $0.setAt)
                },
                entered: ExportRows(try YouEnteredRows(db)))
        }
        return try engine.dataExport(request)
    }
}

/// The rows of the tables a runner fills by hand, and the saved plan with its progress, under core:shared's names
/// (`EnteredRows`). The plan is the current one: the revision kept for an undo is not exported, as on Android.
private struct YouEnteredRows: Encodable, Sendable {
    let fuelSettings: FuelSettingsRecord?
    let fuelProducts: [FuelProductRecord]
    let fuelLog: [FuelLogRecord]
    let raceChecklist: [RaceChecklistRecord]
    let selfReports: [SelfReportRecord]
    let timeTrials: [TimeTrialRecord]
    let raceConditions: [RaceConditionsRecord]
    let runFeels: [RunFeelRecord]
    let strengthPreferences: StrengthPreferencesRecord?
    let strengthLog: [StrengthLogRecord]
    let racePlans: [RacePlanRecord]
    let shoes: [ShoeRecord]
    let shoeDefaults: [ShoeDefaultRecord]
    let runShoes: [RunShoeRecord]
    let plan: SavedPlanRecord?
    let planProgress: [PlanProgressRecord]
    let planOverrides: [PlanProgressOverrideRecord]

    init(_ db: Database) throws {
        fuelSettings = try FuelSettingsRecord.fetchOne(db, key: FuelSettingsRecord.rowId)
        fuelProducts = try FuelProductRecord.order(Column("created_at"), Column("id")).fetchAll(db)
        fuelLog = try FuelLogRecord.order(Column("date").desc, Column("id")).fetchAll(db)
        raceChecklist = try RaceChecklistRecord.order(Column("race_date"), Column.rowID).fetchAll(db)
        selfReports = try SelfReportRecord.order(Column("date")).fetchAll(db)
        timeTrials = try TimeTrialRecord.order(Column("date"), Column("id")).fetchAll(db)
        raceConditions = try RaceConditionsRecord.order(Column("activity_id")).fetchAll(db)
        runFeels = try RunFeelRecord.order(Column("activity_id")).fetchAll(db)
        strengthPreferences = try StrengthPreferencesRecord.fetchOne(db, key: StrengthPreferencesRecord.rowId)
        strengthLog = try StrengthLogRecord.order(Column("logged_at"), Column("id")).fetchAll(db)
        racePlans = try RacePlanRecord.order(Column("race_date")).fetchAll(db)
        shoes = try ShoeRecord.order(Column("created_at"), Column("id")).fetchAll(db)
        shoeDefaults = try ShoeDefaultRecord.order(Column("from_epoch_sec")).fetchAll(db)
        runShoes = try RunShoeRecord.order(Column("activity_id")).fetchAll(db)
        plan = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current)
        planProgress = try PlanProgressRecord.order(Column("session_key")).fetchAll(db)
        planOverrides = try PlanProgressOverrideRecord.order(Column("session_key")).fetchAll(db)
    }
}

extension StoredActivityMetrics {
    init(_ row: ActivityMetricsRecord) {
        self.init(
            activityId: row.activityId, load: row.load, loadMethod: row.loadMethod, ngpMps: row.ngpMps,
            intensityFactor: row.intensityFactor, trimp: row.trimp, hrZoneSeconds: row.hrZoneSeconds,
            efficiencyFactor: row.efficiencyFactor, decouplingPct: row.decouplingPct, vdot: row.vdot)
    }
}

extension StoredDailyLoad {
    init(_ row: DailyLoadRecord) {
        self.init(date: row.date, load: row.load, ctl: row.ctl, atl: row.atl, tsb: row.tsb, acwr: row.acwr)
    }
}

extension Lap {
    /// A stored lap (Android `LapEntity.toModel()`).
    init(_ row: LapRecord) {
        self.init(
            activityId: row.activityId, index: row.lapIndex, startOffsetSec: row.startOffsetSec,
            durationSec: row.durationSec, distanceM: row.distanceM, avgHr: row.avgHr, maxHr: row.maxHr,
            avgSpeedMps: row.avgSpeedMps, elevationGainM: row.elevationGainM, avgCadenceSpm: row.avgCadenceSpm)
    }
}

extension DailyWellness {
    /// A stored day (Android `DailyWellnessEntity.toModel()`).
    init(_ row: DailyWellnessRecord) {
        self.init(
            date: row.date, restingHr: row.restingHr, hrvLastNightMs: row.hrvLastNightMs,
            hrvWeeklyAvgMs: row.hrvWeeklyAvgMs, hrvStatus: row.hrvStatus, sleepSec: row.sleepSec,
            sleepScore: row.sleepScore, stressAvg: row.stressAvg, bodyBatteryHigh: row.bodyBatteryHigh,
            bodyBatteryLow: row.bodyBatteryLow, steps: row.steps, weightKg: row.weightKg, source: row.source)
    }
}

/// The export as a document for `fileExporter`: the user picks where it goes (Files, iCloud Drive, AirDrop).
struct YouExportDocument: FileDocument {
    static let readableContentTypes: [UTType] = [.json]

    let json: String

    init(json: String) {
        self.json = json
    }

    init(configuration: ReadConfiguration) throws {
        guard let data = configuration.file.regularFileContents, let text = String(bytes: data, encoding: .utf8) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        json = text
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(json.utf8))
    }
}

/// You → Data and privacy → Delete all data (IOS-050, Android `DataEraser.wipeEverything`): holding the sync lock so no
/// sync can write rows back, deletes both databases first, then cancels background sync and the morning report's
/// notification, and removes the Today widget's snapshot, the check-in answer, every Keychain item and every
/// preference. With the preferences gone the app is back on onboarding.
///
/// The databases go first, also when they could not be opened at launch (#1284): if they cannot be deleted it throws
/// ``YouError/notDeleted`` and nothing else is touched, so the app never says the runs are gone while they are not.
/// While a sync runs it throws ``YouError/syncRunning`` and changes nothing, background sync included (#924).
enum YouDataEraser {
    static func wipeEverything(services: YouServices) throws {
        guard services.lock.tryAcquire() else { throw YouError.syncRunning }
        defer { services.lock.release() }
        do {
            try wipeDatabases(services)
        } catch {
            throw YouError.notDeleted
        }
        services.scheduler.cancelAll()
        // The morning report's notification goes too (IOS-105); its setting goes with the preferences.
        services.notifier.cancel()
        // The Today widget's copy of today's plan goes too (IOS-092).
        services.clearWidget()
        // The kept check-in answer is a file of its own (#1134).
        try services.checkIns.removeAll()
        try services.secrets.removeAll()
        // Everything the runner had is gone. Before onboarding would come up: without a database it can do nothing.
        if services.holder == nil { services.askForRestart() }
        // Key by key, so views reading a key with @AppStorage (onboarding, units, the theme) see it change at once.
        if let domain = services.defaultsDomain, let stored = services.defaults.persistentDomain(forName: domain) {
            for key in stored.keys {
                services.defaults.removeObject(forKey: key)
            }
        }
        URLCache.shared.removeAllCachedResponses()
    }

    /// Without an open database its files are still there: delete them themselves.
    private static func wipeDatabases(_ services: YouServices) throws {
        if let holder = services.holder {
            try holder.wipe()
        } else {
            try StoreFiles.removeAll(in: try services.databaseDirectory())
        }
    }
}
