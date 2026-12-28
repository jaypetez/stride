import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The source and its import (IOS-135): nothing is asked for before it was chosen, and the last step says how the
/// import stands, as Android's `OnboardingImportTest`.
@MainActor
@Suite("Onboarding: the source and its import")
struct OnboardingImportTests {
    private static let found = ImportedRuns(runs: 3)
    private static let connected = OnboardingImportFacts(garminConnected: true, found: found)

    private static func garmin(_ sync: SyncProgress, hasSynced: Bool = false) -> OnboardingImport {
        .of(.garmin, facts: connected, sync: sync, hasSynced: hasSynced)
    }

    // MARK: - What is asked for

    @Test(
        "Walking to the end asks for no permission, saves no profile and connects nothing",
        arguments: OnboardingSource.allCases)
    func nothingIsAskedForByItself(source: OnboardingSource) throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: source)
        #expect(harness.model.step == .finish)
        #expect(harness.health.requested.isEmpty && !harness.health.observing)
        #expect(harness.notifier.requestCount == 0)
        #expect(!harness.services.you.healthSetting.isOn && !harness.services.you.syncPreferences.hasProfile)
    }

    @Test("Garmin opens its page with the profile saved; the way back is the last step")
    func connectGarmin() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: .garmin)
        harness.model.profile.form.maxHr = "190"
        await harness.model.connect()
        #expect(harness.model.path.last == .connectGarmin && harness.model.step == .finish)
        #expect(harness.services.you.syncPreferences.profile.maxHr == 190)
        #expect(harness.health.requested.isEmpty && harness.notifier.requestCount == 0)
        #expect(!harness.store.onboardingComplete)
        // Closed on Garmin's page: it opens on the last step.
        harness.relaunch()
        #expect(harness.model.path == OnboardingPage.path(to: .finish))
    }

    @Test("Stride syncs by itself only once Connect Garmin was tapped, or the first start is finished")
    func syncsByItself() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let drafts = harness.services.you.drafts
        #expect(!harness.store.maySync(drafts: drafts), "nothing entered yet")
        harness.walk(to: .finish, source: .files)
        await harness.model.connect {}
        #expect(!harness.store.maySync(drafts: drafts), "a file is not Garmin")
        harness.model.source = .garmin
        #expect(!harness.store.maySync(drafts: drafts), "picked, not connected")
        await harness.model.connect()
        #expect(harness.store.maySync(drafts: drafts))
        harness.relaunch()
        harness.model.disclaimerAccepted = true
        #expect(harness.store.maySync(drafts: drafts), "after Stride was opened again")
        harness.model.source = .later
        #expect(!harness.store.maySync(drafts: drafts), "another source since")
        #expect(await harness.model.finish(.today) == .today)
        #expect(harness.store.maySync(drafts: drafts))
    }

    @Test("A key an earlier install left counts once Connect Garmin was tapped, so the button is there")
    func leftoverKey() async throws {
        let secrets = InMemorySecretStore()
        let harness = try OnboardingHarness(secrets: secrets)
        defer { harness.remove() }
        let key = try #require(Secret("gpk-test"))
        try GarminConnectionStore(secrets: secrets, preferences: harness.services.you.syncPreferences)
            .save(key: key, expiry: "2027-01-09")
        harness.walk(to: .finish, source: .garmin)
        await harness.model.refresh()
        #expect(!harness.model.facts.garminConnected && harness.importState() == .notConnected)
        await harness.model.connect()
        await harness.model.refresh()
        #expect(harness.model.facts.garminConnected && harness.importState() == .starting)
        harness.relaunch()
        await harness.model.refresh()
        #expect(harness.importState() == .starting, "after Stride was opened again")
    }

    @Test("Apple Health asks for reading once its button is tapped, reads, and says what it found")
    func connectAppleHealth() async throws {
        let harness = try OnboardingHarness(health: FakeHealthStore(workouts: [HealthFixtures.run()]))
        defer { harness.remove() }
        harness.walk(to: .finish, source: .appleHealth)
        #expect(harness.importState() == .notConnected)
        await harness.model.connect()
        #expect(harness.health.requested == [HealthReadType.all] && harness.health.observing)
        #expect(harness.notifier.requestCount == 0)
        guard case .done(let found) = harness.importState() else {
            Issue.record("not done: \(harness.importState())")
            return
        }
        #expect(found == ImportedRuns(runs: 1, since: "2026-12-09", longest: "5.4", distanceUnit: "km"))
    }

    @Test("Refused reading looks like no runs; a sheet that cannot be shown says so and leaves Apple Health off")
    func refusedAppleHealth() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: .appleHealth)
        harness.health.set(refuse: true)
        await harness.model.connect()
        #expect(harness.model.failure == YouText.healthNotAllowed && !harness.model.working)
        #expect(!harness.services.you.healthSetting.isOn && harness.importState() == .notConnected)
        harness.health.set(refuse: false)
        await harness.model.connect()
        #expect(harness.model.failure == nil)
        #expect(harness.importState() == .done(ImportedRuns(distanceUnit: "km")))
        #expect(OnboardingText.nothing(.appleHealth).contains("Health app"))
    }

    @Test("Without HealthKit there is no Apple Health to pick")
    func withoutHealthKit() throws {
        let harness = try OnboardingHarness(health: FakeHealthStore(available: false))
        defer { harness.remove() }
        #expect(harness.model.sources == [.garmin, .files, .demo, .later])
    }

    @Test("FIT files open the picker, and an import during the first start opens no other page")
    func files() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: .files)
        var picks = 0
        await harness.model.connect { picks += 1 }
        #expect(picks == 1 && harness.services.you.syncPreferences.hasProfile)

        let you = harness.services.you
        // The metrics are being rebuilt for the saved profile, which holds the lock for a moment.
        while you.lock.isHeld { try await Task.sleep(for: .milliseconds(20)) }
        let center = ImportCenter(
            importer: FitImporter(
                holder: harness.you.holder, preferences: you.syncPreferences, clock: you.clock, lock: SyncLock()))
        await center.importFiles(
            [GarminFixtures.resources.appendingPathComponent("fit/easy-run-30min.fit")], into: nil)
        #expect(center.finishedImports == 1)
        await harness.model.refresh()
        #expect(harness.model.facts.found.runs == 1)
        #expect(harness.importState() == .done(harness.model.facts.found))
    }

    // MARK: - How it stands

    @Test("Garmin follows its sync")
    func garminFollowsItsSync() {
        #expect(OnboardingImport.of(.garmin, facts: OnboardingImportFacts()) == .notConnected)
        #expect(Self.garmin(.idle) == .starting)
        #expect(
            Self.garmin(.running(.checking, done: 0, total: 0))
                == .running(label: SyncPhase.checking.label, share: nil, runs: 3), "no share while the size is unknown")
        #expect(
            Self.garmin(.running(.details, done: 2, total: 8))
                == .running(label: SyncPhase.details.label, share: .init(done: 2, total: 8), runs: 3))
        #expect(Self.garmin(.succeeded(atEpochSec: 1, newActivities: 3)) == .done(Self.found))
        #expect(Self.garmin(.idle, hasSynced: true) == .done(Self.found), "after Stride was opened again")
    }

    @Test("Only a key problem sends back to the key; the launch's sync without a key is no failure")
    func garminFailures() {
        #expect(
            Self.garmin(.failed(.keyInvalid)) == .failed(message: SyncFailure.keyInvalid.message, reconnect: true))
        #expect(Self.garmin(.failed(.offline)) == .failed(message: SyncFailure.offline.message, reconnect: false))
        #expect(Self.garmin(.failed(.keyMissing)) == .starting)
    }

    @Test("Apple Health follows its own read, not Garmin's sync")
    func healthFollowsItsRead() {
        let facts = OnboardingImportFacts(healthOn: true, found: Self.found)
        func state(_ read: OnboardingImport.HealthRead) -> OnboardingImport {
            .of(.appleHealth, facts: facts, sync: .failed(.keyInvalid), health: read)
        }
        #expect(state(.idle) == .starting)
        #expect(state(.reading) == .running(label: OnboardingText.readingHealth, share: nil, runs: 3))
        #expect(state(.ended(.success(newRuns: 3))) == .done(Self.found))
        #expect(state(.ended(.failed)) == .failed(message: OnboardingText.healthFailed, reconnect: false))
    }

    @Test("Files are done once there are runs; the demo and not now import nothing")
    func theOthers() {
        let some = OnboardingImportFacts(garminConnected: true, healthOn: true, found: Self.found)
        #expect(OnboardingImport.of(.files, facts: OnboardingImportFacts()) == .notConnected)
        #expect(OnboardingImport.of(.files, facts: some) == .done(Self.found))
        #expect(OnboardingImport.of(.files, facts: some, importingFiles: true).isUnderWay)
        for source in [OnboardingSource.demo, .later, nil] {
            #expect(OnboardingImport.of(source, facts: some, hasSynced: true) == .notConnected)
        }
    }

    @Test("The demo season's summary is Android's")
    func demoSeasonSummary() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.fillRealStore()
        let facts = OnboardingImportFacts.read(harness.services, units: .metric)
        #expect(
            facts.found
                == ImportedRuns(runs: 103, since: "2026-06-09", longest: "20.5", distanceUnit: "km", races: 2))
        #expect(!facts.garminConnected && !facts.healthOn)
    }
}
