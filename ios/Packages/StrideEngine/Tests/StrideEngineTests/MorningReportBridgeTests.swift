import Foundation
import StrideEngine
import Testing

/// The morning report (MVP-027): the synced demo season through `todaySession` and `morningReport(imperial:)`
/// reproduces morning-report.json, the report core:shared builds from the same rows (sleep in and not, plan and
/// not, and race day with a fever).
@Suite struct MorningReportBridgeTests {
    let engine = StrideEngine.shared

    /// The rows morning-report.json was built from: the demo season (activities, streams, wellness), plus
    /// sync-recompute.json's activity loads, daily loads, race results and plan progress, with last night's sleep
    /// taken out when `sleepArrived` is false.
    func syncedSession(_ c: GoldenCase) throws -> TodayEngineSession {
        let today = try #require(c.string("today"))
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        let output = try #require(sync.output as? [String: Any])
        let metrics = try #require(output["activityMetrics"] as? [[String: Any]])
        let loads = try #require(output["dailyLoads"] as? [[String: Any]])
        let raceRows = try #require(output["raceResults"] as? [[String: Any]])
        let progressRows = try #require(output["planProgress"] as? [[String: Any]])
        let season = try engine.demoSeason(today: try #require(sync.string("today")))
        let sleepArrived = try #require(c.string("sleep")) == "arrived"

        var inputs = TodayInputs(
            today: today, now: try #require(c.string("now")), zone: try #require(c.string("zone")))
        inputs.checkIn = c.string("checkIn")
        inputs.activities = season.activities.map(\.activity)
        inputs.loads = try metrics.map { row in
            TodayActivityLoad(
                activityId: try #require((row["activityId"] as? NSNumber)?.int64Value),
                load: try #require(row["load"] as? Double))
        }
        inputs.dailyLoads = try loads.map { row in
            TodayDailyLoad(
                date: try #require(row["date"] as? String), load: try #require(row["load"] as? Double),
                ctl: try #require(row["ctl"] as? Double), atl: try #require(row["atl"] as? Double),
                tsb: try #require(row["tsb"] as? Double), acwr: row["acwr"] as? Double)
        }
        inputs.wellness = season.wellness.map { w in
            let lastNight = w.date == today && !sleepArrived
            return TodayWellnessRow(
                date: w.date, restingHr: w.restingHr, hrvLastNightMs: w.hrvLastNightMs,
                hrvWeeklyAvgMs: w.hrvWeeklyAvgMs, hrvStatus: w.hrvStatus, sleepSec: lastNight ? nil : w.sleepSec,
                sleepScore: lastNight ? nil : w.sleepScore, stressAvg: w.stressAvg, bodyBatteryHigh: w.bodyBatteryHigh,
                bodyBatteryLow: w.bodyBatteryLow, steps: w.steps, weightKg: w.weightKg, source: w.source)
        }
        let decoder = JSONDecoder()
        inputs.races = try decoder.decode([TodayRaceRow].self, from: Data(try Golden.text(raceRows).utf8))
        inputs.progress = try decoder.decode([ProgressRow].self, from: Data(try Golden.text(progressRows).utf8))

        let withPlan = (c.input["plan"] as? Bool) ?? false
        let plan = withPlan ? try TrainingPlan(json: try sync.json("plan")) : nil
        let session = try engine.todaySession(inputs, plan: plan)
        let streams = Dictionary(
            season.activities.compactMap(\.streams).map { ($0.activityId, $0) },
            uniquingKeysWith: { first, _ in first })
        for id in session.streamIds {
            if let s = streams[id] { session.addStreams(SyncBridgeTests.float32(s)) }
        }
        return session
    }

    @Test func morningReportGoldenMatches() throws {
        let checked = try Golden.replay(
            "morning-report.json",
            [
                "morningReport": { c in
                    let session = try syncedSession(c)
                    return [
                        "metric": try Golden.tree(try session.morningReport(imperial: false)),
                        "imperial": try Golden.tree(try session.morningReport(imperial: true)),
                    ]
                }
            ])
        #expect(checked == 5)
    }

    @Test func anEmptyDatabaseHasNoSleepYet() throws {
        let session = try engine.todaySession(
            TodayInputs(today: "2026-12-10", now: "2026-12-10T05:00:00Z", zone: "UTC"), plan: nil)
        let report = try session.morningReport(imperial: false)
        #expect(
            report
                == MorningReport(
                    date: "2026-12-10", sleepArrived: false, title: "Your morning report is ready",
                    body: "Last night's sleep isn't in yet."))
    }
}
