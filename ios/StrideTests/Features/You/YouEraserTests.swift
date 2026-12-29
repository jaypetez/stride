import Foundation
import GRDB
import StrideEngine
import Synchronization
import Testing
import WorkoutKit

@testable import Stride

/// "Delete all data" when something goes wrong (#1284): the databases, the keys, the watch, or the app being closed half
/// way. It deletes everything, or says what is left; it never empties the settings and leaves the runs behind.
@MainActor
@Suite("You: delete all data when something goes wrong", .appCheckInsStayEmpty)
struct YouEraserTests {
    /// What the runner was told.
    private final class Reports: Sendable {
        private let all = Mutex<[WipeLeftovers]>([])
        var said: [WipeLeftovers] { all.withLock { $0 } }
        func add(_ left: WipeLeftovers) { all.withLock { $0.append(left) } }
    }

    /// A Keychain that refuses to delete until told otherwise.
    private final class StuckSecrets: SecretStore {
        let isStuck = Mutex(true)
        let inner = InMemorySecretStore()

        func secret(for key: SecretKey) throws -> Secret? { inner.secret(for: key) }
        func setSecret(_ secret: Secret, for key: SecretKey) throws { inner.setSecret(secret, for: key) }
        func removeSecret(for key: SecretKey) throws { try removeAll() }
        func removeAll() throws {
            if isStuck.withLock({ $0 }) { throw SecretStoreError.keychain(operation: "delete", status: -1) }
            inner.removeAll()
        }
    }

    private static func reporting(_ harness: YouHarness, _ reports: Reports) -> YouServices {
        var services = harness.services
        services.report = { reports.add($0) }
        services.checkIns = CheckInStore(directory: harness.directory)
        return services
    }

    /// The services after a launch at which the database could not be opened (#1284).
    private static func withoutDatabase(_ harness: YouHarness, _ reports: Reports) -> YouServices {
        var services = reporting(harness, reports)
        services.holder = nil
        return services
    }

    @Test("A database that could not be opened at launch is deleted too, sidecars and the demo's included")
    func deleteWithoutOpenDatabase() async throws {
        let reports = Reports()
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        try harness.holder.current.close()
        for mode in StoreMode.allCases {
            for suffix in [""] + StoreFiles.sidecarSuffixes {
                try Data("runs".utf8).write(to: harness.directory.appending(component: mode.fileName + suffix))
            }
        }
        #expect(try harness.files().count == 8)

        let model = YouModel(services: Self.withoutDatabase(harness, reports))
        await model.deleteEverything()
        #expect(model.message == nil)
        #expect(try harness.files().isEmpty)
        #expect(secrets.secret(for: .garminAPIKey) == nil)
        #expect(harness.scheduler.cancelCount == 1)
        #expect(reports.said == [WipeLeftovers(restart: .deleted)], "the runner is told to open Stride again")
        // The next launch: a new, empty database.
        let next = try StoreHolder(mode: .real, directory: harness.directory)
        #expect(try next.current.read { db in try ActivityRecord.fetchCount(db) } == 0)
    }

    @Test("When a database file cannot be deleted it says so and deletes nothing", arguments: [true, false])
    func deleteRefused(opened: Bool) async throws {
        let reports = Reports()
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        try harness.fillRealStore()
        harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        var services = opened ? harness.services : Self.withoutDatabase(harness, reports)
        services.checkIns = CheckInStore()
        try services.checkIns.answer(.cardiac, .real, clock: services.clock)
        let runs = try harness.rowCounts()["activity"]
        // Nothing in a folder that cannot be written to can be deleted.
        let path = harness.directory.path(percentEncoded: false)
        try FileManager.default.setAttributes([.posixPermissions: 0o555], ofItemAtPath: path)
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: path) }

        let model = YouModel(services: services)
        await model.deleteEverything()
        #expect(model.message == YouText.notDeleted)
        #expect(try harness.rowCounts()["activity"] == runs, "the open database stays open")
        #expect(secrets.secret(for: .garminAPIKey) != nil)
        #expect(harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        #expect(services.checkIns.kept(.real).stored != nil)
        #expect(harness.scheduler.cancelCount == 0 && reports.said.isEmpty)
        #expect(YouDataEraser.finishAtLaunch(services: services) && secrets.secret(for: .garminAPIKey) != nil)
    }

    @Test("Files deleted but no new database: the wipe goes on, and asks for a new launch")
    func noNewDatabase() async throws {
        let reports = Reports()
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets, opensNew: { _ in throw CocoaError(.fileWriteOutOfSpace) })
        defer { harness.remove() }
        harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        let model = YouModel(services: Self.reporting(harness, reports))
        await model.deleteEverything()
        #expect(model.message == nil)
        #expect(try harness.files().isEmpty)
        #expect(secrets.secret(for: .garminAPIKey) == nil)
        #expect(!harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        #expect(reports.said == [WipeLeftovers(restart: .deleted)])
    }

    @Test("A wipe that was cut off is finished at the next launch, before anything syncs")
    func cutOff() throws {
        let reports = Reports()
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        try harness.fillRealStore()
        harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        let services = Self.withoutDatabase(harness, reports)
        try services.checkIns.answer(.cardiac, .real, clock: services.clock)
        // An ordinary launch deletes nothing.
        #expect(YouDataEraser.finishAtLaunch(services: services))
        #expect(secrets.secret(for: .garminAPIKey) != nil && services.checkIns.kept(.real).stored != nil)

        // Killed after the marker, with every file still there.
        try harness.holder.current.close()
        try WipeMarker(directory: harness.directory).set(.everything)
        #expect(YouDataEraser.finishAtLaunch(services: services))
        #expect(try harness.files().isEmpty)
        #expect(secrets.secret(for: .garminAPIKey) == nil && services.checkIns.kept(.real).stored == nil)
        #expect(!harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        #expect(reports.said.isEmpty)
    }

    @Test("A key that will not go is said, never called deleted, and goes at the next launch")
    func stuckKey() async throws {
        let reports = Reports()
        let secrets = StuckSecrets()
        try secrets.setSecret(try #require(Secret("key")), for: .garminAPIKey)
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        let services = Self.reporting(harness, reports)
        try services.checkIns.answer(.cardiac, .real, clock: services.clock)
        try await YouDataEraser.wipeEverything(services: services)
        #expect(reports.said == [WipeLeftovers(restart: .unfinished)])
        #expect(services.checkIns.kept(.real).stored == nil, "the others go all the same")

        #expect(!YouDataEraser.finishAtLaunch(services: services), "no database and no sync while the key is there")
        secrets.isStuck.withLock { $0 = false }
        #expect(YouDataEraser.finishAtLaunch(services: services))
        #expect(try secrets.secret(for: .garminAPIKey) == nil)
        #expect(!WipeMarker(directory: harness.directory).isSet)
    }

    @Test("The shared calendar file goes too")
    func temporaryFiles() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let folder = harness.temporary.appending(component: "calendar", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data("plan".utf8).write(to: folder.appending(component: "stride-plan.ics"))
        try await YouDataEraser.wipeEverything(services: harness.services)
        #expect(
            try FileManager.default.contentsOfDirectory(atPath: harness.temporary.path(percentEncoded: false)) == [])
    }

    @Test("Leaving the demo works without an open database, so that everything can be deleted")
    func leaveDemoWithoutDatabase() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let services = Self.withoutDatabase(harness, Reports())
        services.demoPreferences.isOn = true
        try Data("demo".utf8).write(to: StoreFiles.databaseURL(.demo, in: harness.directory))
        let model = YouModel(services: services)
        await model.exitDemo()
        #expect(model.message == YouText.demoRemoved && model.state?.demoOn == false)
        #expect(!(try harness.files()).contains(StoreMode.demo.fileName))
        await model.deleteEverything()
        #expect(try harness.files().isEmpty)
    }

    // MARK: - The Apple Watch

    /// One workout on the watch, sent by Stride.
    private static func send(_ harness: YouHarness) async {
        let plan = WorkoutPlan(.goal(SingleGoalWorkout(activity: .running, goal: .open)))
        await harness.watch.schedule(plan, at: DateComponents(year: 2026, month: 12, day: 11))
        WatchSendMemory(defaults: harness.defaults).sentKey = "plan#1@2026-12-10"
    }

    @Test("Workouts sent to the Apple Watch are removed, and without permission the runner is told")
    func watch() async throws {
        for state in [WatchAuthorization.authorized, .denied] {
            let reports = Reports()
            let harness = try YouHarness(watch: FakeWatchScheduler(state))
            defer { harness.remove() }
            await Self.send(harness)
            try await YouDataEraser.wipeEverything(services: Self.reporting(harness, reports))
            #expect(harness.watch.plans.isEmpty == (state == .authorized))
            #expect(reports.said == (state == .authorized ? [] : [WipeLeftovers(watch: true)]))
            #expect(WatchSendMemory(defaults: harness.defaults).sentKey == nil)
            #expect(harness.watch.requestCount == 0, "it never asks for permission")
        }
    }

    @Test("A wipe cut off at the watch still tells the runner, and leaves what was entered since alone")
    func cutOffAtTheWatch() async throws {
        for step in [WipeStep.everythingAndWatch, .watch] {
            let reports = Reports()
            let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
            let harness = try YouHarness(secrets: secrets, watch: FakeWatchScheduler(.denied))
            defer { harness.remove() }
            harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
            let marker = WipeMarker(directory: harness.directory)
            try marker.set(step)
            #expect(YouDataEraser.finishAtLaunch(services: Self.withoutDatabase(harness, reports)))
            let isKept = step == .watch
            #expect((secrets.secret(for: .garminAPIKey) != nil) == isKept)
            #expect(harness.defaults.bool(forKey: PreferenceKey.onboardingComplete) == isKept)
            #expect(try harness.files().contains(StoreMode.real.fileName) == isKept)
            for _ in 0..<200 where reports.said.isEmpty {
                try await Task.sleep(for: .milliseconds(10))
            }
            #expect(reports.said == [WipeLeftovers(watch: true)] && !marker.isSet)
        }
    }

    @Test("Before the first unlock nothing is finished and the marker stays")
    func beforeFirstUnlock() throws {
        let reports = Reports()
        let harness = try YouHarness()
        defer { harness.remove() }
        harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        let marker = WipeMarker(directory: harness.directory)
        try marker.set(.everything)
        // Unreadable, as a protected file is then.
        let path = harness.directory.appending(component: WipeMarker.fileName).path(percentEncoded: false)
        try FileManager.default.setAttributes([.posixPermissions: 0o000], ofItemAtPath: path)
        let services = Self.withoutDatabase(harness, reports)
        #expect(!YouDataEraser.finishAtLaunch(services: services), "no database and no sync")
        #expect(marker.isSet && harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        #expect(reports.said == [WipeLeftovers(restart: .unfinished)])

        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: path)
        #expect(YouDataEraser.finishAtLaunch(services: services))
        #expect(!harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
    }

    /// A watch that never answers.
    private struct SilentWatch: WatchWorkoutScheduling {
        let isSupported = true
        func authorization() async -> WatchAuthorization {
            try? await Task.sleep(for: .seconds(3_600))
            return .denied
        }
        func requestAuthorization() async -> WatchAuthorization { .denied }
        func scheduledWorkouts() async -> [ScheduledWorkoutPlan] { [] }
        func schedule(_ plan: WorkoutPlan, at date: DateComponents) async {}
        func remove(_ plan: WorkoutPlan, at date: DateComponents) async {}
    }

    @Test("A watch that does not answer does not hold up the wipe")
    func silentWatch() async {
        // Turns of its own: this watch would hold up every other test's for ever.
        let turns = WatchTurns()
        #expect(!(await WatchWipe.run(SilentWatch(), wasSent: true, limit: .milliseconds(20), turns: turns)))
        #expect(await WatchWipe.run(SilentWatch(), wasSent: false, limit: .milliseconds(20), turns: turns))
        #expect(await WatchWipe.run(FakeWatchScheduler(.denied, supported: false), wasSent: true))
    }
}

extension YouEraserTests {
    @Test("Pain, illness, the days they held, how a morning felt and a plan deleted for one undo all go")
    func everyAnswer() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.fillRealStore()
        let services = Self.reporting(harness, Reports())
        let store = harness.holder.current
        _ = try PlanLoader.create(PlanFixture.tenK, context: PlanFixture.context(store))
        try services.checkIns.answer(.systemic, .real, clock: services.clock)
        try services.checkIns.answer(
            PainReport(area: .knee, severity: .severe, changesStride: true), in: store, clock: services.clock)
        // An answer of the version before the pain check-in, which would count again without the new file.
        let old = harness.directory.appending(component: CheckInStore.oldFileName)
        try Data("an old answer".utf8).write(to: old)
        try store.saveSelfReport(StoreSamples.selfReport)
        try store.deletePlanForUndo()
        #expect(try harness.files().contains(CheckInStore.fileName))

        try await YouDataEraser.wipeEverything(services: services)
        #expect(try harness.files().isDisjoint(with: [CheckInStore.fileName, CheckInStore.oldFileName]))
        for checkIns in [services.checkIns, CheckInStore(directory: harness.directory)] {
            #expect(checkIns.kept(.real).stored == nil && !checkIns.canTakeBack(.real, clock: services.clock))
        }
        #expect(try harness.rowCounts().values.allSatisfy { $0 == 0 })
        #expect(try harness.holder.current.deletedPlan() == nil)
    }
}
