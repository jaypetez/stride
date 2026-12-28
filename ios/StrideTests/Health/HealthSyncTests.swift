import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// Reading Apple Health (IOS-090) into a scratch database through a fake HealthKit: a workout imports with its route
/// and heart-rate streams, once; the same run from Garmin is stored once, Garmin's copy winning; resting heart rate
/// fills the days Garmin has none; nothing is read while it is off, in demo mode or without HealthKit.
@MainActor
@Suite("Apple Health")
struct HealthSyncTests {
    private static let uuid = "8C1F2A4B-0000-4000-8000-000000000001"
    private static let otherUuid = "8C1F2A4B-0000-4000-8000-000000000002"
    /// 2026-12-10T02:00:00Z: no run of the demo season is at night.
    private static let unlistedByGarmin: Int64 = 1_796_868_000_000

    private func setting(_ harness: SyncHarness, isOn: Bool = true) throws -> HealthSetting {
        let setting = HealthSetting(defaults: try #require(UserDefaults(suiteName: harness.suiteName)))
        setting.isOn = isOn
        return setting
    }

    private func syncer(_ harness: SyncHarness, _ source: FakeHealthStore, isOn: Bool = true) throws -> HealthSyncer {
        HealthSyncer(
            source: source, holder: harness.holder, preferences: harness.preferences,
            setting: try setting(harness, isOn: isOn), clock: harness.clock, lock: harness.lock,
            adapter: NoPlanAdaptation())
    }

    private func healthId() throws -> Int64 {
        try StrideEngine.shared.healthActivityId(uuid: Self.uuid)
    }

    private func activity(_ harness: SyncHarness, _ id: Int64) throws -> ActivityRecord? {
        try harness.store.read { db in try ActivityRecord.fetchOne(db, key: id) }
    }

    @Test("A workout imports with its route and heart-rate streams, and reading again changes nothing")
    func importsOnce() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])

        #expect(try await syncer(harness, source).sync() == .success(newRuns: 1))
        let id = try healthId()
        let row = try #require(try activity(harness, id))
        #expect(row.source == StrideStore.healthSource && row.sport == "RUN" && row.hasStreams)
        #expect(row.localDate == "2026-12-09" && row.distanceM == 5_400 && row.avgHr != nil)
        let streams = try #require(try harness.store.streams(of: id))
        #expect(streams.heartRate != nil && streams.distanceM != nil && streams.speedMps != nil)
        let route = try #require(try harness.store.route(activityId: id))
        #expect(route.pointCount >= 2)
        // The sync's recompute ran: the run has metrics.
        #expect(try harness.count(ActivityMetricsRecord.self) == 1)

        let digest = try DatabaseDigest.sha256(harness.store)
        #expect(try await syncer(harness, source).sync() == .success(newRuns: 0))
        #expect(try DatabaseDigest.sha256(harness.store) == digest, "reading the same workout again changes nothing")
        #expect(source.detailReads == [Self.uuid], "a stored workout older than a day is not read again")
    }

    @Test("A run already synced from Garmin is not imported again")
    func garminRunIsNotDuplicated() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let probe = try StrideEngine.shared.healthRun(HealthFixtures.run()).activity
        let garmin = Self.garminCopy(of: probe, id: 21_000_000_003, offsetSec: 20, extraMetres: 30)
        _ = try harness.store.upsertWindow([garmin], wellness: [], fallbackZone: .gmt)

        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        #expect(try await syncer(harness, source).sync() == .success(newRuns: 0))
        #expect(try harness.count(ActivityRecord.self) == 1)
        #expect(try activity(harness, try healthId()) == nil)
    }

    @Test("A Garmin sync replaces the Apple Health copy of a run, so it is stored once")
    func garminSyncReplacesHealthRun() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        _ = try await syncer(harness, FakeHealthStore(workouts: [HealthFixtures.run()])).sync()
        let health = try #require(try activity(harness, try healthId()))
        let probe = try StrideEngine.shared.healthRun(HealthFixtures.run()).activity
        let garmin = Self.garminCopy(of: probe, id: 21_000_000_004, offsetSec: 5, extraMetres: 20)
        let client = StubGarminClient(
            activities: [garmin], wellness: [], fit: try GarminFixtures.data("fit/easy-run-30min.fit"))
        let garminSyncer = GarminSyncer(
            client: client, holder: harness.holder, preferences: harness.preferences, demo: harness.demo,
            clock: harness.clock, status: SyncStatus(), lock: SyncLock())

        #expect(await garminSyncer.sync() == .success(newActivities: 1))
        #expect(try harness.count(ActivityRecord.self) == 1)
        #expect(try activity(harness, health.id) == nil, "the Apple Health copy gave way to Garmin's")
        #expect(try harness.store.route(activityId: health.id) == nil)
        #expect(try harness.store.streams(of: health.id) == nil)
        // An Apple Health run has no FIT file: only Garmin's run was downloaded.
        let calls = await client.calls
        #expect(calls.filter { $0.hasPrefix("fit ") } == ["fit 21000000004"])
    }

    @Test("Resting heart rate fills the days Garmin has none and feeds Today")
    func restingHeartRate() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let garmin = [
            Self.garminDay("2026-12-07", restingHr: 50),
            Self.garminDay("2026-12-08", restingHr: nil),
        ]
        _ = try harness.store.upsertWindow([], wellness: garmin, fallbackZone: .gmt)
        let source = FakeHealthStore(resting: [
            try Self.resting("2026-12-07", 55), try Self.resting("2026-12-08", 52),
            try Self.resting("2026-12-09", 48.6),
        ])

        #expect(try await syncer(harness, source).sync() == .success(newRuns: 0))
        // The rows Today reads for readiness.
        let rows: [TodayWellnessRow] = try harness.store.wellnessDays()
        #expect(rows.map(\.date) == ["2026-12-07", "2026-12-08", "2026-12-09"])
        #expect(rows.map(\.restingHr) == [50, 52, 49], "Garmin's value stays; Apple Health fills the gaps")
        #expect(rows.map(\.source) == ["GARMIN", "GARMIN", StrideStore.healthSource])
        #expect(rows[1].stressAvg == 30, "the rest of Garmin's day is kept")

        // A Garmin sync of the day Apple Health filled replaces the row; its resting HR stays while Garmin has none.
        let later = [Self.garminDay("2026-12-09", restingHr: nil)]
        _ = try harness.store.upsertWindow([], wellness: later, fallbackZone: .gmt)
        let refilled: [TodayWellnessRow] = try harness.store.wellnessDays()
        #expect(refilled.last?.restingHr == 49 && refilled.last?.source == "GARMIN")
    }

    @Test("Nothing is read while Apple Health is off, in demo mode or without HealthKit")
    func readsNothingWhenItShouldNot() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        #expect(try await syncer(harness, source, isOn: false).sync() == .off)

        let missing = FakeHealthStore(workouts: [HealthFixtures.run()], available: false)
        #expect(try await syncer(harness, missing).sync() == .unavailable)

        try harness.holder.switchTo(.demo)
        #expect(try await syncer(harness, source).sync() == .off)
        try harness.holder.switchTo(.real)
        #expect(source.detailReads.isEmpty && missing.detailReads.isEmpty)
        #expect(try harness.count(ActivityRecord.self) == 0)
    }

    @Test("While another sync holds the lock, nothing is read")
    func busy() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        #expect(harness.lock.tryAcquire())
        #expect(try await syncer(harness, source).sync() == .busy)
        harness.lock.release()
        #expect(source.detailReads.isEmpty)
    }

    @Test("Refused read types read as empty: nothing is imported and nothing fails")
    func refusedReads() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        #expect(try await syncer(harness, FakeHealthStore()).sync() == .success(newRuns: 0))
        #expect(try harness.count(ActivityRecord.self) == 0)
        #expect(try harness.count(DailyWellnessRecord.self) == 0)
    }

    @Test("The first read covers the sync window, later ones restart two days before the last")
    func readWindow() throws {
        let harness = try SyncHarness(windowDays: 28)
        defer { harness.remove() }
        let syncer = try syncer(harness, FakeHealthStore())
        #expect(syncer.readFrom() == (try Date("2026-11-13T00:00:00Z", strategy: .iso8601)))
        syncer.setting.lastReadEpochSec = Int64(SyncHarness.now.timeIntervalSince1970)
        // A last read stored before the covered day was: the window is read once more.
        #expect(syncer.readFrom() == (try Date("2026-11-13T00:00:00Z", strategy: .iso8601)))
        syncer.setting.coveredFromEpochSec = Int64(syncer.readFrom().timeIntervalSince1970)
        #expect(syncer.readFrom() == (try Date("2026-12-08T12:00:00Z", strategy: .iso8601)))
        // A longer window than the reads cover is read in full (#1157).
        harness.preferences.windowDays = 56
        #expect(syncer.readFrom() == (try Date("2026-10-16T00:00:00Z", strategy: .iso8601)))
        // Turning Apple Health off forgets the last read, so turning it on reads the window again.
        syncer.setting.isOn = false
        #expect(syncer.setting.lastReadEpochSec == nil && syncer.setting.coveredFromEpochSec == nil)
    }

    @Test("Older runs arrive once access is allowed later or the window is made longer (#1157)")
    func olderRunsArriveLater() async throws {
        let harness = try SyncHarness(windowDays: 28)
        defer { harness.remove() }
        // Access refused: every read is empty, and does not count as the first read.
        let source = FakeHealthStore()
        let syncer = try syncer(harness, source)
        #expect(await syncer.sync() == .success(newRuns: 0))
        #expect(syncer.setting.lastReadEpochSec == nil)

        let day: Int64 = 24 * 60 * 60 * 1_000
        let tenDaysAgo = HealthFixtures.run(start: HealthFixtures.start - 9 * day)
        let older = HealthFixtures.run(uuid: Self.otherUuid, start: HealthFixtures.start - 39 * day)
        source.set(workouts: [tenDaysAgo, older])
        #expect(await syncer.sync() == .success(newRuns: 1))
        #expect(await syncer.sync() == .success(newRuns: 0))
        harness.preferences.windowDays = 56
        #expect(await syncer.sync() == .success(newRuns: 1))
        #expect(try harness.count(ActivityRecord.self) == 2)
    }

    @Test("A run deleted in Apple Health is deleted here, but never because nothing is listed (#1159)")
    func deletedRuns() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let day: Int64 = 24 * 60 * 60 * 1_000
        let kept = HealthFixtures.run()
        let removed = HealthFixtures.run(uuid: Self.otherUuid, start: HealthFixtures.start - 9 * day)
        let source = FakeHealthStore(workouts: [kept, removed])
        let syncer = try syncer(harness, source)
        #expect(await syncer.sync() == .success(newRuns: 2))
        #expect(try harness.count(ActivityMetricsRecord.self) == 2)

        // Access taken away reads as empty: everything stays.
        source.set(workouts: [])
        #expect(await syncer.sync() == .success(newRuns: 0))
        #expect(try harness.count(ActivityRecord.self) == 2)

        source.set(workouts: [kept])
        #expect(await syncer.sync() == .success(newRuns: 0))
        #expect(try activity(harness, try healthId()) != nil)
        #expect(try harness.count(ActivityRecord.self) == 1)
        #expect(try harness.count(ActivityMetricsRecord.self) == 1)
    }

    @Test("Opening the app reads Apple Health too, and waits for a read that is running (#1158)")
    func launchReadsHealth() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run(uuid: Self.uuid, start: Self.unlistedByGarmin)])
        let controller = SyncController(
            status: harness.status, syncer: harness.syncer,
            background: BackgroundSync(syncer: harness.syncer, scheduler: RecordingScheduler(), clock: harness.clock),
            preferences: harness.preferences, health: try syncer(harness, source))

        #expect(harness.lock.tryAcquire(for: .appleHealth))
        let launch = Task { await controller.syncOnLaunch() }
        try await Task.sleep(for: .milliseconds(300))
        #expect(await harness.client.calls.isEmpty, "the Apple Health read still holds the lock")
        harness.lock.release()
        guard case .success = await launch.value else {
            Issue.record("the launch sync should run once the read is done")
            return
        }
        #expect(try activity(harness, try healthId()) != nil)
    }

    @Test("HealthKit is asked for exactly the six read types Stride uses")
    func readTypes() {
        #expect(
            HealthReadType.all
                == [.workouts, .workoutRoutes, .heartRate, .restingHeartRate, .vo2Max, .runningDistance])
        let types = Set(HealthReadType.allCases.map { HealthKitStore.objectType($0).identifier })
        #expect(
            types == [
                "HKWorkoutTypeIdentifier", "HKWorkoutRouteTypeIdentifier", "HKQuantityTypeIdentifierHeartRate",
                "HKQuantityTypeIdentifierRestingHeartRate", "HKQuantityTypeIdentifierVO2Max",
                "HKQuantityTypeIdentifierDistanceWalkingRunning",
            ])
    }

    static func garminCopy(of run: RecordedActivity, id: Int64, offsetSec: Int64, extraMetres: Double)
        -> RecordedActivity
    {
        RecordedActivity(
            id: id, name: "Morning Run", sport: "RUN", startEpochSec: run.startEpochSec + offsetSec,
            timeZone: "Europe/Berlin", durationSec: run.durationSec, movingTimeSec: run.movingTimeSec,
            distanceM: run.distanceM + extraMetres, elevationGainM: nil, avgHr: run.avgHr, maxHr: run.maxHr,
            avgSpeedMps: run.avgSpeedMps, maxSpeedMps: run.maxSpeedMps, avgCadenceSpm: nil, calories: 300,
            source: "GARMIN", hasStreams: false, isRaceFlagged: false)
    }

    /// A resting heart-rate sample at 06:00 UTC on `date`.
    static func resting(_ date: String, _ bpm: Double) throws -> HealthRestingSample {
        HealthRestingSample(
            time: try Date(date + "T06:00:00Z", strategy: .iso8601), bpm: bpm, sourceId: HealthFixtures.watch)
    }

    static func garminDay(_ date: String, restingHr: Int?) -> DailyWellness {
        DailyWellness(
            date: date, restingHr: restingHr, hrvLastNightMs: nil, hrvWeeklyAvgMs: nil, hrvStatus: nil, sleepSec: nil,
            sleepScore: nil, stressAvg: 30, bodyBatteryHigh: nil, bodyBatteryLow: nil, steps: nil, weightKg: nil,
            source: "GARMIN")
    }
}
