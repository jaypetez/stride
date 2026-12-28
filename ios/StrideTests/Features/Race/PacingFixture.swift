import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Test data of the pacing page: the pages of race-pages.json, which come from the same shared rules as Android's, and
/// the demo season read by the app's own loader.
enum PacingFixture {
    static let raceDate = RaceWeekFixture.raceDate
    static let hilly = "negative splits per mile on a hilly course"

    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Race
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/race-pages.json")

    /// The page of case `name`; `change` edits what is ahead into something the file does not have.
    static func page(
        _ name: String, change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> PacingPage {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let golden = cases.first { $0["name"] as? String == name && $0["fn"] as? String == "pacingPage" }
        var page = try #require(golden?["output"] as? [String: Any], "no case \(name)")
        if var ahead = page["ahead"] as? [String: Any] {
            try change(&ahead)
            page["ahead"] = ahead
        }
        return try JSONDecoder().decode(PacingPage.self, from: JSONSerialization.data(withJSONObject: page))
    }

    static func ahead(
        _ name: String, change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> PacingPage.Ahead {
        try #require(try page(name, change: change).ahead)
    }

    /// The page the app reads from `fixture`, `days` after the demo day.
    static func content(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore = CheckInStore(), days: Int = 0
    ) throws -> PacingContent {
        try PacingLoader.load(SessionFixture.context(fixture, checkIns, days: days))
    }

    /// A made-up course due north of `metres`, a point every 100 m, up and down a hill of 30 m.
    static func gpx(metres: Double) -> String {
        let points = stride(from: 0, through: metres, by: 100).map { along in
            let height = 40 + 30 * sin(along / 1_500)
            return "<trkpt lat=\"\(50 + along / 111_195)\" lon=\"5\"><ele>\(height)</ele></trkpt>"
        }
        return "<gpx><trk><trkseg>\(points.joined())</trkseg></trk></gpx>"
    }
}
