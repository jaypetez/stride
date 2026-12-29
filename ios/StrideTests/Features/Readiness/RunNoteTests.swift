import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// A warning sign in the note on how a run felt (#1313; Android `RunFeelCheckInTest`): training stops first, then the page
/// asks, and nothing but a clear "no" or a clinician's clearance ends it.
@MainActor
@Suite("A warning sign in a run's note", .appCheckInsStayEmpty)
struct RunNoteTests {
    static let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)
    static let sign = "chest pain, nearly passed out"

    /// The demo's runs as the runner's own, one of them, and a folder for the answers.
    @MainActor
    struct Kept {
        let rows: StrideStore
        let run: Int64
        let folder: URL
        var file: URL { folder.appending(component: CheckInStore.fileName) }

        /// `daysAgo`: the day of the run, before the fixture's today.
        init(daysAgo: Int = 1) throws {
            rows = try StrideStore.inMemory(.real)
            try DemoMode.load(into: rows, today: PlanFixture.today, fallbackZone: .gmt)
            run = try RunsFixture.routedRun(in: rows).id
            folder = FileManager.default.temporaryDirectory.appending(
                component: "run-note-\(UUID().uuidString)", directoryHint: .isDirectory)
            let day = StrideClock.pinned(at: PlanFixture.now.addingTimeInterval(Double(-daysAgo) * 86_400), zone: .gmt)
            let id = run
            try rows.write { db in
                try db.execute(sql: "UPDATE activity SET local_date = ? WHERE id = ?", arguments: [day.today, id])
            }
        }

        /// The app after a restart.
        func feels() -> RunFeelStore {
            let store = rows
            return RunFeelStore(
                store: { store }, clock: RunNoteTests.clock, checkIns: CheckInStore(directory: folder))
        }

        /// The folder is there and can be read, but nothing can be written to it; or it can be again.
        func setWritable(_ isWritable: Bool) throws {
            let attributes = [FileAttributeKey.posixPermissions: isWritable ? 0o700 : 0o500]
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try FileManager.default.setAttributes(attributes, ofItemAtPath: folder.path())
        }

        func remove() {
            try? setWritable(true)
            try? FileManager.default.removeItem(at: folder)
        }
    }

    static func isStopped(_ feels: RunFeelStore) -> Bool {
        feels.checkIns.summary(.real, clock: clock).stopped
    }

    @Test("It stops training at once, and changing or removing the note ends nothing")
    func stopsFirst() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        let writes = feels.checkIns.writes
        #expect(await model.save(kept.run, effort: 7, note: Self.sign) == false, "the sheet stays")
        #expect(model.asking != nil && !model.failed && model.feel?.note == Self.sign)
        #expect(Self.isStopped(feels) && feels.checkIns.writes > writes, "every page and the widget hear of it")

        model.closed()
        #expect(await model.save(kept.run, effort: 5, note: Self.sign), "the same note is not asked about again")
        #expect(await model.save(kept.run, effort: nil, note: "Fine after all"))
        #expect(await model.save(kept.run, effort: nil, note: nil))
        #expect(Self.isStopped(feels) && Self.isStopped(kept.feels()))
    }

    @Test("Yes and no answer keep the stop; only a no ends it, and never after a restart")
    func theAnswers() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        _ = await model.save(kept.run, effort: nil, note: Self.sign)
        #expect(await model.answerSign(had: true) == false)
        #expect(model.asking == nil && model.notice == .stopped && Self.isStopped(feels))
        try feels.checkIns.clinicianCleared(.real, clock: Self.clock)

        _ = await model.save(kept.run, effort: nil, note: "I fainted")
        #expect(await model.answerSign(had: false))
        #expect(model.asking == nil && model.notice == nil && !Self.isStopped(feels))

        _ = await model.save(kept.run, effort: nil, note: "I fainted, windy")
        let later = kept.feels()
        #expect(try later.deny(.real) == .stopped(saved: true), "closed before the answer")
        #expect(Self.isStopped(later))
    }

    @Test("Severe pain stops without a question, and beside another sign it outlives the no")
    func severePain() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        _ = await model.save(kept.run, effort: nil, note: "severe pain in my shin")
        #expect(model.asking == nil && model.notice == .stopped && Self.isStopped(feels))
        try feels.checkIns.deletePain(in: kept.rows, clock: feels.clock)
        #expect(!Self.isStopped(feels))

        _ = await model.save(kept.run, effort: nil, note: "severe pain and dizzy")
        #expect(await model.answerSign(had: false) == false)
        #expect(model.asking == nil && model.notice == .stopped && Self.isStopped(feels))
    }

    @Test("A run of more than four weeks ago stops nothing, but says what to do")
    func olderRun() async throws {
        let old = try Kept(daysAgo: 29)
        defer { old.remove() }
        let model = RunFeelModel(store: old.feels())
        #expect(await model.save(old.run, effort: nil, note: Self.sign) == false)
        #expect(model.asking == nil && model.notice == .older && model.feel?.note == Self.sign)
        #expect(!Self.isStopped(old.feels()))

        let recent = try Kept(daysAgo: 28)
        defer { recent.remove() }
        let feels = recent.feels()
        #expect(feels.save(recent.run, effort: nil, note: Self.sign).asking != nil)
        #expect(Self.isStopped(feels))
    }

    @Test("An older run never says that training goes on while it is stopped")
    func olderRunBesideAStop() async throws {
        let old = try Kept(daysAgo: 29)
        defer { old.remove() }
        let feels = old.feels()
        let model = RunFeelModel(store: feels)
        // The first try could not read the run, so it stopped training as for a recent one.
        try old.rows.write { db in try db.execute(sql: "ALTER TABLE activity RENAME TO away") }
        #expect(await model.save(old.run, effort: nil, note: Self.sign) == false)
        #expect(model.failed && model.asking != nil && Self.isStopped(feels))
        model.closed()
        try old.rows.write { db in try db.execute(sql: "ALTER TABLE away RENAME TO activity") }
        #expect(await model.save(old.run, effort: nil, note: Self.sign) == false)
        #expect(!model.failed && model.asking == nil && model.notice == .stopped && Self.isStopped(feels))

        try feels.checkIns.clinicianCleared(.real, clock: Self.clock)
        model.closed()
        #expect(await model.save(old.run, effort: nil, note: "I fainted") == false)
        #expect(model.notice == .older && !Self.isStopped(feels))
    }

    @Test("A stop that cannot be saved still holds, and the note waits to be saved again")
    func notSaved() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        try kept.setWritable(false)
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        #expect(await model.save(kept.run, effort: 7, note: Self.sign) == false)
        #expect(model.failed && model.unsaved == RunFeelDraft(effort: 7, note: Self.sign))
        #expect(Self.isStopped(feels) && !Self.isStopped(kept.feels()), "until the app closes")
        #expect(model.asking != nil && model.stopUnsaved, "the question says so")
        #expect(try kept.rows.runFeel(activityId: kept.run) == nil, "its stop would not be screened again")

        model.closed()
        try kept.setWritable(true)
        _ = await model.save(kept.run, effort: 7, note: Self.sign)
        #expect(!model.failed && !model.stopUnsaved && model.unsaved == nil)
        #expect(model.asking != nil, "asked again, or no \"no\" could end it")
        #expect(try kept.rows.runFeel(activityId: kept.run)?.note == Self.sign)
        #expect(Self.isStopped(kept.feels()), "in the file now")
        #expect(await model.answerSign(had: false))
        #expect(!Self.isStopped(feels) && !Self.isStopped(kept.feels()))
    }

    @Test("A yes whose stop cannot be saved says so")
    func yesNotSaved() async throws {
        for savesLater in [false, true] {
            let kept = try Kept()
            defer { kept.remove() }
            try kept.setWritable(false)
            let feels = kept.feels()
            let model = RunFeelModel(store: feels)
            _ = await model.save(kept.run, effort: 7, note: Self.sign)
            if savesLater { try kept.setWritable(true) }
            #expect(await model.answerSign(had: true) == false)
            #expect(model.notice == .stopped && model.stopUnsaved == !savesLater && Self.isStopped(feels))
            #expect(Self.isStopped(kept.feels()) == savesLater)
        }
    }

    @Test("Two quick saves are kept in their order, and the second leaves the question of the first")
    func twoSaves() async throws {
        for second in ["I fainted", "Windy", "I fainted. Windy"] {
            let kept = try Kept()
            defer { kept.remove() }
            let feels = kept.feels()
            let model = RunFeelModel(store: feels)
            let first = Task<Void, Never> { _ = await model.save(kept.run, effort: 7, note: "I fainted") }
            let last = Task<Void, Never> { _ = await model.save(kept.run, effort: 8, note: second) }
            await first.value
            await last.value
            #expect(model.asking != nil && model.feel?.effort == 8 && model.feel?.note == second)
            #expect(await model.answerSign(had: false))
            #expect(!Self.isStopped(feels), "\(second)")
        }
    }

    @Test("A yes stops training again when the stop was cleared meanwhile")
    func yesAfterAClearance() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        _ = await model.save(kept.run, effort: nil, note: Self.sign)
        try feels.checkIns.clinicianCleared(.real, clock: Self.clock)
        #expect(await model.answerSign(had: true) == false)
        #expect(model.notice == .stopped && Self.isStopped(feels) && Self.isStopped(kept.feels()))
    }

    @Test("A yes whose write fails says nothing of the kind while the stop is on file")
    func yesWithTheStopOnFile() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let model = RunFeelModel(store: kept.feels())
        _ = await model.save(kept.run, effort: nil, note: Self.sign)
        try kept.setWritable(false)
        #expect(await model.answerSign(had: true) == false)
        #expect(model.notice == .stopped && !model.stopUnsaved && Self.isStopped(kept.feels()))
    }

    @Test("A yes counts also when its run is gone since")
    func yesWithoutTheRun() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        _ = await model.save(kept.run, effort: nil, note: Self.sign)
        try feels.checkIns.clinicianCleared(.real, clock: Self.clock)
        let run = kept.run
        try kept.rows.write { db in _ = try ActivityRecord.deleteOne(db, key: run) }
        #expect(await model.answerSign(had: true) == false)
        #expect(model.notice == .stopped && !model.stopUnsaved && Self.isStopped(kept.feels()))
    }

    @Test("An answer after the demo was entered closes the sheet and changes neither side", arguments: [true, false])
    func answerOnTheOtherSide(had: Bool) async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let switched = SwitchedStore(kept.rows)
        let checkIns = CheckInStore(directory: kept.folder)
        let model = RunFeelModel(store: RunFeelStore(store: { switched.store }, clock: Self.clock, checkIns: checkIns))
        _ = await model.save(kept.run, effort: nil, note: Self.sign)
        switched.store = try StrideStore.inMemory(.demo)
        #expect(await model.answerSign(had: had))
        #expect(!model.hasNews && checkIns.summary(.real, clock: Self.clock).stopped)
        #expect(!checkIns.summary(.demo, clock: Self.clock).stopped)
    }

    @Test("The note is screened also when its run cannot be read")
    func unreadableRun() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        try kept.rows.write { db in try db.execute(sql: "ALTER TABLE activity RENAME TO away") }
        let result = feels.save(kept.run, effort: nil, note: Self.sign)
        #expect(result.screen == .stops && result.asking != nil && !result.saved)
        #expect(Self.isStopped(feels))
    }

    @Test("In the demo nothing touches the runner's own answers")
    func demo() async throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store).id
        let feels = RunFeelStore(store: { store }, clock: Self.clock, checkIns: CheckInStore())
        try #require(store.mode == .demo)
        #expect(feels.save(run, effort: nil, note: Self.sign).screen != .clear)
        #expect(!Self.isStopped(feels))
        #expect(!feels.save(-1, effort: nil, note: Self.sign).saved, "a run of the other side")
    }
}
