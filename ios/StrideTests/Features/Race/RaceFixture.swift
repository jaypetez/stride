import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The race page's test data: the pages of race-hub.json, which come from the same shared rules as Android's race page,
/// and pages the app's own loader reads from the demo season.
enum RaceFixture {
    private static let goldens = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Race
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden")

    private static func output(_ name: String, in file: String) throws -> [String: Any] {
        let data = try Data(contentsOf: goldens.appendingPathComponent(file))
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let golden = try #require(cases.first { $0["name"] as? String == name }, "no case \(name)")
        return try #require(golden["output"] as? [String: Any])
    }

    /// The days after the race of case `name` of after-race.json; `change` edits them into some the file does not have.
    static func after(
        _ name: String, change: (inout [String: Any]) -> Void = { _ in }
    ) throws -> AfterRacePage {
        var page = try output(name, in: "after-race.json")
        change(&page)
        return try JSONDecoder().decode(AfterRacePage.self, from: JSONSerialization.data(withJSONObject: page))
    }

    /// The page of case `name`; `change` edits its cockpit into one the file does not have.
    static func page(
        _ name: String, change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> RacePage {
        var page = try output(name, in: "race-hub.json")
        if var ahead = page["ahead"] as? [String: Any], var cockpit = ahead["cockpit"] as? [String: Any] {
            try change(&cockpit)
            ahead["cockpit"] = cockpit
            page["ahead"] = ahead
        }
        return try JSONDecoder().decode(RacePage.self, from: JSONSerialization.data(withJSONObject: page))
    }

    static func ahead(_ name: String = "weeks before the race") throws -> RacePage.Ahead {
        try #require(try page(name).ahead)
    }

    /// The page the app reads from `fixture`, `days` after the demo day.
    static func content(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore = CheckInStore(), days: Int = 0
    ) throws -> RaceContent {
        try RaceLoader.load(SessionFixture.context(fixture, checkIns, days: days))
    }

    /// Saves the demo plan again with another goal time, under another id, or as one that builds fitness without a race.
    static func savePlan(
        _ fixture: TodayFixture.Synced, id: String? = nil, goalTimeSec: Double? = nil, withoutRace: Bool = false
    ) throws {
        var plan = try #require(
            try JSONSerialization.jsonObject(with: Data(SyncGolden.planJSON().utf8)) as? [String: Any])
        if let id { plan["id"] = id }
        if let goalTimeSec, var goal = plan["goal"] as? [String: Any] {
            goal["goalTimeSec"] = goalTimeSec
            plan["goal"] = goal
        }
        if withoutRace, var goal = plan["goal"] as? [String: Any] {
            goal["date"] = nil
            plan["goal"] = goal
            plan["kind"] = "build"
        }
        let json = try #require(String(bytes: JSONSerialization.data(withJSONObject: plan), encoding: .utf8))
        let saved = try TrainingPlan(json: json)
        try fixture.store.savePlan(id: saved.id, json: saved.json, keepingPrevious: true)
    }
}
