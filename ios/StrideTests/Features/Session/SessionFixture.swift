import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The session page's test data: the pages of today-day.json, which Android's session page shows too, and sessions of the
/// demo season's plan through the app's own loader.
enum SessionFixture {
    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Session
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/today-day.json")

    /// The page of case `name`; `change` edits its model into one the file does not have.
    static func page(
        _ name: String, change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> SessionPage {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let golden = try #require(cases.first { $0["name"] as? String == name }, "no case \(name)")
        var page = try #require((golden["output"] as? [String: Any])?["session"] as? [String: Any])
        if var model = page["model"] as? [String: Any] {
            try change(&model)
            page["model"] = model
        }
        return try JSONDecoder().decode(SessionPage.self, from: JSONSerialization.data(withJSONObject: page))
    }

    /// One surface of case `name`, as the engine sends it.
    static func output<Value: Decodable>(_ name: String, _ surface: String, as type: Value.Type) throws -> Value {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let golden = try #require(cases.first { $0["name"] as? String == name }, "no case \(name)")
        let value = try #require((golden["output"] as? [String: Any])?[surface])
        return try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: value))
    }

    static func model(
        _ name: String = "a normal day", change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> SessionPage.Model {
        try #require(try page(name, change: change).model)
    }

    /// The normal day's session with `status`, done as run 7 when it is completed.
    static func markedPage(_ status: String) throws -> SessionPage {
        try page("a normal day") { model in
            model["status"] = status
            guard var session = model["session"] as? [String: Any] else { return }
            session["done"] = status == "completed"
            session["skipped"] = status == "skipped"
            if status == "completed" {
                session["runId"] = 7
                // The run's own pace is not known, and the engine never gives the target in its place.
                session["paceText"] = nil
                session["workText"] = nil
            }
            model["session"] = session
        }
    }

    static func marked(_ status: String) throws -> SessionPage.Model {
        try #require(try markedPage(status).model)
    }

    /// The page while today's session is still being worked out.
    static func waiting() throws -> SessionPage {
        try JSONDecoder().decode(
            SessionPage.self, from: Data(#"{"kind": "waiting", "messages": [], "onWatch": false}"#.utf8))
    }

    /// The context of the app's loader over `fixture`.
    static func context(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore = CheckInStore(), units: Units = .metric, days: Int = 0
    ) -> PlanContext {
        PlanContext(
            store: { fixture.store }, clock: clock(fixture, days: days), units: { units },
            preferences: fixture.preferences, checkIns: checkIns)
    }

    /// `days` after the demo day.
    static func clock(_ fixture: TodayFixture.Synced, days: Int) -> StrideClock {
        .pinned(at: fixture.clock.now.addingTimeInterval(Double(days) * 86_400), zone: .gmt)
    }

    /// The first session of `type` after today in the demo plan, as its page shows it.
    static func planned(
        _ type: String, in fixture: TodayFixture.Synced
    ) throws -> (date: String, content: SessionContent) {
        let context = context(fixture)
        let day = try TodayLoader(fixture.store, context: context).day(fixture.clock).day
        var week = try #require(day.planWeek()).weekNumber
        while let shown = day.planWeek(week) {
            for day in shown.days where day.date > fixture.clock.today {
                if let session = day.sessions.first(where: { $0.type == type }),
                    let index = session.key.split(separator: ".").last.flatMap({ Int($0) })
                {
                    return (day.date, try SessionLoader.load(date: day.date, index: index, context: context))
                }
            }
            week += 1
        }
        throw NoSession(type: type)
    }

    struct NoSession: Error {
        let type: String
    }
}
