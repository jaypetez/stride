import Foundation
import GRDB
import StrideEngine

/// The reads Today needs (Android's `InsightsRepository.today` and `PlanAdaptation.todayView` queries). Rows only:
/// every value here was written by the engine or synced from Garmin (ADR 0012).
extension StrideStore {
    /// Every stored activity load.
    func activityLoads() throws -> [TodayActivityLoad] {
        try read { db in
            try ActivityMetricsRecord.fetchAll(db).map { TodayActivityLoad(activityId: $0.activityId, load: $0.load) }
        }
    }

    /// The stored daily series, oldest first.
    func todayDailyLoads() throws -> [TodayDailyLoad] {
        try read { db in
            try DailyLoadRecord.order(Column("date")).fetchAll(db).map {
                TodayDailyLoad(date: $0.date, load: $0.load, ctl: $0.ctl, atl: $0.atl, tsb: $0.tsb, acwr: $0.acwr)
            }
        }
    }

    /// Every stored wellness day, oldest first.
    func wellnessDays() throws -> [TodayWellnessRow] {
        try read { db in
            try DailyWellnessRecord.order(Column("date")).fetchAll(db).map(TodayWellnessRow.init)
        }
    }

    /// Every stored race result.
    func raceResults() throws -> [TodayRaceRow] {
        try read { db in try RaceResultRecord.order(Column("activity_id")).fetchAll(db).map(TodayRaceRow.init) }
    }
}

extension TodayWellnessRow {
    init(_ row: DailyWellnessRecord) {
        self.init(
            date: row.date, restingHr: row.restingHr, hrvLastNightMs: row.hrvLastNightMs,
            hrvWeeklyAvgMs: row.hrvWeeklyAvgMs, hrvStatus: row.hrvStatus, sleepSec: row.sleepSec,
            sleepScore: row.sleepScore, stressAvg: row.stressAvg, bodyBatteryHigh: row.bodyBatteryHigh,
            bodyBatteryLow: row.bodyBatteryLow, steps: row.steps, weightKg: row.weightKg, source: row.source)
    }
}

extension TodayRaceRow {
    init(_ row: RaceResultRecord) {
        self.init(
            activityId: row.activityId, date: row.date, startDate: row.startDate, name: row.name, sport: row.sport,
            distanceM: row.distanceM, movingTimeSec: row.movingTimeSec, elapsedTimeSec: row.elapsedTimeSec,
            vdot: row.vdot, score: row.score, isRace: row.isRace, reasons: row.reasons, detectedAt: row.detectedAt)
    }
}

/// Loads Today (IOS-041): reads the stored rows and the saved plan, hands them to the shared engine with the week's
/// streams one at a time, and returns the screen's text. Swift computes nothing (ADR 0012).
struct TodayLoader: Sendable {
    let store: StrideStore
    let preferences: SyncPreferences
    let clock: StrideClock
    /// Miles instead of kilometres (``UnitsSetting``).
    var imperial = false
    var engine: StrideEngine = .shared
    /// Where the check-in answer is kept; nil ignores it.
    var checkIns: CheckInStore?

    /// Today's report, in the display units, with the check-in's hold. Blocking: call it off the main thread.
    func load() throws -> TodayReport {
        var report = try session().report(imperial: imperial)
        report.checkIn = checkIns?.state(store.mode, clock: clock)
        return report
    }

    /// The morning notification's report for today (IOS-105, MVP-027), from the same session. Blocking.
    func morningReport() throws -> MorningReport {
        try session().morningReport(imperial: imperial)
    }

    /// The Today widget's snapshot and the Siri answer for today (IOS-092), from the same session. Blocking.
    func widget() throws -> TodayWidget {
        try session().widget(imperial: imperial)
    }

    /// The engine's Today session for the stored rows, with the week's streams added.
    private func session() throws -> TodayEngineSession {
        var inputs = TodayInputs(today: clock.today, now: clock.nowLocalISO, zone: clock.zone.identifier)
        inputs.activities = try store.activitiesChronological().map(RecordedActivity.init)
        inputs.loads = try store.activityLoads()
        inputs.profile = preferences.profile
        inputs.dailyLoads = try store.todayDailyLoads()
        inputs.wellness = try store.wellnessDays()
        inputs.races = try store.raceResults()
        inputs.raceOverrides = try store.raceVerdicts()
        // With or without a plan: the answer is the runner's, not the plan's.
        inputs.checkIn = checkIns?.text(store.mode)
        var plan: TrainingPlan?
        if let saved = try store.savedPlan() {
            plan = try TrainingPlan(json: saved.planJson)
            let progress = try store.planProgress(planId: saved.planId)
            inputs.progress = progress.entries
            inputs.progressOverrides = progress.overrides
            inputs.planState = saved.stateJson
        }
        let session = try engine.todaySession(inputs, plan: plan)
        for id in session.streamIds {
            if let streams = try store.streams(of: id) {
                session.addStreams(streams)
            }
        }
        return session
    }
}
