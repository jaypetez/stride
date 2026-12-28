import Foundation
import GRDB
import StrideEngine

/// The rows Fitness reads (Android `MetricsDao.allDailyLoads`, `WellnessDao`, `RaceDao`, the saved plan). Rows only:
/// the engine turns them into the Progress hub, the metric pages and the cards they reuse (ADR 0012).
extension StrideStore {
    /// The stored daily series, oldest first.
    func dailyLoadSeries() throws -> [StoredDailyLoad] {
        try read { db in
            try DailyLoadRecord.order(Column("date")).fetchAll(db).map { row in
                StoredDailyLoad(
                    date: row.date, load: row.load, ctl: row.ctl, atl: row.atl, tsb: row.tsb, acwr: row.acwr)
            }
        }
    }

    /// Every stored day of wellness (resting HR, HRV, sleep...), oldest first, as the engine reads it.
    func wellnessDays() throws -> [DailyWellness] {
        try read { db in
            try DailyWellnessRecord.order(Column("date")).fetchAll(db).map { row in
                DailyWellness(
                    date: row.date, restingHr: row.restingHr, hrvLastNightMs: row.hrvLastNightMs,
                    hrvWeeklyAvgMs: row.hrvWeeklyAvgMs, hrvStatus: row.hrvStatus, sleepSec: row.sleepSec,
                    sleepScore: row.sleepScore, stressAvg: row.stressAvg, bodyBatteryHigh: row.bodyBatteryHigh,
                    bodyBatteryLow: row.bodyBatteryLow, steps: row.steps, weightKg: row.weightKg, source: row.source)
            }
        }
    }

    /// Each run's stored easy / moderate / hard seconds (Android `MetricsDao.allIntensity`, NAV-005): the
    /// intensity tile reads them instead of every run's streams. A row stored before the split has none.
    func intensitySplits() throws -> [ActivityIntensity] {
        try read { db in
            try ActivityMetricsRecord.fetchAll(db).compactMap { row in
                guard let easy = row.easySec, let moderate = row.moderateSec, let hard = row.hardSec else { return nil }
                return ActivityIntensity(
                    activityId: row.activityId, easySec: easy, moderateSec: moderate, hardSec: hard)
            }
        }
    }

    /// The scorer's race results and the user's verdicts (Android `RaceDao.allResults`, `allOverrides`): the VDOT
    /// history's races (IOS-045).
    func raceRows() throws -> (results: [StoredRaceResult], overrides: [RaceVerdict]) {
        try read { db in
            let results = try RaceResultRecord.fetchAll(db).map(StoredRaceResult.init)
            let overrides = try RaceOverrideRecord.fetchAll(db).map {
                RaceVerdict(activityId: $0.activityId, verdict: $0.verdict)
            }
            return (results, overrides)
        }
    }
}

/// What one load of the Fitness tab read: the engine's metric tiles session (the hub and every metric page), the
/// Fitness session whose cards the metric pages reuse, the metric catalogue, and the runner's units.
struct ProgressSnapshot: Sendable {
    let metrics: MetricTilesSession
    let fitness: FitnessSession
    /// Every tile as of today, in catalogue (hub) order, with its line, and the hero's days; under ``hold``.
    let hub: ProgressHub
    /// What was kept of the check-ins when this was read, to tell whether a newer answer came since.
    let kept: KeptCheckIns
    /// What that and the saved plan leave of the day; the hub and the pages are under it.
    let hold: ProgressHold
    let weeks: WeeksOnPlanState
    /// The day all of it is as of.
    let today: String
    /// The catalogue: each metric's decimals and unit for the value text.
    let catalogue: [MetricId: MetricDefinition]
    /// Runs are stored but their daily loads are not computed yet (a sync in flight).
    let calculating: Bool
    /// The Garmin history backfill is still running: older runs are yet to arrive.
    let importingHistory: Bool
    let units: Units
}

/// Where Fitness gets its rows: the app's database (``AppServices/holder``), or a test's store.
struct FitnessSource: Sendable {
    /// The open store, or nil when there is none (every tile then shows its empty reason).
    let store: @Sendable () throws -> StrideStore?
    /// The runner's profile: its overrides feed the zones, its race goal the race estimate.
    let profile: @Sendable () -> RunnerProfile
    /// The kept check-ins, illness and pain. The one place Progress gets them from: a stop leaves no pace and no race
    /// time.
    let kept: @Sendable (StoreMode) -> KeptCheckIns
    let clock: StrideClock
    var engine: StrideEngine = .shared
    /// The log of the days they held or tired readings eased (#1311), for the pages about the past.
    var planDays: @Sendable (StoreMode) -> PlanDayLog = { _ in PlanDayLog(stored: nil) }

    /// The app's one database (``AppServices/holder``), the runner's profile and the launch's clock.
    static var live: FitnessSource {
        FitnessSource(
            store: { AppServices.holder?.current }, profile: { SyncPreferences().profile },
            kept: { CheckInStore.app.kept($0) }, clock: AppServices.clock,
            planDays: { CheckInStore.app.days($0) })
    }

    /// The answers to keep to now.
    func keptNow() throws -> KeptCheckIns {
        kept(try store()?.mode ?? .real)
    }

    /// What a load that starts now reads under.
    func revision() -> LoadRevision {
        let store = try? store()
        return LoadRevision(
            store: store, writes: store?.writes ?? 0, day: clock.today, zone: clock.zone.identifier, profile: profile(),
            kept: kept(store?.mode ?? .real))
    }

    /// Reads the rows and builds the engine's sessions. Blocking: call it off the main thread.
    func snapshot() throws -> ProgressSnapshot {
        let profile = profile()
        let kept = try keptNow()
        let rows = try store().map { try StoredRows($0) } ?? StoredRows()
        // Pain can also hold a day in the saved plan alone.
        let hold =
            rows.planUnreadable
            ? .stop
            : engine.progressHold(
                kept, plan: rows.plan, stateJson: rows.planState, today: clock.today, zone: clock.zone.identifier)
        let units: Units = profile.unitSystem == "IMPERIAL" ? .imperial : .metric
        let metrics = try engine.metricTilesSession(
            MetricTilesRequest(
                activities: rows.activities, profile: profile, dailyLoads: rows.dailyLoads, wellness: rows.wellness,
                today: clock.today, zone: clock.zone.identifier, raceResults: rows.raceResults,
                raceOverrides: rows.raceOverrides, intensity: rows.intensity, runsOnlyVolume: true,
                vdotInputs: rows.vdotInputs),
            plan: rows.plan)
        let fitness = try engine.fitnessSession(
            FitnessRequest(
                activities: rows.activities, profile: profile, dailyLoads: rows.dailyLoads,
                wellness: rows.wellness.map { RestingHrReading(date: $0.date, restingHr: $0.restingHr) },
                today: clock.today, zone: clock.zone.identifier, raceResults: rows.raceResults,
                raceOverrides: rows.raceOverrides, vdotInputs: rows.vdotInputs),
            plan: rows.plan)
        // One run's streams at a time, as the recompute reads them; a run both sessions read is read once.
        let fitnessIds = Set(fitness.zoneRunIds)
        let metricIds = Set(metrics.streamIds)
        for activityId in fitnessIds.union(metricIds).sorted() {
            // The slow part: a load that a newer one replaced stops here.
            try Task.checkCancellation()
            guard let streams = try rows.store?.streams(of: activityId) else { continue }
            if metricIds.contains(activityId) {
                metrics.addStreams(streams)
            }
            if fitnessIds.contains(activityId) {
                fitness.addStreams(streams)
            }
        }
        let catalogue = Dictionary(
            try engine.metricCatalogue().map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return ProgressSnapshot(
            metrics: metrics, fitness: fitness, hub: try metrics.hub(hold: hold), kept: kept,
            hold: hold, weeks: weeksOnPlan(rows, under: kept), today: clock.today, catalogue: catalogue,
            calculating: !rows.activities.isEmpty && rows.dailyLoads.isEmpty,
            importingHistory: rows.importingHistory, units: units)
    }

    private func weeksOnPlan(_ rows: StoredRows, under kept: KeptCheckIns) -> WeeksOnPlanState {
        if rows.planUnreadable { return .unreadable }
        var planRows = PlanAdaptRows()
        planRows.activities = rows.activities
        planRows.entries = rows.planEntries
        let request = PlanAdaptRequest(
            stateJson: rows.planState, rows: planRows, today: clock.today, now: clock.nowLocalISO,
            zone: clock.zone.identifier)
        return weeksOnPlan(PlanDayInput(plan: rows.plan, request: request), under: kept, rows.store?.mode ?? .real)
    }
}

/// The stored rows one load reads; empty without a store.
private struct StoredRows {
    var store: StrideStore?
    var activities: [RecordedActivity] = []
    var dailyLoads: [StoredDailyLoad] = []
    var wellness: [DailyWellness] = []
    var raceResults: [StoredRaceResult] = []
    var raceOverrides: [RaceVerdict] = []
    var vdotInputs = VdotUserInputs()
    var intensity: [ActivityIntensity] = []
    var plan: TrainingPlan?
    var planState: String?
    var planEntries: [ProgressRow] = []
    /// A plan is saved and cannot be read.
    var planUnreadable = false
    var importingHistory = false

    init() {}

    init(_ store: StrideStore) throws {
        self.store = store
        activities = try store.activitiesChronological().map(RecordedActivity.init)
        dailyLoads = try store.dailyLoadSeries()
        wellness = try store.wellnessDays()
        let races = try store.raceRows()
        raceResults = races.results
        raceOverrides = races.overrides
        vdotInputs = try store.vdotInputs()
        intensity = try store.intensitySplits()
        // The saved plan's goal and checkpoints feed the VDOT history and the race estimate, as Android's
        // InsightsRepository reads them; a plan the engine cannot read leaves them without a goal.
        let saved = try store.savedPlan()
        plan = saved.flatMap { try? TrainingPlan(json: $0.planJson) }
        planState = saved?.stateJson
        planEntries = try plan.map { try store.planProgress(planId: $0.id).entries } ?? []
        planUnreadable = saved != nil && plan == nil
        importingHistory = try store.syncState().map { !$0.backfillComplete } ?? false
    }
}
