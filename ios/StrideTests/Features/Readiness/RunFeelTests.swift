import Foundation
import StrideEngine
import Testing

@testable import Stride

/// "How did it feel?" after a run (IOS-123; Android `RunFeelRepositoryTest`): kept, changed and removed, in the export the
/// runner makes and in nothing the coach is sent.
@MainActor
@Suite("How a run felt", .appCheckInsStayEmpty)
struct RunFeelTests {
    private static let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)

    /// A store with the demo's runs, and one of them.
    @MainActor
    private struct Kept {
        let rows: StrideStore
        let checkIns: CheckInStore
        let feels: RunFeelStore
        let run: Int64

        init() throws {
            let store = try RunsFixture.store()
            rows = store
            checkIns = CheckInStore()
            feels = RunFeelStore(store: { store }, clock: RunFeelTests.clock, checkIns: checkIns)
            run = try RunsFixture.routedRun(in: store).id
        }
    }

    @Test("An answer is kept, changed and removed")
    func keepChangeRemove() async throws {
        let kept = try Kept()
        let (rows, run) = (kept.rows, kept.run)
        let model = RunFeelModel(store: kept.feels)
        #expect(!model.isReady, "nothing is asked before the stored answer is read")
        await model.load(run)
        #expect(model.isReady && model.feel == nil)

        #expect(await model.save(run, effort: 7, note: "  Heavy legs \n"))
        #expect(model.feel?.effortText == "7 of 10, hard" && model.feel?.note == "Heavy legs")
        #expect(try rows.runFeel(activityId: run)?.updatedAt == Self.clock.nowISO)

        #expect(await model.save(run, effort: nil, note: "Windy"))
        #expect(model.feel?.effort == nil && model.feel?.note == "Windy")

        #expect(await model.save(run, effort: nil, note: nil))
        #expect(model.feel == nil && !model.failed)
        #expect(try rows.runFeel(activityId: run) == nil)
    }

    @Test("An effort off the scale and a store that cannot be opened are not saved, and say so")
    func notSaved() async throws {
        let kept = try Kept()
        let (rows, run) = (kept.rows, kept.run)
        let model = RunFeelModel(store: kept.feels)
        #expect(await model.save(run, effort: 11, note: nil) == false)
        #expect(model.failed)
        #expect(try rows.runFeel(activityId: run) == nil)

        let closed = RunFeelModel(store: RunFeelStore(store: { nil }, clock: Self.clock, checkIns: CheckInStore()))
        await closed.load(run)
        #expect(!closed.isReady, "no invitation over an answer that could not be read")
        #expect(await closed.save(run, effort: 5, note: nil) == false)
        closed.opened()
        #expect(!closed.failed)
    }

    @Test("Only a run is asked about")
    func onlyRuns() async throws {
        let kept = try Kept()
        let (rows, run) = (kept.rows, kept.run)
        try rows.write { db in
            try db.execute(sql: "UPDATE activity SET sport = 'STRENGTH' WHERE id = ?", arguments: [run])
        }
        let model = RunFeelModel(store: kept.feels)
        await model.load(run)
        #expect(!model.isReady)
        await model.load(-1)
        #expect(!model.isReady)
    }

    @Test("A note stops where the engine cuts it, and never inside a character")
    func noteLimit() {
        let limit = RunFeel.noteLimit
        #expect(RunFeel.limited("short") == "short")
        #expect(RunFeel.limited(String(repeating: "a", count: limit + 1)).utf16.count == limit)
        let wide = RunFeel.limited("a" + String(repeating: "\u{1F3C3}", count: limit))
        #expect(wide.utf16.count == limit - 1 && !wide.contains("\u{FFFD}"))
    }

    @Test("The effort and the note are in the export, and in no request to the coach")
    func whereItGoes() async throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let holder = try StoreHolder(mode: .real, directory: directory.url)
        let store = holder.current
        try DemoMode.load(into: store, today: PlanFixture.today, fallbackZone: .gmt)
        let run = try RunsFixture.routedRun(in: store).id
        let progress = FitnessSource(
            store: { store }, profile: { RunnerProfile() }, kept: { _ in KeptCheckIns(stored: nil) }, clock: Self.clock)
        let coach = StoreCoachFactsSource(holder: holder, clock: Self.clock, progress: progress)
        let before = try #require(try await coach.facts(for: .activity, activityId: run)).json

        let feels = RunFeelStore(store: { store }, clock: Self.clock, checkIns: CheckInStore())
        #expect(feels.save(run, effort: 9, note: "Zebra crossing pain").saved)
        #expect(try #require(try await coach.facts(for: .activity, activityId: run)).json == before)

        let export = try YouDataExporter.json(store, profile: RunnerProfile(), at: "2026-12-10T12:00:00Z")
        #expect(export.contains("Zebra crossing pain"))
        #expect(feels.save(run, effort: nil, note: nil).saved)
        #expect(
            try !YouDataExporter.json(store, profile: RunnerProfile(), at: "2026-12-10T12:00:00Z").contains("Zebra"))
    }
}
