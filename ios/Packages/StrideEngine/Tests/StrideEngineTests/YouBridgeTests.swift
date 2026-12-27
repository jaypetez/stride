import Foundation
import StrideEngine
import Testing

/// You's engine calls through the facade (IOS-050): the data export (core:shared `DataExport`, Android's export
/// document), and the stored profile through onboarding's profile rules (core:shared `ProfileRules`).
@Suite struct YouBridgeTests {
    let engine = StrideEngine.shared

    private func request() throws -> DataExportRequest {
        let season = try engine.demoSeason(today: "2026-11-01")
        let run = try #require(season.activities.first { !$0.laps.isEmpty })
        var profile = RunnerProfile()
        profile.name = "Ada"
        return DataExportRequest(
            exportedAt: "2026-11-01T12:00:00Z", demo: true, profile: profile,
            activities: season.activities.map(\.activity),
            metrics: [
                StoredActivityMetrics(
                    activityId: run.activity.id, load: 64.5, loadMethod: "rtss", hrZoneSeconds: "60.0,120.0")
            ],
            laps: season.activities.flatMap(\.laps), wellness: season.wellness,
            dailyLoads: [StoredDailyLoad(date: "2026-11-01", load: 64.5, ctl: 40, atl: 50, tsb: -10, acwr: nil)],
            raceOverrides: [
                StoredRaceVerdict(activityId: run.activity.id, verdict: "confirmed", setAt: "2026-11-01T10:00:00Z")
            ])
    }

    @Test func writesAnExportThatReadsBackWithTheSchema() throws {
        let request = try request()
        let json = try engine.dataExport(request)
        #expect(json.contains("\"format\": \"stride-export\""))
        let summary = try engine.readDataExport(json)
        #expect(summary.format == "stride-export")
        #expect(summary.version == 1)
        #expect(summary.demo)
        #expect(summary.activityCount == request.activities.count)
        #expect(summary.lapCount == request.laps.count)
        #expect(summary.wellnessCount == request.wellness.count)
        #expect(summary.dailyLoadCount == 1)
        #expect(summary.raceOverrideCount == 1)
    }

    /// `data-export.json` (IOS-113): what the runner entered and the saved plan, as the database holds them. The plan
    /// eased for pain names no cause and the session that hurt has no feel; Android's Room replays the same rows.
    @Test func exportsTheEnteredRowsAsAndroidDoes() throws {
        for golden in try Golden.cases("data-export.json") {
            let entered = try JSONDecoder().decode(
                JSONTree.self, from: Data(Golden.text(try #require(golden.input["entered"])).utf8))
            let json = try engine.dataExport(
                DataExportRequest(
                    exportedAt: try #require(golden.input["exportedAt"] as? String), demo: false,
                    profile: RunnerProfile(), entered: ExportRows(entered)))
            let differences = Golden.diff(golden.output, try Golden.parse(json))
            #expect(differences.isEmpty, "\(golden.name): \(differences.prefix(10).joined(separator: "\n"))")
        }
    }

    @Test func refusesWhatIsNotAnExport() {
        #expect(throws: EngineError.self) { try engine.readDataExport("{\"format\":\"x\"}") }
        #expect(throws: EngineError.self) { try engine.readDataExport("not json") }
    }

    /// The profile You edits (`RunnerProfile`, race goal included) goes through onboarding's profile rules and back.
    @Test func roundTripsARunnerProfileThroughTheProfileRules() throws {
        var base = RunnerProfile()
        base.name = "Ada"
        base.birthYear = 1990
        base.vdot = 50.1
        base.raceGoal = ProfileRaceGoal(distanceM: 10_000, date: "2026-12-01", targetTimeSec: 2700)
        let stored = String(decoding: try JSONEncoder().encode(base), as: UTF8.self)
        let entry = try engine.profileEntry(stored: stored)
        #expect(entry.raceDistance == "10k")
        #expect(entry.birthYear == "1990")
        let check = try engine.checkProfile(entry, today: "2026-11-01", base: stored)
        let json = try #require(check.profileJSON)
        #expect(try JSONDecoder().decode(RunnerProfile.self, from: Data(json.utf8)) == base)
    }
}

/// Any JSON, to hand the golden's rows to the engine as they are.
private indirect enum JSONTree: Codable, Sendable {
    case null
    case bool(Bool)
    case integer(Int64)
    case number(Double)
    case text(String)
    case list([JSONTree])
    case object([String: JSONTree])

    init(from decoder: any Decoder) throws {
        let value = try decoder.singleValueContainer()
        if value.decodeNil() {
            self = .null
        } else if let bool = try? value.decode(Bool.self) {
            self = .bool(bool)
        } else if let integer = try? value.decode(Int64.self) {
            self = .integer(integer)
        } else if let number = try? value.decode(Double.self) {
            self = .number(number)
        } else if let text = try? value.decode(String.self) {
            self = .text(text)
        } else if let list = try? value.decode([JSONTree].self) {
            self = .list(list)
        } else {
            self = .object(try value.decode([String: JSONTree].self))
        }
    }

    func encode(to encoder: any Encoder) throws {
        var value = encoder.singleValueContainer()
        switch self {
        case .null: try value.encodeNil()
        case .bool(let bool): try value.encode(bool)
        case .integer(let integer): try value.encode(integer)
        case .number(let number): try value.encode(number)
        case .text(let text): try value.encode(text)
        case .list(let list): try value.encode(list)
        case .object(let object): try value.encode(object)
        }
    }
}
