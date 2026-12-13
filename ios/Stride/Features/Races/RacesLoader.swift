import Foundation
import GRDB
import StrideEngine

/// Reads Races & records from the store and turns it into text (IOS-043, Android `RacesViewModel` and
/// `RaceRepository`), and stores the user's verdicts. The races with the verdicts applied and the PR table come from
/// the engine (`races`, `personalRecords`), every number is formatted by the engine, and Swift only picks the wording
/// (Android's `strings.xml`) and formats dates for the phone's locale (ADR 0012).
enum RacesLoader {
    /// How many of the scorer's reasons a card shows.
    static let maxReasons = 3

    /// The screen's model: the PR table as of today, then every scored run with the user's verdicts applied.
    static func load(context: RacesContext, engine: StrideEngine = .shared) throws -> RacesModel {
        guard let store = context.store() else {
            return RacesModel(records: [], missing: nil, races: [], attribution: RacesText.attribution(demo: false))
        }
        let rows = try store.read { db in
            StoredRows(
                results: try RaceResultRecord.fetchAll(db),
                overrides: try RaceOverrideRecord.fetchAll(db),
                efforts: try BestEffortRecord.fetchAll(db))
        }
        let results = rows.results.map(StoredRaceResult.init)
        let overrides = rows.overrides.map { RaceVerdict(activityId: $0.activityId, verdict: $0.verdict) }
        let efforts = rows.efforts.map(StoredBestEffort.init)
        let races = try engine.races(results: results, overrides: overrides)
        let table = try engine.personalRecords(
            efforts: efforts, results: results, overrides: overrides, asOf: context.clock.today)
        let units = context.units()
        return RacesModel(
            records: table.records.map { RacesText.record($0, locale: context.locale, engine: engine) },
            missing: RacesText.missing(table.missing),
            races: races.map { RacesText.race($0, units: units, locale: context.locale, engine: engine) },
            attribution: RacesText.attribution(demo: store.mode == .demo))
    }

    /// Stores the user's verdict on a scored run; nil forgets it, so the scorer decides again (Android
    /// `RaceRepository.setVerdict`). A re-sync rewrites the scorer's results but never the verdicts.
    static func setVerdict(_ verdict: RacesVerdict?, activityId: Int64, context: RacesContext) throws {
        guard let store = context.store() else { return }
        let setAt = context.clock.nowISO
        try store.write { db in
            if let verdict {
                try RaceOverrideRecord(activityId: activityId, verdict: verdict.rawValue, setAt: setAt).save(db)
            } else {
                _ = try RaceOverrideRecord.deleteOne(db, key: activityId)
            }
        }
    }

    private struct StoredRows {
        let results: [RaceResultRecord]
        let overrides: [RaceOverrideRecord]
        let efforts: [BestEffortRecord]
    }
}

extension StoredRaceResult {
    /// A stored row, handed to the engine unchanged.
    init(_ row: RaceResultRecord) {
        self.init(
            activityId: row.activityId, date: row.date, startDate: row.startDate, startEpochSec: row.startEpochSec,
            name: row.name, sport: row.sport, distanceM: row.distanceM, movingTimeSec: row.movingTimeSec,
            elapsedTimeSec: row.elapsedTimeSec, vdot: row.vdot, score: row.score, isRace: row.isRace,
            reasons: row.reasons, detectedAt: row.detectedAt)
    }
}

extension StoredBestEffort {
    /// A stored row, handed to the engine unchanged.
    init(_ row: BestEffortRecord) {
        self.init(
            activityId: row.activityId, distance: row.distance, meters: row.meters, timeSec: row.timeSec,
            activityName: row.activityName, date: row.date, startDate: row.startDate,
            startOffsetSec: row.startOffsetSec)
    }
}
