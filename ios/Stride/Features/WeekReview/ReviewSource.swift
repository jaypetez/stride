import Foundation
import GRDB
import StrideEngine

/// One read of the rows behind the pages opened from Progress (IOS-133): the engine's session, and the store its runs
/// come from. Used by one load at a time.
struct ReviewSnapshot: Sendable {
    let session: ReviewSession
    let store: StrideStore?

    /// Gives the engine what `ids` need of their streams and laps, one run at a time.
    private func addRuns(_ ids: some Sequence<Int64>) throws {
        guard let store else { return }
        for id in ids {
            // The slow part: a load that a newer one replaced stops here.
            try Task.checkCancellation()
            try session.addRun(id, streams: try store.streams(of: id), laps: try store.laps(of: id))
        }
    }

    /// The review of the week of `date`, nil for the week of today.
    func week(_ date: String?) throws -> WeekReviewPage {
        try addRuns(session.weekRunIds(date))
        return try session.week(date)
    }

    func durability() throws -> DurabilityPage {
        try addRuns(session.longRunIds)
        return try session.durability()
    }
}

extension StrideStore {
    /// A run's laps, in order.
    func laps(of activityId: Int64) throws -> [Lap] {
        try read { db in
            let rows = LapRecord.filter(Column("activity_id") == activityId).order(Column("lap_index"))
            return try rows.fetchAll(db).map { row in
                Lap(
                    activityId: row.activityId, index: row.lapIndex, startOffsetSec: row.startOffsetSec,
                    durationSec: row.durationSec, distanceM: row.distanceM, avgHr: row.avgHr, maxHr: row.maxHr,
                    avgSpeedMps: row.avgSpeedMps, elevationGainM: row.elevationGainM,
                    avgCadenceSpm: row.avgCadenceSpm)
            }
        }
    }

    /// Every run's fastest stretches.
    fileprivate func bestEfforts() throws -> [StoredBestEffort] {
        try read { db in try BestEffortRecord.fetchAll(db).map(StoredBestEffort.init) }
    }

    /// What the runner wrote down of a run's weather, by activity id.
    fileprivate func runWeather() throws -> [String: ReviewRequest.Weather] {
        let rows = try read { db in try RaceConditionsRecord.fetchAll(db) }
        return Dictionary(
            rows.map { row in
                let weather = ReviewRequest.Weather(
                    altitudeM: row.altitudeM, tempC: row.tempC, dewPointC: row.dewPointC)
                return (String(row.activityId), weather)
            }, uniquingKeysWith: { first, _ in first })
    }
}

extension FitnessSource {
    /// Reads the rows and builds the engine's session. Blocking: call it off the main thread. Rows or a saved plan that
    /// cannot be read throw: the page then shows an error and no advice.
    func reviewSnapshot() throws -> ReviewSnapshot {
        // One instant, so that the day and the time agree around midnight.
        let clock = StrideClock.pinned(at: clock.now, zone: TimeZone(identifier: clock.zone.identifier) ?? clock.zone)
        let profile = profile()
        let store = try store()
        var rows = PlanAdaptRows()
        rows.recovery = []
        rows.loads = []
        let saved = try store?.savedPlan()
        if let store {
            rows = try PlanAdaptLoader.rows(store, planId: saved?.planId, preferences: SyncPreferences())
        }
        rows.profile = profile
        // Days eased by tired readings are not kept here yet (IOS-129); those of a check-in are in its own answer.
        let request = ReviewRequest(
            day: DayRequest(
                stateJson: saved?.stateJson, rows: rows, today: clock.today, now: clock.nowLocalISO,
                zone: clock.zone.identifier),
            efforts: try store?.bestEfforts() ?? [], conditions: try store?.runWeather() ?? [:])
        let session = try engine.reviewSession(
            request, plan: try saved.map { try TrainingPlan(json: $0.planJson) },
            kept: KeptCheckIns(checkIn: checkIn(store?.mode ?? .real)),
            units: profile.unitSystem == "IMPERIAL" ? .imperial : .metric)
        return ReviewSnapshot(session: session, store: store)
    }
}
