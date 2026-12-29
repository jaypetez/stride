import Foundation
import StrideEngine
import Testing

/// The pages opened from Progress (IOS-133): week-review-screen.json and review-pages.json through the facade, over the rows
/// a sync stores for the demo season (sync-recompute.json), and durability.json. Android's screens are held to the same.
@Suite struct ReviewBridgeTests {
    private static let today = "2026-12-10"
    private let engine = StrideEngine.shared

    /// The input of a case: who opens the page.
    private struct Page: Decodable {
        let week: String?
        let range: String?
        let steps: [DayBridgeTests.Step]
        let log: String?
        let today: String?
        let plan: Bool
        let empty: Bool
        let newest: Int?
        let imperial: Bool
    }

    /// The demo season as a sync stores it, with its plan.
    private struct Season {
        let demo: DemoSeason
        let plan: TrainingPlan
        let request: ReviewRequest

        init() throws {
            demo = try StrideEngine.shared.demoSeason(today: ReviewBridgeTests.today)
            let fixture = try DayBridgeTests.Fixture()
            plan = fixture.plan
            let sync = try #require(try Golden.cases("sync-recompute.json").first)
            let output = try #require(sync.output as? [String: Any])
            func rows<T: Decodable>(_ key: String) throws -> [T] {
                try JSONDecoder().decode([T].self, from: Data(try Golden.text(try #require(output[key])).utf8))
            }
            var day = fixture.request(ReviewBridgeTests.today)
            day.stateJson = nil
            day.now = "\(ReviewBridgeTests.today)T12:00:00Z"
            day.rows.activities = demo.activities.map(\.activity)
            day.rows.entries = try rows("planProgress")
            day.rows.races = try rows("raceResults")
            day.rows.dailyLoads = try rows("dailyLoads")
            let metrics = try #require(output["activityMetrics"] as? [[String: Any]])
            day.rows.loads = try metrics.map { row in
                AdaptActivityLoad(
                    activityId: try #require((row["activityId"] as? NSNumber)?.int64Value),
                    load: try #require(row["load"] as? Double), method: try #require(row["loadMethod"] as? String))
            }
            request = ReviewRequest(day: day, efforts: try rows("bestEfforts"))
        }
    }

    private func kept(_ steps: [DayBridgeTests.Step]) throws -> KeptCheckIns {
        let answers = try steps.reduce(KeptCheckIns(stored: nil)) { was, step in
            switch step.do {
            case "illness":
                let name = try #require(step.symptom)
                let symptom = try #require(CheckInSymptom(rawValue: name.uppercased()))
                return try engine.illnessAnswered(was, symptom: symptom, today: step.today, at: 0)
            case "pain":
                let report = try #require(step.report)
                return try engine.painAnswered(was, report: report, today: step.today, plans: []).kept
            case "cleared":
                return try engine.clearedByClinician(was, today: step.today)
            case "delete_illness":
                return try engine.illnessDeleted(was, today: step.today, plans: []).kept
            default:
                let stored: String = try #require(step.stored)
                return KeptCheckIns(stored: stored)
            }
        }
        // From the text, as an app that was closed in between has it.
        return KeptCheckIns(stored: answers.stored)
    }

    private func page(_ c: GoldenCase) throws -> Page {
        try JSONDecoder().decode(Page.self, from: Data(try Golden.text(c.input).utf8))
    }

    private func session(_ page: Page, _ season: Season) throws -> ReviewSession {
        var request = season.request
        if let today = page.today {
            request.day.today = today
            request.day.now = "\(today)T12:00:00Z"
        }
        if page.empty {
            request.day.rows = PlanAdaptRows()
            request.day.rows.recovery = []
            request.day.rows.loads = []
            request.efforts = []
        }
        if let newest = page.newest {
            let activities = request.day.rows.activities.sorted { $0.startEpochSec < $1.startEpochSec }
            request.day.rows.activities = activities.suffix(newest)
        }
        let session = try engine.reviewSession(
            request, plan: page.plan ? season.plan : nil, kept: try kept(page.steps),
            log: PlanDayLog(stored: page.log), units: page.imperial ? .imperial : .metric)
        let ids = Set(session.weekRunIds(page.week)).union(session.longRunIds)
        for run in season.demo.activities where ids.contains(run.activity.id) {
            try session.addRun(run.activity.id, streams: run.streams.map(SyncBridgeTests.float32), laps: run.laps)
        }
        return session
    }

    @Test func weekReviewScreenGoldenMatches() throws {
        let season = try Season()
        let checked = try Golden.replay(
            "week-review-screen.json",
            [
                "weekReviewPage": { c in
                    let page = try page(c)
                    return try Golden.tree(try session(page, season).week(page.week))
                }
            ])
        #expect(checked > 15)
    }

    @Test func reviewPagesGoldenMatches() throws {
        let season = try Season()
        let checked = try Golden.replay(
            "review-pages.json",
            [
                "runningLoadPage": { c in
                    let page = try page(c)
                    let range = try #require(page.range.flatMap(MetricRange.init(rawValue:)))
                    return try Golden.tree(try session(page, season).runningLoad(range))
                },
                "runningLoadTile": { c in try Golden.tree(try session(try page(c), season).runningLoadTile()) },
                "durabilityPage": { c in try Golden.tree(try session(try page(c), season).durability()) },
                "plainReason": { c in engine.plainReason(try #require(c.input["reason"] as? String)) },
            ])
        #expect(checked == 16)
    }

    @Test func durabilityGoldenMatches() throws {
        try Golden.replay(
            "durability.json",
            [
                "runDurability": { c in
                    try Golden.parse(try engine.runDurability(inputJson: try Golden.text(c.input)))
                },
                "durabilityTrend": { c in
                    try Golden.parse(try engine.durabilityTrend(inputJson: try Golden.text(c.input)))
                },
                "durabilityRunsMissing": { c in
                    engine.durabilityRunsMissing(compared: try #require((c.input["compared"] as? NSNumber)?.intValue))
                },
                "runSplits": { c in try Golden.parse(try engine.runSplits(inputJson: try Golden.text(c.input))) },
            ])
    }

    @Test func theWeeksAreThoseTheRunnerCanOpen() throws {
        let season = try Season()
        let session = try engine.reviewSession(
            season.request, plan: season.plan, kept: KeptCheckIns(stored: nil), units: .metric)
        #expect(session.monday(of: nil) == "2026-12-07")
        #expect(session.monday(of: nil, weeks: -1) == "2026-11-30")
        #expect(session.monday(of: "2026-12-02") == "2026-11-30")
        #expect(session.monday(of: "2027-06-01") == "2026-12-07", "no week that has not begun")
        #expect(session.monday(of: "soon") == "2026-12-07")
        #expect(!session.longRunIds.isEmpty && !session.weekRunIds("2026-11-30").isEmpty)
    }

    /// Rows that cannot be read are an error, and it quotes nothing of them.
    @Test func whatCannotBeReadThrows() throws {
        let season = try Season()
        var request = season.request
        request.day.stateJson = #"{"adaptation":"Knee pain check-in"}"#
        let kept = KeptCheckIns(stored: nil)
        let error = #expect(throws: EngineError.self) {
            _ = try engine.reviewSession(request, plan: season.plan, kept: kept, units: .metric)
        }
        #expect(error?.message.lowercased().contains("pain") == false)
        request = season.request
        request.day.rows.recovery = nil
        #expect(throws: EngineError.self) {
            _ = try engine.reviewSession(request, plan: season.plan, kept: kept, units: .metric)
        }
    }
}
