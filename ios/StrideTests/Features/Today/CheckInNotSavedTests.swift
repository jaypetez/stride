import Foundation
import StrideEngine
import Testing

@testable import Stride

/// An answer that adds a hold counts at once, saved or not; one that would end or ease a hold only once it is saved.
@Suite("A check-in that cannot be saved", .appCheckInsStayEmpty)
struct CheckInNotSavedTests {
    private static func clock(day: Int = 0) -> StrideClock {
        .pinned(at: PlanFixture.now.addingTimeInterval(Double(day) * 86_400), zone: .gmt)
    }

    private static func knee(_ severity: PainReport.Severity, note: String? = nil) -> PainReport {
        PainReport(area: .knee, severity: severity, changesStride: false, since: clock().today, note: note)
    }

    /// A folder of its own for the answer's file.
    private struct Folder {
        let url = FileManager.default.temporaryDirectory.appending(
            component: "check-in-\(UUID().uuidString)", directoryHint: .isDirectory)
        var file: URL { url.appending(component: CheckInStore.fileName) }
        func remove() {
            try? setWritable(true)
            try? FileManager.default.removeItem(at: url)
        }

        /// The folder is there and can be read, but nothing can be written to it; or it can be again.
        func setWritable(_ isWritable: Bool) throws {
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try FileManager.default.setAttributes(
                [.posixPermissions: isWritable ? 0o700 : 0o500], ofItemAtPath: url.path())
        }
    }

    @Test("An answer that would end or ease a hold counts only once it is saved")
    func easesOnlyOnceSaved() throws {
        let folder = Folder()
        defer { folder.remove() }
        let plans = try StrideStore.inMemory(.real)
        let store = CheckInStore(directory: folder.url)
        // Nothing can be written.
        try FileManager.default.createDirectory(
            at: folder.url, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o500])
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path()) }
        #expect(throws: CheckInNotSaved(counts: true)) { try store.answer(.systemic, .real, clock: Self.clock()) }
        #expect(throws: CheckInNotSaved(counts: true)) {
            try store.answer(Self.knee(.severe), in: plans, clock: Self.clock())
        }
        let held = store.kept(.real)
        for symptom in [CheckInSymptom.none, .aboveNeck] {
            // The engine keeps the fever over a milder answer by itself.
            _ = try? store.answer(symptom, .real, clock: Self.clock())
            #expect(store.summary(.real, clock: Self.clock()).phase == .rest, "\(symptom)")
        }
        for severity in [PainReport.Severity.none, .mild] {
            #expect(throws: CheckInNotSaved(counts: false), "\(severity)") {
                try store.answer(Self.knee(severity), in: plans, clock: Self.clock())
            }
            #expect(store.summary(.real, clock: Self.clock()).painPhase == .rest, "\(severity)")
        }
        #expect(store.kept(.real) == held)
        // A warning sign beside milder pain stops all the same.
        #expect(throws: CheckInNotSaved(counts: false)) {
            try store.answer(Self.knee(.mild, note: "I fainted on Tuesday"), in: plans, clock: Self.clock())
        }
        #expect(store.summary(.real, clock: Self.clock()).needsClearance)
    }

    @Test("Try again saves what the file has not taken, and so does the same answer again", arguments: [true, false])
    func savedLater(isAnsweredAgain: Bool) throws {
        let folder = Folder()
        defer { folder.remove() }
        try folder.setWritable(false)
        let store = CheckInStore(directory: folder.url)
        #expect(throws: CheckInNotSaved(counts: true)) { try store.answer(.cardiac, .real, clock: Self.clock()) }
        #expect(store.unsavedAnswers(.real, clock: Self.clock()) == UnsavedAnswers(illness: true))
        #expect(store.unsavedAnswers(.demo, clock: Self.clock()) == UnsavedAnswers())
        #expect(throws: (any Error).self) { try store.saveAnswers(.real) }
        #expect(store.unsavedAnswers(.real, clock: Self.clock()).illness, "still not")
        #expect(!store.isStopSaved(.real, clock: Self.clock()))

        try folder.setWritable(true)
        if isAnsweredAgain {
            try store.answer(.cardiac, .real, clock: Self.clock())
        } else {
            try store.saveAnswers(.real)
        }
        #expect(store.unsavedAnswers(.real, clock: Self.clock()) == UnsavedAnswers())
        #expect(store.isStopSaved(.real, clock: Self.clock()))
        #expect(CheckInStore(directory: folder.url).summary(.real, clock: Self.clock()).needsClearance)
    }

    @Test("The same illness or pain answered again, with a later end, is not saved until its end is")
    func laterEnd() throws {
        for isPain in [false, true] {
            let folder = Folder()
            defer { folder.remove() }
            let plans = try StrideStore.inMemory(.real)
            func answer(_ store: CheckInStore, on day: Int) throws {
                if isPain {
                    try store.answer(Self.knee(.severe), in: plans, clock: Self.clock(day: day))
                } else {
                    try store.answer(.systemic, .real, clock: Self.clock(day: day))
                }
            }
            func restUntil(_ store: CheckInStore) -> String? {
                let summary = store.summary(.real, clock: Self.clock(day: 1))
                return isPain ? summary.pain?.restUntil : summary.restUntil
            }
            let store = CheckInStore(directory: folder.url)
            try answer(store, on: 0)
            let first = try #require(restUntil(store))
            try folder.setWritable(false)
            #expect(throws: CheckInNotSaved(counts: true)) { try answer(store, on: 1) }
            let second = try #require(restUntil(store))
            #expect(second > first && restUntil(CheckInStore(directory: folder.url)) == first)
            let expected = UnsavedAnswers(illness: !isPain, pain: isPain)
            #expect(store.unsavedAnswers(.real, clock: Self.clock(day: 1)) == expected)

            try folder.setWritable(true)
            try store.saveAnswers(.real)
            #expect(store.unsavedAnswers(.real, clock: Self.clock(day: 1)) == UnsavedAnswers())
            #expect(restUntil(CheckInStore(directory: folder.url)) == second)
        }
    }

    @Test("A stop for pain on file does not hide that the one for a warning sign is not saved")
    func likeWithLike() throws {
        let folder = Folder()
        defer { folder.remove() }
        let store = CheckInStore(directory: folder.url)
        try store.stop(forRunNote: "severe pain in my shin", .real, clock: Self.clock())
        #expect(store.isStopSaved(.real, clock: Self.clock()))
        try folder.setWritable(false)
        #expect(throws: CheckInNotSaved(counts: true)) { try store.answer(.cardiac, .real, clock: Self.clock()) }
        #expect(!store.isStopSaved(.real, clock: Self.clock()))
        #expect(store.unsavedAnswers(.real, clock: Self.clock()) == UnsavedAnswers(illness: true))
        #expect(!CheckInStore(directory: folder.url).summary(.real, clock: Self.clock()).needsClearance)
    }

    @Test("The card of an answer that is not saved says so, and its button saves it")
    @MainActor
    func fromItsCard() async throws {
        let folder = Folder()
        defer { folder.remove() }
        try folder.setWritable(false)
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let context = TodayCheckInTests.context(fixture, CheckInStore(directory: folder.url), fixture.clock)
        try #require(context.store()?.mode == .real)
        let model = PlanModel(context: context)
        model.setCheckInOpen(true)
        #expect(!model.holdActions.unsaved.any)
        await model.runCheckIn(.cardiac)
        #expect(model.holdActions.unsaved.illness && model.checkIn.message == CheckInText.notSaved)
        await model.saveAnswers()
        #expect(model.holdActions.unsaved.illness, "the phone is still full")

        try folder.setWritable(true)
        await model.saveAnswers()
        #expect(!model.holdActions.unsaved.any && model.checkIn.message == nil && model.checkIn.isStopped)
        #expect(CheckInStore(directory: folder.url).summary(.real, clock: fixture.clock).needsClearance)
    }

    @Test("A warning sign in a note stops first; only a no that was saved ends it")
    func warningSignInANote() throws {
        let folder = Folder()
        defer { folder.remove() }
        let plans = try StrideStore.inMemory(.real)
        let report = Self.knee(.mild, note: "I fainted on Tuesday")
        let store = CheckInStore(directory: folder.url)
        try store.answer(report, in: plans, clock: Self.clock())
        #expect(store.summary(.real, clock: Self.clock()).needsClearance)
        #expect(!store.canTakeBack(.real, clock: Self.clock()))
        #expect(store.question(note: "I fainted on Tuesday", .real) != nil)

        // After a restart there is no question: the stop waits for a clinician.
        let restarted = CheckInStore(directory: folder.url)
        #expect(restarted.question(note: "I fainted on Tuesday", .real) == nil)
        try restarted.deny(report, in: plans, clock: Self.clock())
        #expect(restarted.summary(.real, clock: Self.clock()).needsClearance)

        // A "no" that cannot be saved ends nothing, and is asked again.
        try FileManager.default.removeItem(at: folder.file)
        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: folder.url.path())
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path()) }
        let unsaved = CheckInStore(directory: folder.url)
        #expect(throws: (any Error).self) { try unsaved.answer(report, in: plans, clock: Self.clock()) }
        #expect(throws: (any Error).self) { try unsaved.deny(report, in: plans, clock: Self.clock()) }
        #expect(unsaved.summary(.real, clock: Self.clock()).needsClearance)
        #expect(unsaved.question(note: "I fainted on Tuesday", .real) != nil)
        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path())
        try unsaved.deny(report, in: plans, clock: Self.clock())
        #expect(!unsaved.summary(.real, clock: Self.clock()).stopped)
        #expect(CheckInStore(directory: folder.url).summary(.real, clock: Self.clock()).painPhase != nil)
    }

    @Test("A warning sign in a note that cannot be saved ends the take-back, also when nothing else changes")
    func signEndsTheTakeBack() throws {
        let folder = Folder()
        defer { folder.remove() }
        let plans = try StrideStore.inMemory(.real)
        let store = CheckInStore(directory: folder.url)
        try store.answer(Self.knee(.mild), in: plans, clock: Self.clock())
        try store.answer(.cardiac, .real, clock: Self.clock())
        #expect(store.canTakeBack(.real, clock: Self.clock()))
        let before = store.kept(.real)

        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: folder.url.path())
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path()) }
        #expect(throws: CheckInNotSaved.self) {
            try store.answer(Self.knee(.mild, note: "I fainted on Tuesday"), in: plans, clock: Self.clock())
        }
        #expect(store.kept(.real) == before)
        #expect(!store.canTakeBack(.real, clock: Self.clock()))

        // Also once saving works again.
        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path())
        try store.answer(Self.knee(.mild), in: plans, clock: Self.clock())
        try store.takeBack(.real, clock: Self.clock())
        #expect(store.summary(.real, clock: Self.clock()).needsClearance)
    }
}

// MARK: - What the sheets say

extension CheckInNotSavedTests {
    @Test("When a stop holds after an answer that was not saved, the sheet does not say that nothing changed")
    @MainActor func stoppedAndNotSaved() async throws {
        let folder = Folder()
        defer { folder.remove() }
        var (_, context) = try PlanFixture.adaptStore("stopped-unsaved")
        let store = CheckInStore(directory: folder.url)
        context.checkIns = store
        let model = PlanModel(context: context)
        model.setCheckInOpen(true, topic: .pain)
        model.checkIn.form = PainForm(severity: .severe, area: .knee)
        await model.runPain()
        try store.answer(.cardiac, .real, clock: context.clock)
        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: folder.url.path())
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path()) }
        model.answerPainAgain()
        model.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
        await model.runPain()
        #expect(model.checkIn.message == CheckInText.stoppedNotSaved)
        #expect(model.checkIn.kept?.stopped == true && model.checkIn.pain.advice == nil)
    }

    @Test("\"Nothing hurts\" that cannot be saved lifts nothing, and the plan keeps its words")
    @MainActor func nothingHurtsIsNotSaved() async throws {
        let folder = Folder()
        defer { folder.remove() }
        let (store, plan) = try PlanFixture.adaptStore("pain-unsaved")
        var context = plan
        context.checkIns = CheckInStore(directory: folder.url)
        let model = PlanModel(context: context)
        model.setCheckInOpen(true, topic: .pain)
        model.checkIn.form = PainForm(severity: .severe, area: .knee)
        await model.runPain()
        await model.applyPain()
        #expect(model.checkIn.pain.applied)
        let saved = try store.savedPlan()
        let file = try Data(contentsOf: folder.file)

        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: folder.url.path())
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path()) }
        for severity in [PainReport.Severity.none, .mild] {
            model.answerPainAgain()
            model.checkIn.form = PainForm(severity: severity, area: .knee)
            await model.runPain()
            #expect(model.checkIn.message == CheckInText.notCounted, "\(severity)")
            #expect(model.checkIn.pain.advice == nil && !model.checkIn.pain.failed, "\(severity)")
            #expect(model.checkIn.kept?.painPhase == .rest, "\(severity)")
            #expect(try store.savedPlan() == saved, "\(severity)")
            #expect(try Data(contentsOf: folder.file) == file, "\(severity)")
        }
    }

    /// #1247: the dates the answers held go first, so while those cannot go neither do the answers.
    @Test("Answers that could not be deleted are all still there; the runner is told and can try again")
    @MainActor func deletionFails() async throws {
        let folder = Folder()
        defer { folder.remove() }
        var (_, context) = try PlanFixture.adaptStore("not-deleted")
        let store = CheckInStore(directory: folder.url)
        context.checkIns = store
        try store.answer(.systemic, .real, clock: context.clock)
        let kept = store.kept(.real)
        let log = folder.url.appending(component: PlanDayLogs.fileName)
        try? FileManager.default.removeItem(at: log)
        try FileManager.default.createDirectory(at: log, withIntermediateDirectories: false)

        let model = PlanModel(context: context)
        model.setCheckInOpen(true)
        await model.changeCheckIn { try $0.deleteAnswers(in: $1, clock: $2) }
        #expect(model.checkIn.open && model.checkIn.message == CheckInText.notChanged)
        // Today and Plan say it too, for the button outside the sheet.
        #expect(model.adaptMessage == CheckInText.notChanged)
        #expect(store.kept(.real) == kept)

        try FileManager.default.removeItem(at: log)
        await model.changeCheckIn { try $0.deleteAnswers(in: $1, clock: $2) }
        #expect(!model.checkIn.open && model.adaptMessage == nil)
        #expect(store.kept(.real).stored == nil)
    }

    @Test("Feeling fine that cannot be saved gives no session and says that nothing changed")
    @MainActor func feelingFineIsNotSaved() async throws {
        let folder = Folder()
        defer { folder.remove() }
        var (_, context) = try PlanFixture.adaptStore("fine-unsaved")
        context.checkIns = CheckInStore(directory: folder.url)
        let model = PlanModel(context: context)
        model.setCheckInOpen(true)
        await model.runCheckIn(.aboveNeck)
        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: folder.url.path())
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.url.path()) }
        await model.runCheckIn(.none)
        #expect(model.checkIn.message == CheckInText.notCounted)
        #expect(model.checkIn.result == nil && !model.checkIn.failed)
        #expect(model.checkIn.kept?.phase == .easy)
    }
}
