import Foundation
import GRDB
import StrideEngine

/// One activity as its page shows it: the engine's page and route, and the start in the phone's own words.
struct RunDetailModel: Sendable, Equatable, Identifiable {
    let page: RunPage
    /// Nil without GPS, and when "Hide start and finish" leaves nothing to draw.
    let route: RouteModel?
    /// "Sun 1 Nov · 07:05 · Run", in the activity's own zone.
    let when: String

    var id: Int64 { page.activityId }
}

/// The run's route for the top of its page, the small one beside the charts and the full-screen map.
struct RouteModel: Sendable, Equatable {
    let page: RunPageRoute
    let small: SmallRoute
    /// The markers' unit, for the map's key.
    let units: Units

    var layers: RouteLayers { page.layers }

    /// The place on the shown line at drawn moment `index`.
    func position(at index: Int?) -> RoutePoint? {
        guard let index, page.positions.indices.contains(index) else { return nil }
        return page.positions[index]
    }
}

/// The route in a small box with the place of each drawn moment on it, ready to draw.
struct SmallRoute: Sendable, Equatable {
    static let side: Double = 72
    static let padding: Double = 8

    let line: RouteDrawing
    let spots: [SpotPlace?]
}

extension RunsLoader {
    /// One activity's page, or nil when it is no longer in the store. Blocking: `NewestLoad` calls it off the main
    /// thread, so the charts' points are ready before the page is drawn.
    static func detail(
        activityId: Int64, context: RunsContext, engine: StrideEngine = .shared
    ) throws -> RunDetailModel? {
        guard let store = context.store(), let rows = try store.read({ try RunRows($0, activityId) }) else {
            return nil
        }
        let units = context.units()
        // A plan that cannot be read only costs the session, not the run.
        let plan = try store.savedPlan().flatMap { try? TrainingPlan(json: $0.planJson) }
        var request = try rows.request(zone: context.zone.identifier, engine: engine)
        request.progress = try plan.map { try store.planProgress(planId: $0.id).entries } ?? []
        request.trimMetres = context.trimMetres()
        request.imperial = units == .imperial
        var past = context.past(store.mode)
        // Until today is known, nothing is said about the next runs and the pace colours are left out.
        if let day = try? today(store, context: context, engine: engine) {
            request.resting = day.isResting
            request.vdot = day.currentVdot
            // The page can be opened before Today noted what today asks.
            past = PlanPast(kept: past.kept, log: day.noted(past.log), today: past.today)
        }
        let streams = try store.streams(of: activityId)
        let page = try engine.runPage(request, plan: plan, streams: streams, past: past)
        let when = dayTime(page.startEpochSec, zone: page.timeZone, context: context)
        return RunDetailModel(
            page: page, route: try route(rows.route, request, streams: streams, units: units, engine: engine),
            when: "\(when) · \(page.sportLabel)")
    }

    private static func today(_ store: StrideStore, context: RunsContext, engine: StrideEngine) throws -> EngineDay {
        try TodayLoader(
            store: store, preferences: context.preferences, clock: context.clock,
            imperial: context.units() == .imperial, engine: engine, checkIns: context.checkIns
        ).day()
    }

    private static func route(
        _ record: RouteRecord?, _ request: RunPageRequest, streams: ActivityStreams?, units: Units,
        engine: StrideEngine
    ) throws -> RouteModel? {
        guard let record,
            let route = try engine.runPageRoute(
                request, polyline: record.polyline, timeSec: record.timeSec.map(StreamCodec.decode),
                distanceM: record.distanceM.map(StreamCodec.decode), streams: streams)
        else { return nil }
        let (side, padding) = (SmallRoute.side, SmallRoute.padding)
        let drawing = try engine.routeLayersDrawing(route.layers, width: side, height: side, padding: padding)
        let spots = try engine.runSpots(route, width: side, height: side, padding: padding)
        return RouteModel(page: route, small: SmallRoute(line: drawing.line, spots: spots), units: units)
    }
}

/// What the store has of one activity, besides its streams and the plan.
private struct RunRows: Sendable {
    let activity: ActivityRecord
    let metrics: ActivityMetricsRecord?
    let laps: [LapRecord]
    let route: RouteRecord?
    let conditions: RaceConditionsRecord?
    let race: RaceResultRecord?
    let verdict: RaceOverrideRecord?

    init?(_ db: Database, _ id: Int64) throws {
        guard let activity = try ActivityRecord.fetchOne(db, key: id) else { return nil }
        self.activity = activity
        metrics = try ActivityMetricsRecord.fetchOne(db, key: id)
        laps = try LapRecord.filter(Column("activity_id") == id).order(Column("lap_index")).fetchAll(db)
        route = try RouteRecord.fetchOne(db, key: id)
        conditions = try RaceConditionsRecord.fetchOne(db, key: id)
        race = try RaceResultRecord.fetchOne(db, key: id)
        verdict = try RaceOverrideRecord.fetchOne(db, key: id)
    }

    /// How the run felt is not in it: the page's own card reads that.
    func request(zone: String, engine: StrideEngine) throws -> RunPageRequest {
        var request = RunPageRequest(activity: RecordedActivity(activity), zone: zone)
        request.metrics = metrics.map {
            RunPageMetrics(
                load: $0.load, method: $0.loadMethod, intensityFactor: $0.intensityFactor,
                efficiencyFactor: $0.efficiencyFactor, decouplingPct: $0.decouplingPct, hrZoneSeconds: $0.hrZoneSeconds)
        }
        request.laps = laps.map { Lap($0) }
        request.conditions = conditions.map {
            RaceConditions(altitudeM: $0.altitudeM, tempC: $0.tempC, dewPointC: $0.dewPointC)
        }
        let races = try engine.raceActivityIds(
            results: race.map { [RaceFlag(activityId: $0.activityId, isRace: $0.isRace)] } ?? [],
            overrides: verdict.map { [RaceVerdict(activityId: $0.activityId, verdict: $0.verdict)] } ?? [])
        request.isRace = races.contains(activity.id)
        return request
    }
}
