import Foundation
import GRDB
import StrideEngine

/// Reads the Records page from the store and turns it into text (IOS-043, IOS-131, Android `RacesViewModel` and
/// `RaceRepository`), and stores the user's verdicts. The whole page comes from the engine (`recordsPage`): which runs
/// it asks about, the records and every number as text. Swift only picks the wording (`Races.xcstrings`) and formats
/// dates for the phone's locale (ADR 0012).
enum RacesLoader {
    /// The page as of today, with the user's verdicts applied.
    static func load(context: RacesContext, engine: StrideEngine = .shared) throws -> RacesModel {
        guard let store = context.store() else { return RacesModel(attribution: RacesText.attribution(demo: false)) }
        let today = context.clock.today
        let imperial = context.units() == .imperial
        let request = try store.read { db in
            RecordsPageRequest(
                results: try RaceResultRecord.fetchAll(db).map(StoredRaceResult.init),
                overrides: try RaceOverrideRecord.fetchAll(db)
                    .map { RaceVerdict(activityId: $0.activityId, verdict: $0.verdict) },
                efforts: try BestEffortRecord.fetchAll(db).map(StoredBestEffort.init), asOf: today,
                imperial: imperial)
        }
        let page = try engine.recordsPage(request)
        let locale = context.locale
        return RacesModel(
            toConfirm: page.toConfirm.map { RacesText.run($0, locale: locale) },
            latest: page.latest.map { RacesText.record($0, locale: locale) },
            records: page.records.map { RacesText.record($0, locale: locale) },
            missing: RacesText.missing(page.missing),
            history: page.history.map { RacesText.run($0, locale: locale) },
            rejected: page.rejected.map { RacesText.run($0, locale: locale) },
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
