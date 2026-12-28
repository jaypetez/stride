import Foundation
import StrideEngine
import Testing

/// The runs list and the Records page (IOS-131): the synced demo season through `runsList` and `recordsPage`
/// reproduces runs-list.json, which core:shared builds from the same rows and Android's parity tests hold its screens
/// to.
@Suite struct RunsListBridgeTests {
    let engine = StrideEngine.shared

    /// The rows sync-recompute.json's sync stored, with its plan.
    private struct Season {
        let plan: TrainingPlan
        let zone: String
        let today: String
        let results: [StoredRaceResult]
        let efforts: [StoredBestEffort]
        let progress: [ProgressRow]
    }

    private func rows<T: Decodable>(_ output: [String: Any], _ table: String) throws -> [T] {
        let text = try Golden.text(try #require(output[table]))
        return try JSONDecoder().decode([T].self, from: Data(text.utf8))
    }

    private func season() throws -> Season {
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        let output = try #require(sync.output as? [String: Any])
        return Season(
            plan: try TrainingPlan(json: try sync.json("plan")), zone: try #require(sync.string("zone")),
            today: try #require(sync.string("today")), results: try rows(output, "raceResults"),
            efforts: try rows(output, "bestEfforts"), progress: try rows(output, "planProgress"))
    }

    @Test func runsListGoldenMatches() throws {
        let season = try season()
        let activities = try engine.demoSeason(today: season.today).activities.map(\.activity)
        let checked = try Golden.replay(
            "runs-list.json",
            [
                "runsList": { c in
                    let overrides = try c.decode([RaceVerdict].self, "overrides")
                    let request = RunsListRequest(
                        activities: activities,
                        results: season.results.map { RaceFlag(activityId: $0.activityId, isRace: $0.isRace) },
                        overrides: overrides, progress: season.progress, zone: season.zone,
                        imperial: try #require(c.input["imperial"] as? Bool))
                    return try Golden.tree(try engine.runsList(request, plan: season.plan))
                },
                "recordsPage": { c in
                    let overrides = try c.decode([RaceVerdict].self, "overrides")
                    let request = RecordsPageRequest(
                        results: season.results, overrides: overrides, efforts: season.efforts,
                        asOf: c.string("asOf") ?? season.today,
                        imperial: try #require(c.input["imperial"] as? Bool))
                    return try Golden.tree(try engine.recordsPage(request))
                },
            ])
        #expect(checked == 5)
    }

    @Test func nothingStoredIsAnEmptyListAndPage() throws {
        let list = try engine.runsList(RunsListRequest(activities: [], zone: "UTC"))
        #expect(list.filters.isEmpty && list.rows.isEmpty)
        let page = try engine.recordsPage(
            RecordsPageRequest(results: [], overrides: [], efforts: [], asOf: "2026-12-10"))
        #expect(page.latest == nil && page.records.isEmpty && page.history.isEmpty)
        #expect(page.missing.count == 7)
    }
}
