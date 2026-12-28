import Foundation
import GRDB
import StrideEngine
import Synchronization

/// What the coach explains (Android `CoachSubject`).
enum CoachSubject: String, CaseIterable, Sendable {
    case activity
    case trend
    case plan
    /// One Progress metric's page (NAV-033), only offered when the coach was opened from one.
    case metric
}

/// The Progress metric page the coach explains (NAV-033): the metric and the range the page shows.
struct CoachMetric: Hashable, Sendable {
    let id: MetricId
    let range: MetricRange

    /// `range` defaults to the metric page's own default (`ProgressModel.defaultRange`).
    init(id: MetricId, range: MetricRange = .threeMonths) {
        self.id = id
        self.range = range
    }

    /// From a route's text: nil without an id or for one the engine does not know; an unknown range is the default.
    init?(id: String?, range: String?) {
        guard let metric = id.flatMap(MetricId.init(rawValue:)) else { return nil }
        self.init(id: metric, range: range.flatMap(MetricRange.init(rawValue:)) ?? .threeMonths)
    }
}

/// The FACTS for one subject: the JSON that is sent, and the "What Stride sends" lines the engine made from that same
/// JSON. Both come from the shared engine (IOS-013, IOS-051), so the list shows exactly what the request carries.
struct CoachFacts: Equatable, Sendable {
    let json: String
    let lines: [CoachFactLine]

    init(json: String, engine: StrideEngine = .shared) throws {
        self.json = json
        lines = try engine.coachFactLines(factsJson: json)
    }
}

/// Where the coach's facts come from (Android `CoachFactsSource`); faked in tests.
protocol CoachFactsSource: Sendable {
    /// The facts for `subject`, or nil when there is nothing to explain yet.
    func facts(for subject: CoachSubject, activityId: Int64?) async throws -> CoachFacts?
    /// The facts of one metric's page, or nil when the metric has no value to explain yet.
    func facts(for metric: CoachMetric) async throws -> CoachFacts?
    /// Set while a check-in stops training: nothing is sent or shown for any subject, only this message.
    func safetyStop() -> CoachSafetyStop?
}

/// The safety message that stands in for the coach while a check-in stops training (Android `SafetyStop`).
struct CoachSafetyStop: Equatable, Sendable {
    let messages: [String]
    /// The answer could not be read, so it may have been a warning sign.
    let unreadable: Bool
}

extension CoachFactsSource {
    func facts(for metric: CoachMetric) async throws -> CoachFacts? { nil }
    func safetyStop() -> CoachSafetyStop? { nil }
}

/// The facts from the on-device store (the demo season or synced Garmin data): the engine builds every value.
///
/// Only Garmin and demo rows exist in the store (the engine's `DataSource`), so no Strava data can reach the coach:
/// Strava's API terms forbid sending it to an AI model. Laps, streams, GPS and FIT data are never read here.
struct StoreCoachFactsSource: CoachFactsSource {
    let holder: StoreHolder
    let clock: StrideClock
    var engine: StrideEngine = .shared
    var units: @Sendable () -> Units = { .metric }
    /// Where the check-in answers are kept: the plan facts keep to their holds and never name them. Nil ignores them.
    var checkIns: CheckInStore?
    /// The runner's profile, which today is worked out with.
    var preferences = SyncPreferences()
    private let stops = PainStopMemory()
    /// The rows the metric pages read (NAV-033); without it the coach has no metric facts.
    var progress: FitnessSource?

    func facts(for subject: CoachSubject, activityId: Int64?) async throws -> CoachFacts? {
        let json: String?
        switch subject {
        case .activity:
            json = try activityId.flatMap(activityFacts)
        case .trend:
            json = try trendFacts()
        case .plan:
            json = try planFacts()
        case .metric:
            json = nil  // a metric's facts need the metric: `facts(for: CoachMetric)`
        }
        return try json.map { try CoachFacts(json: $0, engine: engine) }
    }

    /// The page's own numbers (core:shared `buildMetricFacts`), in the units the page shows them in.
    func facts(for metric: CoachMetric) async throws -> CoachFacts? {
        guard let progress else { return nil }
        let snapshot = try progress.snapshot()
        let detail = try snapshot.metrics.detail(metric.id, range: metric.range)
        guard detail.headline.value != nil else { return nil }
        let json = try snapshot.metrics.coachFacts(metric.id, range: metric.range, units: snapshot.units)
        return try CoachFacts(json: json, engine: engine)
    }

    private func activityFacts(_ id: Int64) throws -> String? {
        let rows = try holder.current.read { db -> (ActivityRecord, ActivityMetricsRecord?)? in
            guard let activity = try ActivityRecord.fetchOne(db, key: id) else { return nil }
            return (activity, try ActivityMetricsRecord.fetchOne(db, key: id))
        }
        guard case (let activity, let metrics)? = rows else { return nil }
        return try engine.coachActivityFacts(
            activityJson: Self.json(activity), metricsJson: try metrics.map { try Self.json(EngineMetrics($0)) },
            units: units(), zone: clock.zone.identifier)
    }

    private func trendFacts() throws -> String? {
        let today = clock.today
        // Every row from 15 days back: a superset of this and last calendar week, which the engine picks out.
        let from = StoreDates.day(of: clock.now.addingTimeInterval(-15 * 86_400), in: clock.zone)
        let request = try holder.current.read { db in
            let loads = try DailyLoadRecord.order(Column("date")).fetchAll(db)
            let activities = try ActivityRecord.filter(Column("local_date") >= from).fetchAll(db)
            let metrics = try ActivityMetricsRecord.filter(activities.map(\.id).contains(Column("activity_id")))
                .fetchAll(db)
            let loadById = Dictionary(metrics.map { ($0.activityId, $0.load) }, uniquingKeysWith: { first, _ in first })
            return TrendRequest(
                today: today, dailyLoads: loads,
                activities: activities.map { TrendRequest.Activity($0, load: loadById[$0.id]) })
        }
        guard let inputs = try engine.coachTrendInputs(requestJson: Self.json(request)) else { return nil }
        // The current VDOT joins the trend facts with the VDOT resolver (Fitness), as on Android.
        return try engine.coachTrendFacts(inputsJson: inputs, vdot: nil, units: units())
    }

    private func planFacts() throws -> String? {
        try today().day().coachPlanFacts
    }

    private func today() -> TodayLoader {
        TodayLoader(
            store: holder.current, preferences: preferences, clock: clock, imperial: units() == .imperial,
            engine: engine, checkIns: checkIns)
    }

    /// The words Today says for a stop, or the request to check in again when an answer cannot be read. The days
    /// stopped for pain in the saved plan count too.
    func safetyStop() -> CoachSafetyStop? {
        guard let checkIns else { return nil }
        let mode = holder.current.mode
        let kept = checkIns.kept(mode)
        let checkIn = engine.checkInSummary(kept, today: clock.today)
        if checkIn.unreadable { return CoachSafetyStop(messages: [PlanAdaptText.holdUnreadable], unreadable: true) }
        if checkIn.needsClearance {
            return CoachSafetyStop(
                messages: engine.checkInWithoutPlan(kept.checkIn, today: clock.today).reasons, unreadable: false)
        }
        let plan = try? holder.current.savedPlan()
        // It is asked before and after every request, so the day is worked out once for the same answers and plan.
        return stops.value(for: PainStopMemory.Key(mode: mode, kept: kept, plan: plan, today: clock.today)) {
            painStop(checkIn)
        }
    }

    /// The stop for pain with the saved plan, or by the answers alone when the day cannot be read.
    private func painStop(_ answers: CheckInSummary) -> CoachSafetyStop? {
        let report = try? today().load().report
        let checkIn = report?.checkIn ?? answers
        if checkIn.painUnreadable {
            return CoachSafetyStop(messages: [CheckInText.painUnreadable], unreadable: true)
        }
        guard checkIn.painPhase == .stopped else { return nil }
        let messages = checkIn.planUnreadable ? [] : report?.answer.messages ?? []
        return CoachSafetyStop(messages: messages.isEmpty ? [CheckInText.painStopped] : messages, unreadable: false)
    }

    private static func json<T: Encodable>(_ value: T) throws -> String {
        String(bytes: try JSONEncoder().encode(value), encoding: .utf8) ?? ""
    }
}

/// A stored metrics row in the engine's `ActivityMetrics` shape: the zone seconds column is a comma-separated list
/// in the store (Android `Repositories.kt`), a list in the engine. Values are copied, never computed.
private struct EngineMetrics: Encodable {
    let activityId: Int64
    let load: Double
    let loadMethod: String
    let ngpMps: Double?
    let intensityFactor: Double?
    let trimp: Double?
    let hrZoneSeconds: [Double]?
    let efficiencyFactor: Double?
    let decouplingPct: Double?
    let vdot: Double?

    init(_ row: ActivityMetricsRecord) {
        activityId = row.activityId
        load = row.load
        // The store's word in the engine's spelling, as Android's `ActivityMetricsEntity.toModel()` reads it.
        loadMethod =
            switch row.loadMethod {
            case "rtss": "RTSS"
            case "trimp": "TRIMP"
            default: "DURATION"
            }
        ngpMps = row.ngpMps
        intensityFactor = row.intensityFactor
        trimp = row.trimp
        // Android writes "120.0,1500.0,…"; brackets and spaces are tolerated.
        hrZoneSeconds = row.hrZoneSeconds.map { text in
            text.split { ",[] ".contains($0) }.compactMap { Double(String($0)) }
        }
        efficiencyFactor = row.efficiencyFactor
        decouplingPct = row.decouplingPct
        vdot = row.vdot
    }
}

/// core:shared `TrendRequest`: the daily load rows and the recent activities with their stored load.
private struct TrendRequest: Encodable {
    struct Activity: Encodable {
        let localDate: String
        let sport: String
        let distanceM: Double
        let durationSec: Double
        let movingTimeSec: Double?
        let load: Double?

        init(_ row: ActivityRecord, load: Double?) {
            localDate = row.localDate
            sport = row.sport
            distanceM = row.distanceM
            durationSec = row.durationSec
            movingTimeSec = row.movingTimeSec
            self.load = load
        }
    }

    let today: String
    let dailyLoads: [DailyLoadRecord]
    let activities: [Activity]
}

/// The last stop for pain that was worked out, and for what.
private final class PainStopMemory: Sendable {
    struct Key: Equatable, Sendable {
        let mode: StoreMode
        let kept: KeptCheckIns
        let plan: SavedPlanRecord?
        let today: String
    }

    private let last = Mutex<(key: Key, stop: CoachSafetyStop?)?>(nil)

    func value(for key: Key, _ work: () -> CoachSafetyStop?) -> CoachSafetyStop? {
        if let known = last.withLock({ $0 }), known.key == key { return known.stop }
        let stop = work()
        last.withLock { $0 = (key, stop) }
        return stop
    }
}
