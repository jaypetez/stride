import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The Garmin sync (IOS-032) against the stubbed client: a full sync fills every table, a second identical one
/// changes nothing, a sync in progress refuses another, and failures are stored and shown.
@MainActor
@Suite("Sync")
struct SyncTests {
    @Test("A full sync fills every synced and derived table, and a second identical sync changes nothing")
    func fullSyncThenIdempotent() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let plan = try harness.savePlan()

        let outcome = await harness.syncer.sync()
        guard case .success(let added) = outcome else {
            Issue.record("sync failed: \(outcome)")
            return
        }
        #expect(added > 0)
        let store = harness.store
        #expect(try harness.count(ActivityRecord.self) == added)
        #expect(try harness.count(LapRecord.self) > 0)
        #expect(try harness.count(StreamRecord.self) > 0)
        #expect(try harness.count(DailyWellnessRecord.self) > 0)
        #expect(try harness.count(ActivityMetricsRecord.self) == added)
        #expect(try harness.count(DailyLoadRecord.self) > 0)
        #expect(try harness.count(BestEffortRecord.self) > 0)
        #expect(try harness.count(RaceResultRecord.self) > 0)
        #expect(try harness.count(SyncStateRecord.self) == 1)
        #expect(try !store.planProgress(planId: plan.id).entries.isEmpty)
        let state = try #require(try store.syncState())
        #expect(state.backfillComplete)
        #expect(state.backfillTargetDate == "2026-11-13")
        #expect(state.lastSuccessEpochSec == Int64(SyncHarness.now.timeIntervalSince1970))
        // Every run got its FIT file; no run is left without streams.
        #expect(try store.idsMissingStreams(sports: GarminSyncer.runSports).isEmpty)
        #expect(harness.status.progress == .succeeded(atEpochSec: 1_796_904_000, newActivities: added))
        #expect(harness.preferences.lastSyncEpochSec == 1_796_904_000)
        #expect(harness.preferences.lastFailure == nil)

        let digest = try DatabaseDigest.sha256(store)
        #expect(await harness.syncer.sync() == .success(newActivities: 0))
        #expect(try DatabaseDigest.sha256(store) == digest, "row hashes are equal after a second identical sync")
    }

    @Test("A sync in progress refuses a second one")
    func concurrentSyncsAreRefused() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        await harness.client.hold()
        let first = Task { await harness.syncer.sync() }
        await harness.client.waitUntilHeld()
        #expect(harness.lock.isHeld)
        #expect(await harness.syncer.sync() == .alreadyRunning)
        #expect(harness.status.progress == .running(.checking, done: 0, total: 1))
        await harness.client.release()
        guard case .success = await first.value else {
            Issue.record("the first sync should finish")
            return
        }
        #expect(!harness.lock.isHeld)
    }

    @Test(
        "Garmin failures are stored and shown, and decide stop or retry",
        arguments: [
            (GarminError.keyMissing, SyncOutcome.stop(.keyMissing)),
            (GarminError.keyInvalid, SyncOutcome.stop(.keyInvalid)),
            (GarminError.network(reason: "URLError(-1009)"), SyncOutcome.retry(.offline)),
            (GarminError.rateLimited(retryAfterSec: 60), SyncOutcome.retry(.rateLimited)),
            (GarminError.server(code: 503), SyncOutcome.retry(.server)),
            (GarminError.parse(reason: "bad"), SyncOutcome.retry(.unexpected)),
        ])
    func failuresAreStored(error: GarminError, expected: SyncOutcome) async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        await harness.client.set(failure: error)

        #expect(await harness.syncer.sync() == expected)
        let failure = SyncFailure(error)
        #expect(harness.preferences.lastFailure == failure)
        #expect(harness.preferences.garminKeyRejected == (error == .keyInvalid))
        #expect(harness.status.progress == .failed(failure))
        #expect(!harness.lock.isHeld)

        // After a relaunch (no live progress) Today and You still show the stored failure.
        #expect(SyncProgress.idle.orLastFailure(harness.preferences.lastFailure) == .failed(failure))

        // The next successful sync clears it.
        await harness.client.set(failure: nil)
        guard case .success = await harness.syncer.sync() else {
            Issue.record("the retry should succeed")
            return
        }
        #expect(harness.preferences.lastFailure == nil)
        #expect(!harness.preferences.garminKeyRejected)
    }

    @Test("A rejected key during the FIT downloads stops the sync; other FIT errors skip the run")
    func fitFailures() async throws {
        let rejected = try SyncHarness()
        defer { rejected.remove() }
        await rejected.client.set(fitFailure: .keyInvalid)
        #expect(await rejected.syncer.sync() == .stop(.keyInvalid))
        // What was imported before the stop is kept, with its summary-level metrics.
        #expect(try rejected.count(ActivityRecord.self) > 0)
        #expect(try rejected.count(ActivityMetricsRecord.self) == rejected.count(ActivityRecord.self))

        let flaky = try SyncHarness()
        defer { flaky.remove() }
        await flaky.client.set(fitFailure: .server(code: 500))
        guard case .success = await flaky.syncer.sync() else {
            Issue.record("a FIT server error only skips the run")
            return
        }
        #expect(try flaky.count(StreamRecord.self) == 0)
        #expect(try !flaky.store.idsMissingStreams(sports: GarminSyncer.runSports).isEmpty)
    }

    @Test("An unreadable FIT file is skipped; summary-level metrics still work")
    func unreadableFit() async throws {
        let harness = try SyncHarness(fit: Data("not a fit file".utf8))
        defer { harness.remove() }
        guard case .success = await harness.syncer.sync() else {
            Issue.record("an unreadable FIT is skipped")
            return
        }
        #expect(try harness.count(StreamRecord.self) == 0)
        #expect(try harness.count(ActivityMetricsRecord.self) == harness.count(ActivityRecord.self))
    }

    @Test("A GPS FIT file stores its route with the laps and streams; one without GPS stores none")
    func gpsRoutesAreStored() async throws {
        let fit = try GarminFixtures.data("fit/gps-run-10min.fit")
        let harness = try SyncHarness(fit: fit)
        defer { harness.remove() }
        guard case .success = await harness.syncer.sync() else {
            Issue.record("the GPS sync should succeed")
            return
        }
        let runs = try harness.store.read { db in
            try ActivityRecord.filter(Column("has_streams") == true).fetchAll(db)
        }
        #expect(!runs.isEmpty)
        #expect(try harness.count(RouteRecord.self) == runs.count)
        for run in runs {
            let parsed = try FitParser.parse(fit, activityId: run.id, fallbackIsRun: true).get()
            let route = try #require(parsed.route)
            // The store keeps route distances as 32-bit floats: compare with the stored form.
            #expect(try harness.store.route(activityId: run.id) == RouteRecord(route).route)
        }

        // The same runs re-imported from a FIT file without GPS (a treadmill run) lose their stale route.
        try harness.store.write { db in
            try db.execute(sql: "UPDATE activity SET has_streams = 0")
        }
        await harness.client.set(fit: try GarminFixtures.data("fit/easy-run-30min.fit"))
        guard case .success = await harness.syncer.sync() else {
            Issue.record("the re-import should succeed")
            return
        }
        #expect(try harness.count(RouteRecord.self) == 0)
    }

    @Test("Demo mode never syncs")
    func demoModeSkips() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        harness.demo.isOn = true
        #expect(await harness.syncer.sync() == .success(newActivities: 0))
        #expect(await harness.client.calls.isEmpty)
    }

    @Test("A widened window resumes the backfill further back from the stored cursor")
    func widenedWindowResumes() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        _ = await harness.syncer.sync()
        let before = try harness.count(ActivityRecord.self)

        harness.preferences.windowDays = 56
        guard case .success(let added) = await harness.syncer.sync() else {
            Issue.record("the wider sync should succeed")
            return
        }
        #expect(added > 0)
        #expect(try harness.count(ActivityRecord.self) == before + added)
        let state = try #require(try harness.store.syncState())
        #expect(state.backfillTargetDate == "2026-10-16")
        #expect(state.backfillCursorDate == "2026-10-16")
        // Only the new range was fetched: the incremental week and the four weeks before the old target.
        let ranges = await harness.client.calls.filter { $0.hasPrefix("activities") }.suffix(2)
        #expect(Array(ranges) == ["activities 2026-12-04 2026-12-10", "activities 2026-10-16 2026-11-12"])
    }

    @Test("A sync after more than a week fetches every day since the last sync (#869)")
    func gapSinceLastSync() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        _ = await harness.syncer.sync()
        // The last success was twelve days before today (2026-12-10), so the last 7 days alone would skip runs.
        var state = try #require(try harness.store.syncState())
        let lastSuccess = try #require(ISO8601DateFormatter().date(from: "2026-11-28T09:00:00Z"))
        state.lastSuccessEpochSec = Int64(lastSuccess.timeIntervalSince1970)
        try harness.store.saveSyncState(state)

        guard case .success = await harness.syncer.sync() else {
            Issue.record("the sync after the gap should succeed")
            return
        }
        let ranges = await harness.client.calls.filter { $0.hasPrefix("activities") }
        #expect(ranges.last == "activities 2026-11-27 2026-12-10")
    }

    @Test("A first sync that stops after its backfill still anchors the next sync's reach-back (#930)")
    func gapAfterFailedFirstSync() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        // The first sync fetches the recent week and the whole backfill, then throttling stops it in the FIT files.
        await harness.client.set(fitFailure: .rateLimited(retryAfterSec: nil))
        #expect(await harness.syncer.sync() == .retry(.rateLimited))
        let state = try #require(try harness.store.syncState())
        #expect(state.backfillComplete)
        #expect(state.lastSuccessEpochSec == Int64(SyncHarness.now.timeIntervalSince1970))

        // Twenty days later: the days since the first sync must be fetched, not only the last week.
        await harness.client.set(fitFailure: nil)
        let later = GarminSyncer(
            client: harness.client, holder: harness.holder, preferences: harness.preferences, demo: harness.demo,
            clock: .pinned(at: SyncHarness.now.addingTimeInterval(20 * 86_400), zone: .gmt), status: harness.status,
            lock: harness.lock)
        guard case .success = await later.sync() else {
            Issue.record("the sync twenty days later should succeed")
            return
        }
        let ranges = await harness.client.calls.filter { $0.hasPrefix("activities") }
        #expect(ranges.last == "activities 2026-12-09 2026-12-30")
    }

    @Test("A broken database fails as unexpected instead of hanging")
    func unexpectedFailure() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        try harness.store.close()
        #expect(await harness.syncer.sync() == .retry(.unexpected))
        #expect(harness.preferences.lastFailure == .unexpected)
        #expect(harness.status.progress == .failed(.unexpected))
    }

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

    @Test("The adaptation step runs after the plan progress, and its failure never fails the sync")
    func adaptationIsBestEffort() async throws {
        let adapter = RecordingAdapter(fails: true)
        let harness = try SyncHarness(adapter: adapter)
        defer { harness.remove() }
        guard case .success = await harness.syncer.sync() else {
            Issue.record("a failing adaptation never fails the sync")
            return
        }
        #expect(adapter.runs == 1)
        try NoPlanAdaptation().afterSync(store: harness.store)
    }
}

/// Counts adaptation runs; optionally fails.
final class RecordingAdapter: PlanAdapting, @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0
    let fails: Bool

    init(fails: Bool) {
        self.fails = fails
    }

    var runs: Int { lock.withLock { count } }

    func afterSync(store: StrideStore) throws {
        lock.withLock { count += 1 }
        if fails { throw SyncFailure.unexpected }
    }
}
