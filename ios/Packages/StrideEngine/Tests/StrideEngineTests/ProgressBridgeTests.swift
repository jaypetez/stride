import Foundation
import StrideEngine
import Testing

/// The redesigned Progress hub and metric pages (#1244): the synced demo season reproduces progress-screen.json, which
/// core:shared writes from the functions Android's Progress draws with, and metric-trends.json replays through the
/// facade.
@Suite struct ProgressBridgeTests {
    let engine = StrideEngine.shared

    private func session() throws -> MetricTilesSession {
        let first = try #require(try Golden.cases("metric-tiles-screen.json").first)
        return try MetricTilesBridgeTests().syncedSession(
            today: try #require(first.string("today")), zone: try #require(first.string("zone")))
    }

    private func today() throws -> String {
        try #require(try Golden.cases("metric-tiles-screen.json").first?.string("today"))
    }

    @Test func progressScreenGoldenMatches() throws {
        let session = try session()
        let today = try today()
        func kept(_ c: GoldenCase) throws -> KeptCheckIns {
            guard let raw = c.string("symptom") else { return .nothing }
            return try engine.illnessAnswered(
                .nothing, symptom: try #require(CheckInSymptom(rawValue: raw)), today: today, at: 0)
        }
        let checked = try Golden.replay(
            "progress-screen.json",
            [
                "progressHub": { c in try Golden.tree(try session.hub(kept: try kept(c))) },
                "progressPage": { c in
                    let range = try #require(c.string("range").flatMap(MetricRange.init(rawValue:)))
                    let units: Units = (c.input["imperial"] as? Bool) == true ? .imperial : .metric
                    let kept = try kept(c)
                    return try MetricId.allCases.map { id -> [String: Any] in
                        let page = try session.page(id, range: range, kept: kept, units: units)
                        var tree = try #require(try Golden.tree(page) as? [String: Any])
                        tree["detail"] = nil
                        tree["id"] = id.rawValue
                        return tree
                    }
                },
            ])
        #expect(checked == 7)
    }

    /// The 7-day trend and the weekly split, as packages/core works them out.
    @Test func metricTrendsGoldenMatches() throws {
        let checked = try Golden.replay(
            "metric-trends.json",
            [
                "metricTrend": { c in
                    try Golden.tree(try engine.metricTrend(try c.decode([MetricSeriesPoint].self, "series")))
                },
                "weeklyLoadSplit": { c in
                    try Golden.tree(
                        try engine.weeklyLoadSplit(
                            rowsJson: try c.json("rows"), asOf: try #require(c.string("asOf")),
                            weeks: Int(try #require(c.double("weeks")))))
                },
            ])
        #expect(checked > 2)
    }

    /// A page's detail is the one metric-tiles-screen.json pins; a stop takes only paces and race times from it.
    @Test func aStopHidesPacesAndRaceTimesAndLastsUntilItIsCleared() throws {
        let session = try session()
        let today = try today()
        let cardiac = try engine.illnessAnswered(.nothing, symptom: .cardiac, today: "2020-01-01", at: 0)
        let note = PainReport(area: .knee, severity: .mild, changesStride: false, note: "chest pain when I run")
        let sore = try engine.painAnswered(.nothing, report: note, today: today, plans: []).kept
        let plain = try session.hub(kept: .nothing)
        #expect(!plain.stopped && !plain.resting)
        // A cardiac answer of years ago, a warning sign in a pain note, and an answer that cannot be read.
        for kept in [cardiac, sore, KeptCheckIns(stored: "not an answer")] {
            #expect(engine.checkInSummary(kept, today: today).stopped)
            let hub = try session.hub(kept: kept)
            #expect(hub.stopped && hub.resting && hub.season == plain.season)
            for (before, now) in zip(plain.tiles, hub.tiles) {
                let page = try session.page(now.id, range: .fourWeeks, kept: kept, units: .metric)
                #expect(page.explanation == nil)
                if now.id == .racePrediction || now.id == .trainingPaces {
                    #expect(now.stopped && now.value == nil && page.chart == nil && page.detail.series.isEmpty)
                } else {
                    #expect(now == before && !now.stopped)
                    #expect(try page.detail == session.detail(now.id, range: .fourWeeks))
                }
            }
        }
    }

    @Test func theCardsOfAPageHaveNoPaceWhileStopped() throws {
        let season = try engine.demoSeason(today: try today())
        var profile = RunnerProfile()
        profile.vdot = 45
        let cards = try engine.fitnessSession(
            FitnessRequest(
                activities: season.activities.map(\.activity), profile: profile, dailyLoads: [],
                wellness: [], today: try today(), zone: "UTC"))
        let plain = try cards.cards(range: nil, stopped: false, units: .metric)
        #expect(try plain == cards.screen(range: nil, imperial: false))
        #expect(plain.zones?.pace.isEmpty == false && plain.vdot?.predictions.isEmpty == false)
        let stopped = try cards.cards(range: nil, stopped: true, units: .metric)
        #expect(stopped.zones?.pace.isEmpty ?? true)
        #expect(stopped.vdot?.predictions.isEmpty ?? true)
        #expect(stopped.vdot?.progression?.prediction == nil && stopped.vdot?.progression?.goal == nil)
        #expect(stopped.vdot?.currentVdotText == plain.vdot?.currentVdotText)
    }

    @Test func aSignIsPrintedAsOnAndroid() {
        #expect(engine.signed(0.94, decimals: 1) == "+0.9")
        #expect(engine.signed(-9.3, decimals: 1) == "−9.3")
        #expect(engine.signed(0, decimals: 1) == "0.0")
    }

    @Test func formsLanesAndTheStopHaveWords() {
        #expect(engine.statusWord(.form, key: "fresh")?.isEmpty == false)
        #expect(engine.statusWord(.form, key: "nonsense") == nil)
        #expect(!engine.trainingPaused.isEmpty)
    }
}
