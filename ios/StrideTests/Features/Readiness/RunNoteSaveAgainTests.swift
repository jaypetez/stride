import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The stop for a warning sign in a run's note that could not be saved (#1322; Android `RunFeelCheckInTest`): what the page
/// offers has to save it, or the next start of the app would show normal training.
@MainActor
@Suite("Try again for a stop that is not saved", .appCheckInsStayEmpty)
struct RunNoteSaveAgainTests {
    private typealias Kept = RunNoteTests.Kept

    @Test("Under the question it saves the note and its stop, and the question stays")
    func underTheQuestion() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        try kept.setWritable(false)
        let model = RunFeelModel(store: kept.feels())
        _ = await model.save(kept.run, effort: 7, note: "I fainted")
        #expect(await model.saveStop(kept.run) == false)
        #expect(model.stopUnsaved && model.asking != nil && !model.isSavingStop, "the phone is still full")
        #expect(!RunNoteTests.isStopped(kept.feels()))

        try kept.setWritable(true)
        #expect(await model.saveStop(kept.run) == false)
        #expect(!model.stopUnsaved && model.asking != nil && model.unsaved == nil)
        #expect(try kept.rows.runFeel(activityId: kept.run)?.note == "I fainted")
        #expect(RunNoteTests.isStopped(kept.feels()), "after a restart too")
    }

    @Test("After a yes that could not be saved")
    func afterAYes() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        try kept.setWritable(false)
        let model = RunFeelModel(store: kept.feels())
        _ = await model.save(kept.run, effort: 7, note: "I fainted")
        _ = await model.answerSign(had: true)
        #expect(model.notice == .stopped && model.stopUnsaved)

        try kept.setWritable(true)
        #expect(await model.saveStop(kept.run) == false)
        #expect(!model.stopUnsaved && model.hasNews)
        #expect(RunNoteTests.isStopped(kept.feels()))
    }

    @Test("After a yes whose note is kept already")
    func withoutADraft() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        let model = RunFeelModel(store: feels)
        _ = await model.save(kept.run, effort: 7, note: "I fainted")
        try feels.checkIns.clinicianCleared(.real, clock: RunNoteTests.clock)
        try kept.setWritable(false)
        _ = await model.answerSign(had: true)
        #expect(model.stopUnsaved && model.unsaved == nil)

        try kept.setWritable(true)
        #expect(await model.saveStop(kept.run) == false)
        #expect(!model.stopUnsaved && model.notice == .stopped && RunNoteTests.isStopped(kept.feels()))
    }

    @Test("It saves the stop also when the run is gone since")
    func withoutTheRun() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        try kept.setWritable(false)
        let model = RunFeelModel(store: kept.feels())
        _ = await model.save(kept.run, effort: 7, note: "I fainted")
        let run = kept.run
        try kept.rows.write { db in _ = try ActivityRecord.deleteOne(db, key: run) }
        try kept.setWritable(true)
        _ = await model.saveStop(kept.run)
        #expect(!model.stopUnsaved && RunNoteTests.isStopped(kept.feels()))
    }

    @Test("A stop for pain on file does not hide it")
    func besidePainOnFile() async throws {
        let kept = try Kept()
        defer { kept.remove() }
        let feels = kept.feels()
        _ = feels.save(kept.run, effort: nil, note: "severe pain in my shin")
        try kept.setWritable(false)
        let model = RunFeelModel(store: feels)
        _ = await model.save(kept.run, effort: nil, note: "I fainted")
        #expect(model.asking != nil && model.stopUnsaved)
        let clock = RunNoteTests.clock
        #expect(!kept.feels().checkIns.summary(.real, clock: clock).needsClearance, "only the pain is left")

        try kept.setWritable(true)
        _ = await model.saveStop(kept.run)
        #expect(!model.stopUnsaved && kept.feels().checkIns.summary(.real, clock: clock).needsClearance)
    }
}
