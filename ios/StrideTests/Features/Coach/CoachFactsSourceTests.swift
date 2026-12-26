import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The coach's facts from the on-device store (IOS-051): the engine builds them from stored rows; Swift only reads.
@Suite("Coach facts from the store")
struct CoachFactsSourceTests {
    /// 2026-11-04T12:00:00Z, a Wednesday.
    private static let now = Date(timeIntervalSince1970: 1_793_793_600)

    private let directory = FileManager.default.temporaryDirectory
        .appending(component: "coach-facts-\(UUID().uuidString)", directoryHint: .isDirectory)

    private func source(rows: [any StoreRecord]) throws -> StoreCoachFactsSource {
        let holder = try StoreHolder(mode: .real, directory: directory)
        try holder.current.write { db in
            for row in rows { try row.insert(db) }
        }
        return StoreCoachFactsSource(holder: holder, clock: .pinned(at: Self.now, zone: .gmt))
    }

    private static func run(_ id: Int64, day: String, source: String = "GARMIN") -> ActivityRecord {
        ActivityRecord(
            id: id, name: "Run \(id)", sport: "RUN", startEpochSec: 1_793_700_000, localDate: day, timeZone: "UTC",
            durationSec: 3_010, movingTimeSec: 3_000, distanceM: 10_012, elevationGainM: 84, avgHr: 151.4, maxHr: 176,
            avgSpeedMps: 3.337, maxSpeedMps: 4.4, avgCadenceSpm: 172, calories: 690, source: source,
            hasStreams: false, isRaceFlagged: false)
    }

    private static func metrics(_ id: Int64, loadMethod: String = "rtss") -> ActivityMetricsRecord {
        ActivityMetricsRecord(
            activityId: id, load: 68.43, loadMethod: loadMethod, ngpMps: 3.36, intensityFactor: 0.8312, trimp: 101.2,
            hrZoneSeconds: "120.0,1500.0,1080.0,300.0,0.0", efficiencyFactor: 1.3219, decouplingPct: 3.84,
            vdot: 48.27, engineVersion: 1, anchorsHash: "test")
    }

    @Test("An activity's facts: its summary and metrics, nothing else")
    func activity() async throws {
        let source = try source(rows: [Self.run(1, day: "2026-11-02"), Self.metrics(1)])
        let facts = try #require(try await source.facts(for: .activity, activityId: 1))
        #expect(facts.json.contains("\"subject\":\"activity\""))
        #expect(facts.json.contains("\"hr_zone_minutes\":[2.0,25.0,18.0,5.0,0.0]"))
        #expect(!facts.json.contains("Run 1"))
        #expect(facts.lines == (try StrideEngine.shared.coachFactLines(factsJson: facts.json)))
        #expect(try await source.facts(for: .activity, activityId: 2) == nil)
        #expect(try await source.facts(for: .activity, activityId: nil) == nil)
    }

    @Test(
        "Every load method a sync stores can be explained",
        arguments: [("rtss", "rTSS (pace)"), ("trimp", "TRIMP (heart rate)"), ("duration", "Duration estimate")])
    func storedLoadMethods(stored: String, label: String) async throws {
        let source = try source(rows: [Self.run(1, day: "2026-11-02"), Self.metrics(1, loadMethod: stored)])
        let facts = try #require(try await source.facts(for: .activity, activityId: 1))
        #expect(facts.json.contains("\"load_method\":\"\(label)\""))
    }

    @Test("The trend from the daily loads and this and last week's runs")
    func trend() async throws {
        let load = DailyLoadRecord(
            date: "2026-11-03", load: 68.43, ctl: 40, atl: 52.5, tsb: -12.5, acuteLoad: nil, chronicLoad: nil,
            acwr: nil)
        let rows: [any StoreRecord] = [
            Self.run(1, day: "2026-11-02"), Self.metrics(1), Self.run(2, day: "2026-10-27"), load,
        ]
        let facts = try #require(try await source(rows: rows).facts(for: .trend, activityId: nil))
        #expect(facts.json.contains("\"subject\":\"fitness_trend\""))
        #expect(facts.lines.contains(CoachFactLine(key: "tsb", values: ["-12.5", "Productive"])))
        #expect(facts.lines.contains { $0.key == "this_week" && $0.values[2] == "1" })
        #expect(facts.lines.contains { $0.key == "last_week" && $0.values[2] == "1" })
    }

    @Test("Nothing to explain without data or a plan")
    func empty() async throws {
        let source = try source(rows: [])
        #expect(try await source.facts(for: .trend, activityId: nil) == nil)
        #expect(try await source.facts(for: .plan, activityId: nil) == nil)
    }

    @Test("Only Garmin and demo rows can be sent: any other source is refused by the engine")
    func onlyGarminAndDemo() async throws {
        let source = try source(rows: [Self.run(1, day: "2026-11-02", source: "STRAVA")])
        await #expect(throws: EngineError.self) {
            _ = try await source.facts(for: .activity, activityId: 1)
        }
    }

    @Test("A metric page's facts: that page's numbers over its range, named by its metric (NAV-033)")
    func metric() async throws {
        let holder = try StoreHolder(mode: .real, directory: directory)
        let source = StoreCoachFactsSource(
            holder: holder, clock: FitnessFixture.clock, progress: try FitnessFixture.syncedSource())
        let snapshot = try FitnessFixture.syncedSource().snapshot()
        let page = try snapshot.metrics.detail(.form, range: .fourWeeks)
        let facts = try #require(try await source.facts(for: CoachMetric(id: .form, range: .fourWeeks)))
        #expect(facts.json.contains("\"subject\":\"metric\""))
        #expect(facts.json.contains("\"metric\":\"form\""))
        #expect(facts.json.contains("\"range\":\"4w\""))
        let value = try #require(page.headline.value)
        #expect(facts.lines.contains(CoachFactLine(key: "metric_value", values: ["\(value)", "tssPerDay"])))
        #expect(facts.lines == (try StrideEngine.shared.coachFactLines(factsJson: facts.json)))
        // No store rows behind the metric pages: nothing to explain.
        let empty = StoreCoachFactsSource(
            holder: holder, clock: FitnessFixture.clock, progress: FitnessFixture.source(nil))
        #expect(try await empty.facts(for: CoachMetric(id: .form)) == nil)
        #expect(try await source.facts(for: .metric, activityId: nil) == nil)
    }
}
