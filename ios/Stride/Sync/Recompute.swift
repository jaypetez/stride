import Foundation
import StrideEngine

extension StrideClock {
    /// The current instant as ISO-8601 in UTC (`2026-12-10T12:00:00Z`), for values that are only timestamps.
    var nowISO: String { now.formatted(Date.ISO8601FormatStyle()) }

    /// The current instant as ISO-8601 in ``zone`` (`2026-12-10T22:00:00-08:00`; `Z` in UTC; Android `nowLocalIso`).
    /// The engine reads the day as its first ten characters, which in UTC is tomorrow on an evening in America and
    /// yesterday on a morning in New Zealand (#1181).
    var nowLocalISO: String {
        now.formatted(Date.ISO8601FormatStyle(timeZoneSeparator: .colon, timeZone: zone))
    }
}

/// Recomputes per-activity metrics, the daily load / PMC / ACWR series, best efforts and races after data changes,
/// with the shared engine (IOS-032; Android `ScienceMetricsRecomputer`, whose pipeline is the same core:shared
/// `MetricsPass`). Swift only loads rows, hands them to the engine one activity at a time and stores the result.
struct MetricsRecomputer: Sendable {
    let store: StrideStore
    let preferences: SyncPreferences
    let clock: StrideClock
    var engine: StrideEngine = .shared

    /// - Parameters:
    ///   - changed: activities that are new or changed; nil recomputes everything.
    ///   - from: the earliest date whose daily load may have changed; nil rewrites the whole series.
    func recompute(changed: Set<Int64>?, from: String?) throws {
        // A recalibrated anchor changes the anchors hash, so rebuild once more with it (the second pass is stable).
        if try pass(changed: changed, from: from) {
            _ = try pass(changed: nil, from: nil)
        }
    }

    /// One pass; true when it stored a recalibrated anchor in the profile.
    private func pass(changed: Set<Int64>?, from: String?) throws -> Bool {
        let rows = try store.activitiesChronological()
        if rows.isEmpty {
            try store.clearDailyLoads()
            return false
        }
        let session = try engine.metricsSession(
            MetricsPassRequest(
                activities: rows.map(RecordedActivity.init), profile: preferences.profile,
                stored: try store.storedMetricsRefs(), changedActivityIds: changed.map { $0.sorted() }, fromDate: from,
                today: clock.today, now: clock.nowLocalISO, zone: clock.zone.identifier))
        let withStreams = Set(rows.filter(\.hasStreams).map(\.id))
        // One activity's streams at a time, so a full rebuild never holds every stream in memory.
        let computed = try session.toComputeIds.map { id in
            let streams = try withStreams.contains(id) ? store.streams(of: id) : nil
            return try session.compute(activityId: id, streams: streams)
        }
        let outcome = try session.finish(computed, overrides: try store.raceVerdicts())
        try store.saveMetrics(outcome)
        // Demo data never rewrites the runner's own profile.
        guard let anchors = outcome.anchors, store.mode == .real else { return false }
        preferences.profile = preferences.profile.recalibrated(anchors)
        return true
    }
}

/// Re-matches the saved plan's sessions to the stored runs after a sync (PLAN-062; Android `PlanProgressRepository`),
/// with the shared engine's matcher. Idempotent: an unchanged result writes nothing.
struct PlanProgressRefresher: Sendable {
    let store: StrideStore
    let preferences: SyncPreferences
    let clock: StrideClock
    var engine: StrideEngine = .shared

    /// The stored progress after matching; nil without a saved plan. `extra` is the user's new mark on a session
    /// (done, skipped or unlink, PLAN-064): it replaces any stored one and beats the matcher at every later sync.
    @discardableResult
    func refresh(extra: ProgressOverrideRow? = nil) throws -> ProgressRows? {
        guard let saved = try store.savedPlan() else { return nil }
        let plan = try TrainingPlan(json: saved.planJson)
        let activities = try store.activitiesChronological().map(RecordedActivity.init)
        let matcher = try engine.planMatchSession(
            plan: plan,
            request: PlanMatcherRequest(
                activities: activities, profile: preferences.profile, today: clock.today, zone: clock.zone.identifier))
        for id in matcher.candidateIdsWithStreams {
            if let streams = try store.streams(of: id) {
                matcher.addStreams(streams)
            }
        }
        let stored = try store.planProgress(planId: saved.planId)
        let matched = try matcher.match(
            entries: stored.entries, overrides: stored.overrides, asOf: clock.nowLocalISO, extra: extra)
        let next = ProgressRows(
            entries: matched.entries, overrides: matched.overrides.sorted { $0.sessionKey < $1.sessionKey })
        if next != stored {
            try store.replacePlanProgress(planId: saved.planId, with: next)
        }
        return next
    }
}

/// The plan adaptation loop that runs after plan progress (PLAN-063: VDOT checkpoint, breaks, readiness). The app's
/// sync runs ``PlanAdaptationRunner`` (IOS-047); tests may run ``NoPlanAdaptation``.
protocol PlanAdapting: Sendable {
    func afterSync(store: StrideStore) throws
}

/// No adaptation: the saved plan is left as it is.
struct NoPlanAdaptation: PlanAdapting {
    func afterSync(store: StrideStore) throws {}
}
