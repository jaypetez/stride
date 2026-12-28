import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// A phone's clock a test can turn: to the next day, or to the zone of the place it has landed in.
final class TurnableClock: Sendable {
    private let clock: Mutex<StrideClock>

    init(_ instant: String, zone: String = "UTC") throws {
        clock = Mutex(try Self.clock(instant, zone))
    }

    var now: StrideClock { clock.withLock { $0 } }

    func turn(to instant: String, zone: String = "UTC") throws {
        let next = try Self.clock(instant, zone)
        clock.withLock { $0 = next }
    }

    private static func clock(_ instant: String, _ zone: String) throws -> StrideClock {
        .pinned(at: try Date(instant, strategy: .iso8601), zone: try #require(TimeZone(identifier: zone)))
    }
}

/// Test data of race week and race day: the pages of race-pages.json, which come from the same shared rules as
/// Android's, and the demo season read by the app's own loader.
enum RaceWeekFixture {
    static let raceDate = "2027-01-31"

    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Race
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/race-pages.json")

    private static func output(_ name: String, _ function: String) throws -> [String: Any] {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let golden = cases.first { $0["name"] as? String == name && $0["fn"] as? String == function }
        return try #require(golden?["output"] as? [String: Any], "no case \(name)")
    }

    private static func decode<Value: Decodable>(_ type: Value.Type, _ object: [String: Any]) throws -> Value {
        try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: object))
    }

    /// The page of case `name`; `change` edits what is ahead into something the file does not have.
    static func page(
        _ name: String, change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> RaceWeekPage {
        var page = try output(name, "raceWeek")
        if var ahead = page["ahead"] as? [String: Any] {
            try change(&ahead)
            page["ahead"] = ahead
        }
        return try decode(RaceWeekPage.self, page)
    }

    static func content(_ page: RaceWeekPage, today: TodayPage? = nil) -> RaceWeekContent {
        RaceWeekContent(page: page, today: today, day: raceDate, zone: "UTC")
    }

    /// The race clock of case `name`, with `extra` beside what the file has.
    static func clock(_ name: String, _ extra: [String: Any] = [:]) throws -> RaceClock {
        try decode(RaceClock.self, try output(name, "raceClock").merging(extra) { $1 })
    }

    /// The gel due 45 minutes in.
    static var gel: [String: Any] {
        [
            "atMin": 45, "atDistanceM": 9_000.0, "productId": "gel", "name": "Gel", "servings": 2, "carbsG": 50.0,
            "totalG": 50.0,
        ]
    }

    /// Fuel for the race, as a runner with a product sees it.
    static func withFuel(_ ahead: inout [String: Any]) throws {
        var week = try #require(ahead["week"] as? [String: Any])
        week["fuel"] = [
            "targetG": 100, "plannedG": 100.0, "plannedGPerHour": 57.0, "intakes": [gel], "servingsTooLarge": false,
        ]
        ahead["week"] = week
    }

    /// The model over `fixture`, with a clock a test can turn.
    static func context(
        _ fixture: TodayFixture.Synced, _ clock: TurnableClock, _ checkIns: CheckInStore = CheckInStore()
    ) -> PlanContext {
        var context = SessionFixture.context(fixture, checkIns)
        context.clock = clock.now
        return context
    }

    @MainActor
    static func model(
        _ fixture: TodayFixture.Synced, _ clock: TurnableClock, _ checkIns: CheckInStore = CheckInStore()
    ) -> RaceWeekPageModel {
        let start = context(fixture, clock, checkIns)
        @Sendable func now() -> PlanContext {
            var context = start
            context.clock = clock.now
            return context
        }
        return RaceWeekPageModel(
            source: { try RaceWeekLoader.load(now()) }, now: { clock.now },
            saving: { try $0.save(raceDate: $1, context: now()) })
    }
}
