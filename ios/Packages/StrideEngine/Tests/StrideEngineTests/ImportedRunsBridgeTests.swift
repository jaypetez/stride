import Foundation
import StrideEngine
import Testing

/// What an import found (IOS-135) through the facade: the values of core:shared's `ImportedRunsTest`, which Android's
/// last step shows too.
@Suite struct ImportedRunsBridgeTests {
    let engine = StrideEngine.shared

    @Test func countsTheDemoSeason() throws {
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        let output = try #require(sync.output as? [String: Any])
        let raceRows = try #require(output["raceResults"] as? [[String: Any]])
        let races = try JSONDecoder().decode([StoredRaceResult].self, from: Data(try Golden.text(raceRows).utf8))
        let season = try engine.demoSeason(today: try #require(sync.string("today")))
        let activities = season.activities.map(\.activity)
        #expect(
            try engine.importedRuns(activities, results: races, overrides: [], zone: "UTC", units: .metric)
                == ImportedRuns(runs: 103, since: "2026-06-09", longest: "20.5", distanceUnit: "km", races: 2))
        let miles = try engine.importedRuns(activities, results: races, overrides: [], zone: "UTC", units: .imperial)
        #expect(miles.longest == "12.8" && miles.distanceUnit == "mi")

        // The runner's own verdict counts.
        let race = try #require(races.first { $0.isRace })
        let verdict = RaceVerdict(activityId: race.activityId, verdict: "rejected")
        let judged = try engine.importedRuns(
            activities, results: races, overrides: [verdict], zone: "UTC", units: .metric)
        #expect(judged.races == 1)
    }

    @Test func nothingYet() throws {
        let none = try engine.importedRuns([], results: [], overrides: [], zone: "UTC", units: .metric)
        #expect(none == ImportedRuns(distanceUnit: "km"))
    }
}
