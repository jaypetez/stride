import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The Today tests' data: the demo season after a sync with sync-recompute.json's plan saved (as `SyncParityTests`
/// builds it), today-screen.json, and fixed reports for the snapshot states.
enum TodayFixture {
    static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Today
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/today-screen.json")

    /// today-screen.json's output: `metric` and `imperial`.
    static func goldenOutput() throws -> [String: Any] {
        let root = try #require(
            try JSONSerialization.jsonObject(with: Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        return try #require(cases.first?["output"] as? [String: Any])
    }

    /// A store filled as a sync leaves it, with the preferences and clock that filled it.
    struct Synced {
        let store: StrideStore
        let preferences: SyncPreferences
        let clock: StrideClock
        let suite: String

        func cleanUp() {
            UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite)
        }
    }

    /// The demo season recomputed and matched to the saved plan, at sync-recompute.json's instant.
    static func demoAfterSync() throws -> Synced {
        let input = try SyncGolden.input()
        let today = try #require(input["today"] as? String)
        let now = try #require(input["now"] as? String)
        let instant = try #require(ISO8601DateFormatter().date(from: now))
        let clock = StrideClock.pinned(at: instant, zone: .gmt)
        let suite = "TodayFixture-\(UUID().uuidString)"
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        let store = try StrideStore.inMemory(.real)
        try DemoMode.load(into: store, today: today, fallbackZone: clock.zone)
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh()
        return Synced(store: store, preferences: preferences, clock: clock, suite: suite)
    }

    /// The demo-season report (metric), as the screen shows it.
    static func demoReport() throws -> TodayReport {
        let fixture = try demoAfterSync()
        defer { fixture.cleanUp() }
        return try TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock).load()
    }

    /// Reads `fixture` on the demo plan's race day (2027-01-31, 52 days after the demo day).
    static func raceDayLoader(_ fixture: Synced, checkIns: CheckInStore) -> TodayLoader {
        let clock = StrideClock.pinned(at: fixture.clock.now.addingTimeInterval(52 * 86_400), zone: .gmt)
        return TodayLoader(
            store: fixture.store, preferences: fixture.preferences, clock: clock, checkIns: checkIns)
    }

    /// Race day with a fever answered that morning: the race is held.
    static func heldRaceReport() throws -> TodayReport {
        let fixture = try demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let loader = raceDayLoader(fixture, checkIns: checkIns)
        try checkIns.answer(.systemic, fixture.store.mode, clock: loader.clock)
        return try loader.load()
    }

    /// The demo report with a quality session moved by low readiness, and low readiness (Android's
    /// `today_plan_deferred` and `today_readiness_low` screenshots).
    static func deferredReport() throws -> TodayReport {
        let report = try demoReport()
        let readiness = TodayReadinessSummary(
            score: 32, level: "LOW",
            reasons: [
                "Resting HR 55 bpm is 7 bpm above your 30-day baseline of 48 bpm.",
                "Form (TSB -18.40) is low: you are carrying fatigue.",
            ])
        let plan = TodayPlanSummary(
            sessions: ["Easy run (40 min)"], planned: ["Threshold: 4 × 6 min T"],
            deferredTitle: "Threshold: 4 × 6 min T", deferredTo: "2026-12-12", deferredWhy: readiness.reasons.first,
            reasons: ["Readiness is low today, so the threshold session moves to Saturday."], halted: false)
        return TodayReport(
            today: report.today, isEmpty: false, form: report.form, readiness: readiness,
            nextWorkout: report.nextWorkout, hasPlan: true, plan: plan, lastRun: report.lastRun, week: report.week,
            wellness: report.wellness)
    }

    /// A missing value as JSON null.
    private static func value(_ optional: Any?) -> Any { optional ?? NSNull() }

    /// A report as today-screen.json spells it.
    static func json(_ report: TodayReport) -> [String: Any] {
        let form = report.form
        return [
            "today": report.today,
            "isEmpty": report.isEmpty,
            "form": [
                "date": value(form.date), "tsb": value(form.tsb), "band": value(form.band), "ctl": value(form.ctl),
                "atl": value(form.atl),
            ] as [String: Any],
            "readiness": value(
                report.readiness.map { readiness -> [String: Any] in
                    ["score": readiness.score, "level": readiness.level, "reasons": readiness.reasons]
                }),
            "nextWorkout": value(report.nextWorkout.map(json)),
            "hasPlan": report.hasPlan,
            "plan": value(report.plan.map(json)),
            "lastRun": value(report.lastRun.map(json)),
            "week": json(report.week),
            "wellness": value(report.wellness.map(json)),
        ]
    }

    private static func json(_ workout: TodayWorkoutSummary) -> [String: Any] {
        [
            "typeName": workout.typeName, "title": workout.title, "description": workout.details,
            "targets": workout.targets.map { ["kind": $0.kind, "value": $0.value] },
            "rationale": workout.rationale,
        ]
    }

    private static func json(_ plan: TodayPlanSummary) -> [String: Any] {
        [
            "sessions": plan.sessions, "planned": plan.planned, "deferredTitle": value(plan.deferredTitle),
            "deferredTo": value(plan.deferredTo), "deferredWhy": value(plan.deferredWhy),
            "reasons": plan.reasons, "halted": plan.halted, "alreadyRun": plan.alreadyRun,
            "noRace": value(plan.noRace),
        ]
    }

    private static func json(_ run: TodayLastRunSummary) -> [String: Any] {
        [
            "activityId": run.activityId, "name": run.name, "startEpochSec": run.startEpochSec,
            "timeZone": value(run.timeZone), "distance": run.distance, "time": run.time,
            "pace": run.pace, "load": value(run.load),
        ]
    }

    private static func json(_ week: TodayWeekSummary) -> [String: Any] {
        let line = { (line: TodayWeekLine) -> [String: String] in
            ["current": line.current, "previous": line.previous, "change": line.change]
        }
        return [
            "distanceUnit": week.distanceUnit, "distance": line(week.distance), "time": line(week.time),
            "load": line(week.load), "runs": line(week.runs),
        ]
    }

    private static func json(_ wellness: TodayWellnessSummary) -> [String: Any] {
        [
            "date": wellness.date,
            "tiles": wellness.items.map { item -> [String: Any] in
                ["kind": item.kind, "value": item.value, "caption": value(item.caption)]
            },
        ]
    }
}
