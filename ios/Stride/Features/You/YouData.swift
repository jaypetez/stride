import Foundation
import GRDB
import StrideEngine
import SwiftUI
import UniformTypeIdentifiers

/// You → Export all data (IOS-050, Android `DataExporter`): the profile and what is in the open database, as the
/// engine's export document (core:shared `DataExport`), so it validates against the same schema as Android's. Swift
/// only reads the rows and copies them; the engine builds and writes the JSON. Secrets are never read.
enum YouDataExporter {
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
                })
        }
        return try engine.dataExport(request)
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

/// You → Delete all data (IOS-050, Android `DataEraser.wipeEverything`): holding the sync lock so no sync can write
/// rows back, cancels background sync and the morning report's notification, removes the Today widget's snapshot,
/// then deletes the check-in answer, both databases, every Keychain item and every preference. With the preferences
/// gone the app is back on onboarding. While a sync runs it throws ``YouError/syncRunning`` and changes nothing,
/// background sync included (#924).
enum YouDataEraser {
    static func wipeEverything(services: YouServices) throws {
        guard services.lock.tryAcquire() else { throw YouError.syncRunning }
        defer { services.lock.release() }
        services.scheduler.cancelAll()
        // The morning report's notification goes too (IOS-105); its setting goes with the preferences.
        services.notifier.cancel()
        // The Today widget's copy of today's plan goes too (IOS-092).
        services.clearWidget()
        // The kept check-in answer is a file of its own (#1134).
        try CheckInStore.app.removeAll()
        try services.holder?.wipe()
        try services.secrets.removeAll()
        // Key by key, so views reading a key with @AppStorage (onboarding, units) see it change at once.
        if let domain = services.defaultsDomain, let stored = services.defaults.persistentDomain(forName: domain) {
            for key in stored.keys {
                services.defaults.removeObject(forKey: key)
            }
        }
        URLCache.shared.removeAllCachedResponses()
    }
}
