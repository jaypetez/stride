import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// How many reads were started.
private final class ReadCount: Sendable {
    private let count = Mutex(0)

    func next() -> Int {
        count.withLock {
            $0 += 1
            return $0
        }
    }
}

/// The plan screen's model (IOS-046, Android `PlanViewModel`): the form's defaults, its checks, creating and
/// deleting a plan.
@MainActor
@Suite("Plan model", .appCheckInsStayEmpty)
struct PlanModelTests {
    @Test("The form opens on the engine's default race date and build length")
    func formDefaults() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.store()))
        #expect(model.phase == .loading)
        await model.load()
        let snapshot = try #require(model.snapshot)
        #expect(model.form.raceDate == "2027-03-04")
        #expect(model.form.buildWeeks == 8)
        #expect(model.form.runDays == 5)
        #expect(model.form.longRunDay == 7)
        #expect(snapshot.seed != nil)
    }

    @Test("A read from before a stop that ends last does not bring the plan back")
    func anOlderReadIsDropped() async throws {
        let context = PlanFixture.context(try PlanFixture.storeWithPlan())
        let gate = AsyncStream.makeStream(of: Void.self)
        let started = AsyncStream.makeStream(of: Void.self)
        let reads = ReadCount()
        let model = PlanModel(context: context) { context, engine in
            let snapshot = await PlanModel.readStore(context, engine)
            if reads.next() == 1 {
                started.continuation.finish()
                for await _ in gate.stream {}
            }
            return snapshot
        }
        let old = Task { await model.load() }
        for await _ in started.stream {}
        let store = try #require(context.store())
        try context.checkIns.answer(.cardiac, store.mode, clock: context.clock)
        await model.load()
        #expect(model.snapshot?.isStopped == true)
        gate.continuation.finish()
        await old.value
        #expect(model.snapshot?.isStopped == true, "the older read ended last")
    }

    @Test("A goal time or custom distance that does not parse stops the form with a message")
    func badFieldsAreCaught() async throws {
        let model = PlanModel(context: PlanFixture.context(nil))
        await model.load()
        model.form.goalTime = "1:75"
        #expect(model.request() == nil)
        #expect(model.error == PlanBuilderText.goalTimeError)
        model.form.goalTime = "45:00"
        model.setDistance(.custom)
        #expect(model.error == nil)
        model.form.customDistance = "0.2"
        #expect(model.request() == nil)
        #expect(model.error == PlanBuilderText.customDistanceError(.metric))
        model.form.customDistance = "15"
        let request = try #require(model.request())
        #expect(request.distance == .custom)
        #expect(request.customDistanceM == 15_000)
        #expect(request.goalTimeSec == 2_700)
        #expect(request.raceDate == "2027-03-04")
    }

    @Test("A build request carries its weeks and availability; the weeks stay within 4 to 16")
    func buildRequests() async throws {
        let model = PlanModel(context: PlanFixture.context(nil))
        await model.load()
        model.setKind(.build)
        model.setBuildWeeks(40)
        #expect(model.form.buildWeeks == 16)
        model.setBuildWeeks(1)
        #expect(model.form.buildWeeks == 4)
        model.setRunDays(3)
        model.setLongRunDay(6)
        let request = try #require(model.request())
        #expect(request.kind == .build)
        #expect(request.weeks == 4)
        #expect(request.preferences == PlanPreferences(runDaysPerWeek: 3, longRunDay: 6))
    }

    @Test("Create shows the plan; a race too soon shows why; delete brings the form back")
    func createAndDelete() async throws {
        let store = try PlanFixture.store()
        let model = PlanModel(context: PlanFixture.context(store))
        await model.load()
        model.form.raceDate = "2026-12-13"
        await model.create()
        #expect(model.error?.contains("2026-12-20") == true)
        #expect(model.snapshot?.saved == nil)
        model.form.raceDate = "2027-03-07"
        await model.create()
        #expect(model.error == nil)
        #expect(model.notSaved == nil)
        #expect(model.snapshot?.saved?.view.distance == "10k")
        await model.delete()
        #expect(model.snapshot?.saved == nil)
        #expect(try store.savedPlan() == nil)
    }

    @Test("A model built from a snapshot shows it straight away")
    func snapshotModel() throws {
        let snapshot = try PlanLoader.load(context: PlanFixture.context(nil))
        let model = PlanModel(snapshot: snapshot, context: PlanFixture.context(nil))
        #expect(model.snapshot == snapshot)
        #expect(model.form.raceDate == snapshot.defaults.defaultRaceDate)
    }

    @Test("A load that ends after a newer one does not bring its older plan back")
    func theNewestLoadWins() async throws {
        let units = Mutex(Units.metric)
        let isReading = Mutex(false)
        let release = DispatchSemaphore(value: 0)
        var context = PlanFixture.context(nil)
        // The first read waits after it has taken the units.
        context.units = {
            let now = units.withLock { $0 }
            guard !Thread.isMainThread else { return now }
            let isFirst = isReading.withLock { reading in
                defer { reading = true }
                return !reading
            }
            if isFirst { release.wait() }
            return now
        }
        let model = PlanModel(context: context)
        let older = Task { await model.load() }
        while !isReading.withLock({ $0 }) { try await Task.sleep(for: .milliseconds(5)) }
        units.withLock { $0 = .imperial }
        await model.load()
        #expect(model.snapshot?.units == .imperial)
        release.signal()
        await older.value
        #expect(model.snapshot?.units == .imperial)
    }

    @Test("A check-in answer loads the plan once, for its own screen and for every listener")
    func oneAnswerGivesOneLoad() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.storeWithPlan()))
        await model.load()
        let before = model.reads
        await model.changeCheckIn { checkIns, store, clock in
            try checkIns.answer(.cardiac, store.mode, clock: clock)
            // The listener of another window, before this screen loads.
            Task { @MainActor in await model.load() }
        }
        #expect(model.reads == before + 1)
        #expect(model.snapshot?.saved?.checkIn?.stopped == true)

        async let screen: Void = model.load()
        async let listener: Void = model.load()
        _ = await (screen, listener)
        #expect(model.reads == before + 2)
    }

    @Test("A model kept across appears shows the database and units of its latest load (#921)")
    func reloadFollowsTheStore() async throws {
        // On iPhone the Plan tab keeps its model, so every appear must reload it: this is what each reload sees.
        let open = OpenStore(try PlanFixture.store())
        let context = PlanContext(
            store: { open.store }, clock: .pinned(at: PlanFixture.now, zone: .gmt), units: { open.units })
        let model = PlanModel(context: context)
        await model.load()
        #expect(model.snapshot?.saved == nil)
        #expect(model.snapshot?.units == .metric)

        // "Try the demo" opened another database, and You switched to miles.
        open.store = try PlanFixture.storeWithPlan()
        open.units = .imperial
        await model.load()
        #expect(model.snapshot?.saved?.view.distance == "10k")
        #expect(model.snapshot?.units == .imperial)
    }

    @Test("The demo's form opens without the runner's own race, and the real one with it again (IOS-135)")
    func demoHasNoRace() async throws {
        let suite = "PlanModelTests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let half = try #require(StrideEngine.shared.profileRaceDistances.first { $0.key == "half" })
        var profile = RunnerProfile()
        profile.raceGoal = ProfileRaceGoal(distanceM: half.metres, date: "2027-04-11")
        let open = OpenStore(try StrideStore.inMemory(.demo))
        var context = PlanContext(
            store: { open.store }, clock: .pinned(at: PlanFixture.now, zone: .gmt), units: { .metric })
        context.preferences = SyncPreferences(defaults: defaults)
        context.preferences.profile = profile

        let model = PlanModel(context: context)
        await model.load()
        #expect(model.form.distance == .tenK && model.form.raceDate == "2027-03-04")
        open.store = try StrideStore.inMemory()
        await model.load()
        #expect(model.form.distance == .half && model.form.raceDate == "2027-04-11")
        // What the runner typed stays while the same database is open.
        model.form.raceDate = "2027-05-02"
        await model.load()
        #expect(model.form.raceDate == "2027-05-02")
        open.store = try StrideStore.inMemory(.demo)
        await model.load()
        #expect(model.form.distance == .tenK && model.form.raceDate == "2027-03-04")
    }
}

/// The store and units a test context reads, changed between loads.
private final class OpenStore: @unchecked Sendable {
    var store: StrideStore
    var units: Units = .metric

    init(_ store: StrideStore) {
        self.store = store
    }
}
