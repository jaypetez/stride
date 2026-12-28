import Foundation
import StrideEngine
import Testing

/// The Progress hub (NAV-002): the synced demo season through `metricTilesSession` reproduces
/// metric-tiles-screen.json, the hub core:shared builds from the same rows, and the catalogue is the one
/// metric-tiles.json pins for packages/core.
@Suite struct MetricTilesBridgeTests {
    let engine = StrideEngine.shared

    /// The request metric-tiles-screen.json was built from: the demo season (activities, wellness with HRV and
    /// sleep), plus sync-recompute.json's daily loads, race results, recalibrated profile anchors, saved plan and each
    /// run's stored intensity split (NAV-005: no streams). `storedSplits: false` reads every run's streams instead.
    func syncedSession(today: String, zone: String, storedSplits: Bool = true) throws -> MetricTilesSession {
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        let output = try #require(sync.output as? [String: Any])
        let loads = try #require(output["dailyLoads"] as? [[String: Any]])
        let dailyLoads = try loads.map { row in
            StoredDailyLoad(
                date: try #require(row["date"] as? String), load: try #require(row["load"] as? Double),
                ctl: try #require(row["ctl"] as? Double), atl: try #require(row["atl"] as? Double),
                tsb: try #require(row["tsb"] as? Double), acwr: row["acwr"] as? Double)
        }
        var profile = RunnerProfile()
        if let anchors = output["profileAnchors"] as? [String: Any] {
            profile.vdot = anchors["vdot"] as? Double
            profile.thresholdPaceSecPerKm = anchors["thresholdPaceSecPerKm"] as? Double
            profile.anchorsUpdatedAt = anchors["anchorsUpdatedAt"] as? String
        }
        let metricRows = try #require(output["activityMetrics"] as? [[String: Any]])
        let intensity = try metricRows.map { row in
            ActivityIntensity(
                activityId: try #require((row["activityId"] as? NSNumber)?.int64Value),
                easySec: try #require(row["easySec"] as? Double),
                moderateSec: try #require(row["moderateSec"] as? Double),
                hardSec: try #require(row["hardSec"] as? Double))
        }
        let raceRows = try #require(output["raceResults"] as? [[String: Any]])
        let races = try JSONDecoder().decode([StoredRaceResult].self, from: Data(try Golden.text(raceRows).utf8))
        let plan = try TrainingPlan(json: try sync.json("plan"))
        let season = try engine.demoSeason(today: today)
        let session = try engine.metricTilesSession(
            MetricTilesRequest(
                activities: season.activities.map(\.activity), profile: profile, dailyLoads: dailyLoads,
                wellness: season.wellness, today: today, zone: zone, raceResults: races,
                intensity: storedSplits ? intensity : [], runsOnlyVolume: true),
            plan: plan)
        let streams = Dictionary(
            season.activities.compactMap(\.streams).map { ($0.activityId, $0) },
            uniquingKeysWith: { first, _ in first })
        for id in session.streamIds {
            if let s = streams[id] { session.addStreams(SyncBridgeTests.float32(s)) }
        }
        return session
    }

    @Test func metricTilesScreenGoldenMatches() throws {
        let first = try #require(try Golden.cases("metric-tiles-screen.json").first)
        let session = try syncedSession(
            today: try #require(first.string("today")), zone: try #require(first.string("zone")))
        let checked = try Golden.replay(
            "metric-tiles-screen.json",
            [
                "metricTiles": { _ in try Golden.tree(try session.tiles()) },
                "metricDetail": { c in
                    let rawRange = try #require(c.string("range"))
                    let range = try #require(MetricRange(rawValue: rawRange))
                    return try Golden.tree(try MetricId.allCases.map { try session.detail($0, range: range) })
                },
            ])
        #expect(checked == 2)
    }

    /// NAV-005: with each run's stored split the hub loads no stream, and its tiles are the ones the streams give.
    @Test func theStoredSplitsLoadNoStreams() throws {
        let first = try #require(try Golden.cases("metric-tiles-screen.json").first)
        let today = try #require(first.string("today"))
        let zone = try #require(first.string("zone"))
        let stored = try syncedSession(today: today, zone: zone)
        #expect(stored.streamIds.isEmpty)
        let fromStreams = try syncedSession(today: today, zone: zone, storedSplits: false)
        #expect(!fromStreams.streamIds.isEmpty)
        #expect(
            try Golden.text(try Golden.tree(try stored.tiles()))
                == Golden.text(try Golden.tree(try fromStreams.tiles())))
    }

    @Test func theDemoTilesAreFilledWithWordsAndExplanations() throws {
        let first = try #require(try Golden.cases("metric-tiles-screen.json").first)
        let session = try syncedSession(
            today: try #require(first.string("today")), zone: try #require(first.string("zone")))
        let tiles = try session.tiles()
        #expect(tiles.tiles.map(\.id) == MetricId.allCases)
        for tile in tiles.tiles {
            #expect(tile.emptyReason == nil && tile.value != nil, "\(tile.id) is empty")
            #expect(engine.statusWord(of: tile) != nil, "\(tile.id) has no status word")
            #expect(engine.emptyText(of: tile) == nil)
        }
        let hrv = try session.detail(.hrv, range: .fourWeeks)
        #expect(hrv.series.count == 28)
        let text = try #require(try session.explanation(of: hrv, units: .metric))
        #expect(text.contains("HRV 7-day mean"))
        #expect(!text.contains("{"))
        let paces = try session.detail(.trainingPaces, range: .fourWeeks)
        #expect(try session.explanation(of: paces, units: .metric)?.contains("/km") == true)
        #expect(try session.explanation(of: paces, units: .imperial)?.contains("/mi") == true)
        // NAV-004: every metric explains its method from the engine and links to a Methods section.
        for id in MetricId.allCases {
            let detail = try session.detail(id, range: .fourWeeks)
            #expect(detail.methodKey == id)
            #expect(detail.methodsAnchor != nil, "\(id) has no Methods anchor")
            let method = try #require(try session.method(of: detail))
            #expect(!method.isEmpty && !method.contains("{"), "\(id): \(method)")
        }
        #expect(
            try session.method(of: try session.detail(.sleep, range: .fourWeeks))
                == "Your nightly sleep: its 7-day mean against the 7 hours adults need.")
    }

    /// NAV-033: the coach's facts for a metric page are that page's numbers, and the "What Stride sends" lines show them.
    @Test func aMetricPagesCoachFactsAreThePagesNumbers() throws {
        let first = try #require(try Golden.cases("metric-tiles-screen.json").first)
        let session = try syncedSession(
            today: try #require(first.string("today")), zone: try #require(first.string("zone")))
        let detail = try session.detail(.form, range: .threeMonths)
        let json = try session.coachFacts(.form, range: .threeMonths, units: .metric)
        let facts = try #require(try JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
        #expect(facts["subject"] as? String == "metric")
        let metric = try #require(facts["metric"] as? [String: Any])
        #expect(metric["metric"] as? String == "form")
        #expect(metric["value"] as? Double == detail.headline.value)
        #expect(metric["explanation"] as? String == (try session.explanation(of: detail, units: .metric)))
        let lines = try engine.coachFactLines(factsJson: json)
        #expect(lines.first == CoachFactLine(key: "metric", values: ["form"]))
        #expect(lines.contains { $0.key == "metric_value" })
        #expect(try engine.coachUserPrompt(factsJson: json).contains("Explain this metric"))
    }

    @Test func theCatalogueMatchesTheTypeScript() throws {
        let cases = try Golden.cases("metric-tiles.json")
        let catalogueCase = try #require(cases.first(where: { $0.fn == "METRIC_CATALOGUE" }))
        let expected = try #require((catalogueCase.output as? [String: Any])?["catalogue"])
        let catalogue = try engine.metricCatalogue()
        #expect(catalogue.map(\.id) == MetricId.allCases)
        let actual = try Golden.tree(catalogue)
        let mismatches = Golden.diff(expected, actual)
        #expect(mismatches.isEmpty, "\(mismatches.prefix(10))")
    }

    @Test func anEmptyDatabaseHasEmptyTiles() throws {
        let session = try engine.metricTilesSession(
            MetricTilesRequest(
                activities: [], profile: RunnerProfile(), dailyLoads: [], wellness: [], today: "2026-12-10",
                zone: "UTC"))
        let tiles = try session.tiles()
        #expect(tiles.asOf == "2026-12-10")
        for tile in tiles.tiles {
            #expect(tile.value == nil && tile.tone == .neutral && tile.emptyReason != nil)
            #expect(engine.emptyText(of: tile) != nil)
        }
        let form = try session.detail(.form, range: .all)
        #expect(form.from == nil && form.series.isEmpty)
        #expect(try session.explanation(of: form, units: .metric) == nil)
        // The method does not depend on data.
        #expect(try session.method(of: form) != nil)
        #expect(form.methodsAnchor == "load")
    }

    /// #1182: a 40 km ride in the week adds nothing to the weekly volume once the app asks for runs only.
    @Test func aRideIsNotInTheRunsOnlyWeeklyVolume() throws {
        // Wednesday 9 December 2026, 08:00 UTC, the day before the hub's day.
        let start: Int64 = 1_796_803_200
        func activity(_ id: Int64, _ sport: String, _ distanceM: Double) -> RecordedActivity {
            RecordedActivity(
                id: id, name: "Morning", sport: sport, startEpochSec: start + id * 7_200, timeZone: "UTC",
                durationSec: 3_600, movingTimeSec: 3_600, distanceM: distanceM, elevationGainM: nil, avgHr: nil,
                maxHr: nil, avgSpeedMps: nil, maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil, source: "GARMIN",
                hasStreams: false, isRaceFlagged: false)
        }
        func volume(_ activities: [RecordedActivity], runsOnly: Bool) throws -> Double? {
            let session = try engine.metricTilesSession(
                MetricTilesRequest(
                    activities: activities, profile: RunnerProfile(),
                    dailyLoads: [StoredDailyLoad(date: "2026-12-09", load: 90, ctl: 2, atl: 12, tsb: -10, acwr: nil)],
                    wellness: [], today: "2026-12-10", zone: "UTC", runsOnlyVolume: runsOnly))
            return try session.tiles().tiles.first { $0.id == .weeklyVolume }?.value
        }
        let run = activity(1, "RUN", 10_000)
        let ride = activity(2, "CYCLE", 40_000)
        #expect(try volume([run, ride], runsOnly: true) == 10)
        #expect(try volume([run], runsOnly: true) == 10)
        #expect(try volume([run, ride], runsOnly: false) == 50)
    }

    @Test func weeklyVolumeKilometresPrintAsDistance() {
        #expect(engine.distance(km: 67.3, units: .metric, decimals: 1) == "67.3")
        let tenKm = engine.distance(10_000, units: .imperial, decimals: 1)
        #expect(engine.distance(km: 10, units: .imperial, decimals: 1) == tenKm)
    }
}
