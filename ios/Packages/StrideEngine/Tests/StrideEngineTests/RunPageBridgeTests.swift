import Foundation
import StrideEngine
import Testing

/// The run page (IOS-130) over the synced demo season: run-detail-screen.json, execution.json and run-page.json through the
/// facade. core:shared writes the first and the last from the same rows, and Android's parity tests hold its page to them.
@Suite struct RunPageBridgeTests {
    let engine = StrideEngine.shared

    /// sync-recompute.json's rows with its plan and the demo runs.
    struct Season {
        let plan: TrainingPlan
        let planJson: String
        let zone: String
        let runs: [Int64: DemoActivity]
        let progress: [ProgressRow]
        let metrics: [Int64: [String: Any]]

        init() throws {
            let sync = try #require(try Golden.cases("sync-recompute.json").first)
            let output = try #require(sync.output as? [String: Any])
            planJson = try sync.json("plan")
            plan = try TrainingPlan(json: planJson)
            zone = try #require(sync.string("zone"))
            let demo = try StrideEngine.shared.demoSeason(today: try #require(sync.string("today")))
            runs = Dictionary(uniqueKeysWithValues: demo.activities.map { ($0.activity.id, $0) })
            let rows = try Golden.text(try #require(output["planProgress"]))
            progress = try JSONDecoder().decode([ProgressRow].self, from: Data(rows.utf8))
            let stored = try #require(output["activityMetrics"] as? [[String: Any]])
            metrics = Dictionary(
                uniqueKeysWithValues: stored.compactMap { row in
                    (row["activityId"] as? NSNumber).map { ($0.int64Value, row) }
                })
        }

        func run(_ id: Int64) throws -> DemoActivity { try #require(runs[id]) }

        /// The streams as the store keeps them.
        func streams(_ id: Int64) throws -> ActivityStreams? { try run(id).streams.map(SyncBridgeTests.float32) }

        func request(_ id: Int64) throws -> RunPageRequest {
            let run = try run(id)
            var request = RunPageRequest(activity: run.activity, zone: zone)
            request.laps = run.laps
            request.progress = progress
            request.resting = false
            if let row = metrics[id] {
                func number(_ key: String) -> Double? { (row[key] as? NSNumber)?.doubleValue }
                request.metrics = RunPageMetrics(
                    load: try #require(number("load")), method: try #require(row["loadMethod"] as? String),
                    intensityFactor: number("intensityFactor"), efficiencyFactor: number("efficiencyFactor"),
                    decouplingPct: number("decouplingPct"), hrZoneSeconds: row["hrZoneSeconds"] as? String)
            }
            return request
        }
    }

    private func id(_ c: GoldenCase) throws -> Int64 {
        try #require(c.input["activityId"] as? NSNumber).int64Value
    }

    private static func decode<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        try JSONDecoder().decode(type, from: Data(json.utf8))
    }

    @Test func runDetailScreenGoldenMatches() throws {
        let season = try Season()
        let checked = try Golden.replay(
            "run-detail-screen.json",
            [
                "runDetailModel": { c in
                    let id = try id(c)
                    var plan: TrainingPlan? = season.plan
                    var streams: ActivityStreams?
                    var request: RunPageRequest
                    if season.runs[id] == nil {
                        // The one run that is not in the demo: the plan's first faster session, run step by step.
                        let faster = try EngineFixtures.fasterSession(planJson: season.planJson, zone: season.zone)
                        let activity = try Self.decode(RecordedActivity.self, faster.activityJson)
                        #expect(activity.id == id)
                        request = RunPageRequest(activity: activity, zone: season.zone)
                        request.progress = try Self.decode([ProgressRow].self, faster.progressJson)
                        request.feel = try Self.decode(RunFeel.self, faster.feelJson)
                        request.resting = false
                        streams = try Self.decode(ActivityStreams.self, faster.streamsJson)
                    } else {
                        request = try season.request(id)
                        streams = try season.streams(id)
                    }
                    if c.name.contains("totals only") {
                        request.laps = []
                        request.progress = []
                        plan = nil
                        streams = nil
                    }
                    request.imperial = c.string("units") == "imperial"
                    return try Golden.tree(try engine.runPage(request, plan: plan, streams: streams).detail)
                }
            ])
        #expect(checked == 5)
    }

    /// Each session against what was run, as the page words it.
    @Test func executionGoldenMatches() throws {
        let checked = try Golden.replay(
            "execution.json",
            [
                "executionReport": { c in
                    let report = try EngineFixtures.executionReport(
                        session: try c.json("session"), activity: try c.json("activity"), options: try c.json("options")
                    )
                    return try report.map(Golden.parse) ?? NSNull()
                }
            ])
        #expect(checked == 36)
    }

    @Test func runPageGoldenMatches() throws {
        let season = try Season()
        let checked = try Golden.replay(
            "run-page.json",
            [
                "runPage": { c in
                    let every = try #require(c.input["every"] as? Int)
                    var page = try engine.runPage(
                        try request(c, season), plan: season.plan, streams: try streams(c, season),
                        past: try past(c))
                    for index in page.traces.indices {
                        page.traces[index].values = Self.thinned(page.traces[index].values, every)
                        page.traces[index].texts = Self.thinned(page.traces[index].texts, every)
                    }
                    page.moments = Self.thinned(page.moments, every)
                    page.silhouette = Self.thinned(page.silhouette, every)
                    return try Golden.tree(page)
                },
                "runPageRoute": { c in
                    let every = try #require(c.input["every"] as? Int)
                    guard c.input["treadmill"] as? Bool != true,
                        let route = try route(try request(c, season), season)
                    else { return NSNull() }
                    return [
                        "points": route.layers.geometry.points.count, "bands": route.layers.bands,
                        "markers": route.layers.markers.count, "heroMarkers": route.hero.markers.map(\.label),
                        "positions": Self.thinned(route.positions, every).map { point -> Any in
                            point.map { ["lat": $0.lat, "lng": $0.lng] as Any } ?? NSNull()
                        },
                    ] as [String: Any]
                },
            ])
        #expect(checked == 16)
    }

    private func request(_ c: GoldenCase, _ season: Season) throws -> RunPageRequest {
        var request = try season.request(try id(c))
        request.imperial = try #require(c.input["imperial"] as? Bool)
        request.trimMetres = try #require(c.input["trimMetres"] as? Int)
        request.vdot = c.double("vdot")
        request.resting = try #require(c.input["resting"] as? Bool)
        request.isRace = try #require(c.input["race"] as? Bool)
        if c.input["treadmill"] as? Bool == true { request.activity = Self.onATreadmill(request.activity) }
        return request
    }

    /// The log of the plan's days, for the cases that have one.
    private func past(_ c: GoldenCase) throws -> PlanPast? {
        guard let log = c.string("log") else { return nil }
        return PlanPast(
            kept: KeptCheckIns(stored: nil), log: PlanDayLog(stored: log), today: try #require(c.string("today")))
    }

    /// A treadmill's run has no route and no climb.
    private static func onATreadmill(_ run: RecordedActivity) -> RecordedActivity {
        RecordedActivity(
            id: run.id, name: run.name, sport: "TREADMILL_RUN", startEpochSec: run.startEpochSec,
            timeZone: run.timeZone, durationSec: run.durationSec, movingTimeSec: run.movingTimeSec,
            distanceM: run.distanceM, elevationGainM: nil, avgHr: run.avgHr, maxHr: run.maxHr,
            avgSpeedMps: run.avgSpeedMps, maxSpeedMps: run.maxSpeedMps, avgCadenceSpm: run.avgCadenceSpm,
            calories: run.calories, source: run.source, hasStreams: run.hasStreams, isRaceFlagged: run.isRaceFlagged)
    }

    private func streams(_ c: GoldenCase, _ season: Season) throws -> ActivityStreams? {
        let streams = try season.streams(try id(c))
        guard c.input["treadmill"] as? Bool == true, let streams else { return streams }
        return ActivityStreams(
            activityId: streams.activityId, timeSec: streams.timeSec, heartRate: streams.heartRate,
            speedMps: streams.speedMps, distanceM: streams.distanceM, altitudeM: nil, cadenceSpm: streams.cadenceSpm)
    }

    private func route(_ request: RunPageRequest, _ season: Season) throws -> RunPageRoute? {
        let id = request.activity.id
        guard let line = try season.run(id).route else { return nil }
        return try engine.runPageRoute(
            request, polyline: line, timeSec: nil, distanceM: nil, streams: try season.streams(id))
    }

    private static func thinned<T>(_ values: [T], _ every: Int) -> [T] {
        values.enumerated().filter { $0.offset.isMultiple(of: every) }.map(\.element)
    }

    /// Hiding the start and finish hides them from the moving mark too.
    @Test func theSpotStaysOnTheShownLine() throws {
        let season = try Season()
        let routed = season.runs.values.filter { $0.route != nil && $0.streams != nil && $0.activity.distanceM > 0 }
        let longest = try #require(routed.max { $0.activity.distanceM < $1.activity.distanceM })
        var request = try season.request(longest.activity.id)
        let page = try engine.runPage(request, plan: season.plan, streams: try season.streams(longest.activity.id))
        let all = try #require(try route(request, season))
        #expect(all.positions.count == page.moments.count)
        request.trimMetres = 1000
        let trimmed = try #require(try route(request, season))
        #expect(trimmed.positions.count == all.positions.count)
        #expect(trimmed.positions.first == .some(nil) && trimmed.positions.last == .some(nil))

        let spots = try engine.runSpots(trimmed, width: 72, height: 72, padding: 8)
        #expect(spots.map { $0 == nil } == trimmed.positions.map { $0 == nil })
        #expect(spots.compactMap { $0 }.allSatisfy { (0...72).contains($0.across) && (0...72).contains($0.down) })
    }

    @Test func theTimedRouteIsDrawnInItsPaceBands() throws {
        let season = try Season()
        let run = try #require(season.runs.values.filter { $0.route != nil }.min { $0.activity.id < $1.activity.id })
        let line = try #require(run.route)
        let points = try engine.decodeRoute(line)
        var seconds: [Double] = [0]
        for index in 1..<points.count {
            let middle = (points.count / 3..<points.count * 2 / 3).contains(index)
            seconds.append(seconds[index - 1] + (middle ? 24 : 36))
        }
        var request = try season.request(run.activity.id)
        request.vdot = 50
        let route = try #require(
            try engine.runPageRoute(
                request, polyline: line, timeSec: seconds, distanceM: points.indices.map { Double($0) * 100 },
                streams: nil))
        let layers = route.layers
        #expect(layers.geometry.points.count == points.count && layers.markers.first?.label == "1")
        #expect(layers.segments.count >= 2 && Set(layers.segments.map(\.band)) == Set(layers.bands))
        #expect(route.hero.markers.count <= 5 && route.positions.isEmpty)
        let drawing = try engine.routeLayersDrawing(layers, width: 300, height: 400, padding: 16)
        #expect(drawing.segments.map(\.band) == layers.segments.map(\.band))
        #expect(drawing.markers?.xs.count == layers.markers.count)
        #expect(drawing.line.xs.allSatisfy { (0...300).contains($0) })

        request.trimMetres = 1_000_000
        let hidden = try engine.runPageRoute(request, polyline: line, timeSec: nil, distanceM: nil, streams: nil)
        #expect(hidden == nil)
    }

    /// `plan` with days nobody can place.
    private static func undated(_ plan: TrainingPlan) throws -> TrainingPlan {
        var root = try #require(try Golden.tree(plan) as? [String: Any])
        root["startDate"] = "never"
        let weeks = try #require(root["weeks"] as? [[String: Any]])
        root["weeks"] = try weeks.map { week in
            var week = week
            week["days"] = try #require(week["days"] as? [[String: Any]]).map { $0.filter { $0.key != "date" } }
            return week
        }
        return try TrainingPlan(json: try Golden.text(root))
    }

    /// A day that rests, that is stopped or that cannot be read has no advice for the next runs.
    @Test func adviceNeedsADayThatTrains() throws {
        let fixture = try DayBridgeTests.Fixture()
        let today = "2026-12-10"
        let nothing = KeptCheckIns(stored: nil)
        func day(_ kept: KeptCheckIns) -> EngineDay {
            engine.day(fixture.request(today), plan: fixture.plan, kept: kept, units: .metric)
        }
        #expect(!day(nothing).isResting)
        #expect(day(nothing).currentVdot != nil)
        let stop = try engine.illnessAnswered(nothing, symptom: .cardiac, today: today, at: 0)
        #expect(day(stop).isResting)
        #expect(day(KeptCheckIns(stored: "not a check-in")).isResting)

        // The plan can be read, but not what it has for today: Today shows a stop, so there is no advice here either.
        let undated = try Self.undated(fixture.plan)
        let lost = engine.day(fixture.request(today), plan: undated, kept: nothing, units: .metric)
        #expect(lost.report.answer.kind == .halted)
        #expect(!lost.streamIds.isEmpty && lost.isResting)
    }
}
