import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// An activity edited in Garmin Connect after its first sync (#934): the store reports the edit and the next sync
/// computes the run again.
@MainActor
@Suite("Sync of edited activities")
struct SyncEditTests {
    @Test("An activity edited in Garmin Connect is computed again on the next sync (#934)")
    func editedActivityIsRecomputed() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        guard case .success = await harness.syncer.sync() else {
            Issue.record("the first sync should succeed")
            return
        }
        // The longest run in the incremental week, 10% shorter in the same time: a slower effort, a lower VDOT.
        let (history, _) = try SyncHarness.garminHistory()
        let recent = history.filter {
            GarminSyncer.runSports.contains($0.sport)
                && StoreDates.localDate(startEpochSec: $0.startEpochSec, timeZone: $0.timeZone, fallback: .gmt)
                    >= "2026-12-04"
        }
        let run = try #require(recent.max { $0.distanceM < $1.distanceM })
        let before = try #require(try Self.metrics(harness, run.id)?.vdot)
        let edited = Self.copy(of: run, distanceM: run.distanceM * 0.9)

        // The store reports the edit, and an identical summary is no edit.
        let day = try #require(try Self.row(harness, run.id)).localDate
        let upsert = try harness.store.upsertWindow([edited], wellness: [], fallbackZone: .gmt)
        #expect(upsert == WindowUpsert(added: [], edited: [run.id: day]))
        #expect(try harness.store.upsertWindow([edited], wellness: [], fallbackZone: .gmt) == WindowUpsert())
        _ = try harness.store.upsertWindow([run], wellness: [], fallbackZone: .gmt)

        await harness.client.replace(edited)
        #expect(await harness.syncer.sync() == .success(newActivities: 0))
        #expect(try Self.row(harness, run.id)?.distanceM == edited.distanceM)
        let after = try #require(try Self.metrics(harness, run.id)?.vdot)
        #expect(after < before, "the VDOT follows the edited distance")
    }

    @Test(
        "A run deleted in Garmin Connect goes with its metrics, but only when Garmin says it is gone (#1141)",
        arguments: [404, 403])
    func deletedActivityIsRemoved(code: Int) async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        guard case .success = await harness.syncer.sync() else {
            Issue.record("the first sync should succeed")
            return
        }
        let (history, _) = try SyncHarness.garminHistory()
        let run = try #require(
            history.first {
                StoreDates.localDate(startEpochSec: $0.startEpochSec, timeZone: $0.timeZone, fallback: .gmt)
                    >= "2026-12-05"
            })
        #expect(try Self.row(harness, run.id) != nil)

        await harness.client.remove(run.id, detail: .http(code: code))
        #expect(await harness.syncer.sync() == .success(newActivities: 0))
        let gone = code == 404
        #expect(try (Self.row(harness, run.id) == nil) == gone)
        #expect(try (Self.metrics(harness, run.id) == nil) == gone)
    }

    private static func row(_ harness: SyncHarness, _ id: Int64) throws -> ActivityRecord? {
        try harness.store.read { db in try ActivityRecord.fetchOne(db, key: id) }
    }

    private static func metrics(_ harness: SyncHarness, _ id: Int64) throws -> ActivityMetricsRecord? {
        try harness.store.read { db in try ActivityMetricsRecord.fetchOne(db, key: id) }
    }

    private static func copy(of run: RecordedActivity, distanceM: Double) -> RecordedActivity {
        RecordedActivity(
            id: run.id, name: run.name, sport: run.sport, startEpochSec: run.startEpochSec, timeZone: run.timeZone,
            durationSec: run.durationSec, movingTimeSec: run.movingTimeSec, distanceM: distanceM,
            elevationGainM: run.elevationGainM, avgHr: run.avgHr, maxHr: run.maxHr, avgSpeedMps: run.avgSpeedMps,
            maxSpeedMps: run.maxSpeedMps, avgCadenceSpm: run.avgCadenceSpm, calories: run.calories,
            source: run.source, hasStreams: run.hasStreams, isRaceFlagged: run.isRaceFlagged)
    }
}
