import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The kept check-in answers (#1134, #1135, IOS-121): on this phone only, in a protected file that no backup, export,
/// watch workout, calendar file or coach request carries, with the runner able to delete it.
@Suite("Kept check-in")
struct CheckInStoreTests {
    /// A clock on day `day` after the plan fixture's 10 December 2026, `minutes` after noon.
    private static func clock(day: Int = 0, minutes: Double = 0) -> StrideClock {
        .pinned(at: PlanFixture.now.addingTimeInterval(Double(day) * 86_400 + minutes * 60), zone: .gmt)
    }

    /// A folder of its own for the answer's file.
    private struct Folder {
        let url = FileManager.default.temporaryDirectory.appending(
            component: "check-in-\(UUID().uuidString)", directoryHint: .isDirectory)
        var file: URL { url.appending(component: CheckInStore.fileName) }
        func remove() { try? FileManager.default.removeItem(at: url) }
    }

    @Test("A cardiac answer outlives a restart and ends only when a clinician has cleared the runner")
    func cardiacUntilCleared() throws {
        let folder = Folder()
        defer { folder.remove() }
        try CheckInStore(directory: folder.url).answer(.cardiac, .real, clock: Self.clock())

        let later = Self.clock(day: 200)
        let store = CheckInStore(directory: folder.url)
        #expect(store.summary(.real, clock: later).stopped)
        try store.answer(.none, .real, clock: later)
        try store.deleteIllness(in: .inMemory(.real), clock: later)
        #expect(store.summary(.real, clock: later).stopped)

        try store.clinicianCleared(.real, clock: later)
        #expect(store.summary(.real, clock: later).phase == nil)
        #expect(!FileManager.default.fileExists(atPath: folder.file.path(percentEncoded: false)))
        #expect(CheckInStore(directory: folder.url).kept(.real).stored == nil)
    }

    @Test("Every write is announced, for the screens that were built under the answer before")
    @MainActor
    func everyWriteIsAnnounced() async throws {
        let store = CheckInStore()
        let writes: [(CheckInStore) throws -> Void] = [
            { try $0.answer(.cardiac, .real, clock: Self.clock()) },
            { try $0.takeBack(.real, clock: Self.clock(minutes: 1)) },
            { try $0.answer(.cardiac, .real, clock: Self.clock()) },
            { try $0.clinicianCleared(.real, clock: Self.clock()) },
            { try $0.answer(.aboveNeck, .real, clock: Self.clock()) },
            { try $0.delete(.real, clock: Self.clock()) },
            { $0.endDemo() },
            { try $0.removeAll() },
        ]
        for (index, write) in writes.enumerated() {
            try write(store)
            for _ in 0..<1_000 where store.changes.revision <= index { await Task.yield() }
            #expect(store.changes.revision == index + 1)
        }
    }

    @Test("A fever keeps its recovery days, a head cold counts for its day, and both can be deleted")
    func feverAndHeadCold() throws {
        let store = CheckInStore()
        try store.answer(.systemic, .real, clock: Self.clock())
        let rest = store.summary(.real, clock: Self.clock(day: 1))
        #expect(rest.phase == .rest && rest.deleting != nil && !rest.needsClearance)
        #expect(store.summary(.real, clock: Self.clock(day: 2)).phase == .easy)
        #expect(store.summary(.real, clock: Self.clock(day: 30)).phase == nil)
        // Clearing is for a cardiac answer; deleting is the runner's.
        try store.clinicianCleared(.real, clock: Self.clock(day: 1))
        #expect(store.kept(.real).stored != nil)
        try store.deleteIllness(in: .inMemory(.real), clock: Self.clock(day: 1))
        #expect(store.kept(.real).stored == nil)

        try store.answer(.aboveNeck, .real, clock: Self.clock())
        #expect(store.summary(.real, clock: Self.clock()).phase == .easy)
        #expect(store.summary(.real, clock: Self.clock(day: 1)).phase == nil)
    }

    @Test("The file is protected and kept out of iCloud and device backups")
    func fileIsProtected() throws {
        let folder = Folder()
        defer { folder.remove() }
        let store = CheckInStore(directory: folder.url)
        for symptom in [CheckInSymptom.aboveNeck, .cardiac] {
            try store.answer(symptom, .real, clock: Self.clock())
            for url in [folder.url, folder.file] {
                // A new URL: the old one caches its resource values.
                let fresh = URL(fileURLWithPath: url.path(percentEncoded: false))
                let values = try fresh.resourceValues(forKeys: [.isExcludedFromBackupKey])
                #expect(values.isExcludedFromBackup == true, "\(fresh.lastPathComponent)")
            }
        }
        #if !targetEnvironment(simulator)
            let attributes = try FileManager.default.attributesOfItem(atPath: folder.file.path(percentEncoded: false))
            #expect(attributes[.protectionKey] as? FileProtectionType == StoreFiles.protection)
        #endif
    }

    @Test("A file that cannot be read stops training until the runner answers again")
    func unreadable() throws {
        let folder = Folder()
        defer { folder.remove() }
        try StoreFiles.prepareDirectory(folder.url)
        for data in [Data(), Data("not json".utf8), Data([0xFF, 0xFE, 0xFD])] {
            try data.write(to: folder.file)
            let store = CheckInStore(directory: folder.url)
            let state = store.summary(.real, clock: Self.clock())
            #expect(state.stopped && state.unreadable)
            try store.answer(.none, .real, clock: Self.clock())
            #expect(store.summary(.real, clock: Self.clock()).phase == nil)
        }
    }

    @Test("An answer that cannot be saved still holds, and says so")
    func notSaved() throws {
        let folder = Folder()
        defer { folder.remove() }
        // A file where the folder should be: nothing can be written.
        try Data().write(to: folder.url)
        let store = CheckInStore(directory: folder.url)
        #expect(throws: (any Error).self) { try store.answer(.cardiac, .real, clock: Self.clock()) }
        #expect(store.summary(.real, clock: Self.clock()).stopped)
        // The same answer again tries again.
        #expect(throws: CheckInNotSaved(counts: true)) { try store.answer(.cardiac, .real, clock: Self.clock()) }
    }

    @Test("A tap by mistake is taken back for ten minutes and puts back what was there")
    func takeBack() throws {
        let store = CheckInStore()
        try store.answer(.systemic, .real, clock: Self.clock())
        let fever = store.kept(.real).stored
        try store.answer(.cardiac, .real, clock: Self.clock(minutes: 60))
        #expect(store.canTakeBack(.real, clock: Self.clock(minutes: 69)))
        try store.takeBack(.real, clock: Self.clock(minutes: 69))
        #expect(store.kept(.real).stored == fever)

        try store.answer(.cardiac, .real, clock: Self.clock(minutes: 80))
        #expect(!store.canTakeBack(.real, clock: Self.clock(minutes: 90)))
        try store.takeBack(.real, clock: Self.clock(minutes: 90))
        #expect(store.summary(.real, clock: Self.clock(minutes: 90)).stopped)
    }

    @Test("The demo's answer is its own, never in a file, and goes with the demo")
    func demo() throws {
        let folder = Folder()
        defer { folder.remove() }
        let store = CheckInStore(directory: folder.url)
        try store.answer(.cardiac, .demo, clock: Self.clock())
        #expect(store.summary(.demo, clock: Self.clock()).stopped)
        #expect(store.kept(.real).stored == nil)
        #expect(!FileManager.default.fileExists(atPath: folder.file.path(percentEncoded: false)))
        store.endDemo()
        #expect(store.kept(.demo).stored == nil)
    }

    @Test("Deleting all data deletes the answer, a cardiac one too")
    func removeAll() throws {
        let folder = Folder()
        defer { folder.remove() }
        let store = CheckInStore(directory: folder.url)
        try store.answer(.cardiac, .real, clock: Self.clock())
        try store.removeAll()
        #expect(store.kept(.real).stored == nil)
        #expect(!FileManager.default.fileExists(atPath: folder.file.path(percentEncoded: false)))

        let harness = try YouHarness()
        defer { harness.remove() }
        try CheckInStore.app.answer(.cardiac, .real, clock: Self.clock())
        try YouDataEraser.wipeEverything(services: harness.services)
        #expect(CheckInStore.app.kept(.real).stored == nil)
    }

    @Test("The answer the app kept before the pain check-in still holds, and moves to the new file")
    func oldFile() throws {
        let folder = Folder()
        defer { folder.remove() }
        try StoreFiles.prepareDirectory(folder.url)
        let old = folder.url.appending(component: CheckInStore.oldFileName)
        let text = try #require(
            try StrideEngine.shared.checkInAnswered(nil, symptom: .cardiac, today: Self.clock().today))
        try Data(text.utf8).write(to: old)

        let store = CheckInStore(directory: folder.url)
        #expect(store.summary(.real, clock: Self.clock()).needsClearance)
        try store.answer(.systemic, .real, clock: Self.clock())
        #expect(!FileManager.default.fileExists(atPath: old.path(percentEncoded: false)))
        #expect(CheckInStore(directory: folder.url).summary(.real, clock: Self.clock()).needsClearance)

        try Data([0xFF, 0xFE]).write(to: old)
        try FileManager.default.removeItem(at: folder.file)
        #expect(CheckInStore(directory: folder.url).summary(.real, clock: Self.clock()).unreadable)
    }

    @MainActor
    @Test("Every write is announced, a failed one too")
    func everyWriteIsAnnounced() async throws {
        let store = CheckInStore()
        let plans = try StrideStore.inMemory(.real)
        let clock = Self.clock()
        let writes: [() throws -> Void] = [
            { try store.answer(.systemic, .real, clock: clock) }, { try store.takeBack(.real, clock: clock) },
            { try store.answer(Self.knee(.mild), in: plans, clock: clock) }, { try store.deletePain(in: plans) },
            { try store.deleteIllness(in: plans, clock: clock) }, { try store.deleteAnswers(in: plans, clock: clock) },
            { try store.clinicianCleared(.real, clock: clock) }, { store.endDemo() }, { try store.removeAll() },
        ]
        for (index, write) in writes.enumerated() {
            try write()
            #expect(store.writes == index + 1)
            while store.changes.revision <= index { await Task.yield() }
        }
    }

    // MARK: - Pain

    private static func knee(
        _ severity: PainReport.Severity, note: String? = nil, changesStride: Bool = false
    ) -> PainReport {
        PainReport(area: .knee, severity: severity, changesStride: changesStride, since: clock().today, note: note)
    }

    @Test("A pain answer outlives a restart, its note does not, and nothing hurting ends it")
    func painIsKept() throws {
        let folder = Folder()
        defer { folder.remove() }
        let plans = try StrideStore.inMemory(.real)
        let note = "worse on the stairs at Miller Street"
        try CheckInStore(directory: folder.url).answer(Self.knee(.mild, note: note), in: plans, clock: Self.clock())
        let file = try String(contentsOf: folder.file, encoding: .utf8)
        #expect(!file.contains("Miller") && !file.contains("stairs"))

        let store = CheckInStore(directory: folder.url)
        let kept = store.summary(.real, clock: Self.clock())
        #expect(kept.painPhase != nil && kept.phase == nil && kept.pain != nil && !kept.stopped)
        try store.answer(Self.knee(.none), in: plans, clock: Self.clock())
        #expect(store.summary(.real, clock: Self.clock()).painPhase == nil)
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
        try FileManager.default.createDirectory(at: folder.file, withIntermediateDirectories: false)
        let unsaved = CheckInStore(directory: folder.url)
        #expect(throws: (any Error).self) { try unsaved.answer(report, in: plans, clock: Self.clock()) }
        #expect(throws: (any Error).self) { try unsaved.deny(report, in: plans, clock: Self.clock()) }
        #expect(unsaved.summary(.real, clock: Self.clock()).needsClearance)
        #expect(unsaved.question(note: "I fainted on Tuesday", .real) != nil)
        try FileManager.default.removeItem(at: folder.file)
        try unsaved.deny(report, in: plans, clock: Self.clock())
        #expect(!unsaved.summary(.real, clock: Self.clock()).stopped)
        #expect(CheckInStore(directory: folder.url).summary(.real, clock: Self.clock()).painPhase != nil)
    }

    @Test("Deleting the pain answer takes its words out of the saved plan and out of the one an undo brings back")
    @MainActor func painLeavesThePlans() async throws {
        let (store, context) = try PlanFixture.adaptStore("pain-words")
        let model = PlanModel(context: context)
        model.setCheckInOpen(true)
        model.checkIn.form = PainForm(severity: .severe, area: .knee)
        await model.runPain()
        #expect(model.checkIn.pain.advice?.canApply == true)
        await model.applyPain()
        #expect(model.checkIn.pain.applied)
        let saved = try #require(try store.savedPlan())
        try context.checkIns.deletePain(in: store)
        let reworded = try #require(try store.savedPlan())
        #expect(reworded.planId == saved.planId && reworded != saved)
        for record in [reworded, try #require(try store.previousPlan())] {
            for text in [record.planJson, record.stateJson ?? ""] {
                #expect(text.range(of: #"\b(pain|hurts?|knee)\b"#, options: .regularExpression) == nil)
            }
        }
        #expect(context.checkIns.summary(store.mode, clock: context.clock).pain == nil)
    }

    @Test("Old days are forgotten when the app opens; a file that cannot be read is left alone")
    func oldDays() throws {
        let folder = Folder()
        defer { folder.remove() }
        try CheckInStore(directory: folder.url).answer(.aboveNeck, .real, clock: Self.clock())
        let store = CheckInStore(directory: folder.url)
        try store.forgetOldDays(clock: Self.clock(day: 400))
        #expect(store.summary(.real, clock: Self.clock(day: 400)).deleting == nil)

        try StoreFiles.prepareDirectory(folder.url)
        let lost = Data([0xFF, 0xFE])
        try lost.write(to: folder.file)
        try store.forgetOldDays(clock: Self.clock(day: 400))
        #expect(try Data(contentsOf: folder.file) == lost)
        #expect(store.summary(.real, clock: Self.clock(day: 400)).stopped)
    }
}

// MARK: - What leaves the app

extension CheckInStoreTests {
    /// The adaptive plan's fixture with `symptom` answered on its day.
    private static func plan(_ name: String, _ symptom: CheckInSymptom) throws -> (StrideStore, PlanContext) {
        let (store, context) = try PlanFixture.adaptStore(name)
        try context.checkIns.answer(symptom, store.mode, clock: context.clock)
        return (store, context)
    }

    @Test("While training is stopped nothing goes to a calendar, the watch or the coach")
    func stopSendsNothing() throws {
        let (store, context) = try Self.plan("stop-sends", .cardiac)
        #expect(try PlanExportLoader.file(context: context) == nil)
        #expect(try PlanExportLoader.events(context: context).isEmpty)
        #expect(try WatchWeekLoader.sessions(context: context).isEmpty)
        // Clearing brings all three back.
        try context.checkIns.clinicianCleared(store.mode, clock: context.clock)
        #expect(try PlanExportLoader.file(context: context) != nil)
        #expect(try !PlanExportLoader.events(context: context).isEmpty)
        #expect(try !WatchWeekLoader.sessions(context: context).isEmpty)
    }

    @Test("A fever's days are not sent to the watch or the calendar, and the saved plan stays")
    func feverDaysAreHeld() throws {
        let (store, context) = try PlanFixture.adaptStore("fever-days")
        let saved = try store.savedPlan()
        let until = "2027-01-14"
        let before = try PlanExportLoader.events(context: context).filter { $0.date > PlanFixture.adaptToday }
        try context.checkIns.answer(.systemic, store.mode, clock: context.clock)
        let ahead = try PlanExportLoader.events(context: context).filter { $0.date > PlanFixture.adaptToday }
        #expect(ahead != before)
        #expect(!ahead.contains { $0.date <= until })
        #expect(try !WatchWeekLoader.sessions(context: context).contains { $0.date == until })
        #expect(try store.savedPlan() == saved)
    }

    @Test("No plan is re-planned or undone while training is stopped")
    func stopKeepsThePlan() throws {
        let (store, context) = try PlanFixture.adaptStore("stop-replan")
        _ = try PlanAdaptLoader.replanNow(
            store, preferences: context.preferences, clock: context.clock, checkIns: context.checkIns)
        let saved = try store.savedPlan()
        try context.checkIns.answer(.cardiac, store.mode, clock: context.clock)
        let result = try PlanAdaptLoader.replanNow(
            store, preferences: context.preferences, clock: context.clock, checkIns: context.checkIns)
        #expect(result == .refused(message: PlanAdaptText.replanPaused))
        #expect(
            try PlanAdaptLoader.undo(
                store, preferences: context.preferences, clock: context.clock, checkIns: context.checkIns) == .nothing)
        #expect(try store.savedPlan() == saved)
    }

    @Test("A stop in a pain note stops the calendar, the watch and the plan, and no surface names it")
    func painStopSendsNothing() throws {
        let (store, context) = try PlanFixture.adaptStore("pain-stop")
        let report = Self.knee(.mild, note: "chest pain on the stairs")
        try context.checkIns.answer(report, in: store, clock: context.clock)
        #expect(try PlanExportLoader.file(context: context) == nil)
        #expect(try PlanExportLoader.events(context: context).isEmpty)
        #expect(try WatchWeekLoader.sessions(context: context).isEmpty)
    }

    @Test("Severe pain rests the days ahead on the watch and in the calendar, without a word of pain")
    func painDaysAreHeld() throws {
        let (store, context) = try PlanFixture.adaptStore("pain-days")
        let before = try PlanExportLoader.events(context: context)
        try context.checkIns.answer(Self.knee(.severe), in: store, clock: context.clock)
        let events = try PlanExportLoader.events(context: context)
        #expect(events != before)
        let sent = String(describing: events) + (try PlanExportLoader.file(context: context)?.ics ?? "")
        for word in ["pain", "hurt", "knee", "injur"] {
            #expect(!sent.localizedCaseInsensitiveContains(word), "\(word)")
        }
    }

    @Test("The export never holds the answer")
    func exportHasNoAnswer() throws {
        let (store, context) = try PlanFixture.adaptStore("export-answer")
        let profile = context.preferences.profile
        let before = try YouDataExporter.json(store, profile: profile, at: context.clock.nowISO)
        for symptom in [CheckInSymptom.systemic, .cardiac] {
            try context.checkIns.answer(symptom, store.mode, clock: context.clock)
            try context.checkIns.answer(Self.knee(.mild, note: "sore"), in: store, clock: context.clock)
            #expect(try YouDataExporter.json(store, profile: profile, at: context.clock.nowISO) == before)
        }
    }

    @Test("A sent week is sent again after the answer changes, and the kept key never says why")
    func watchMemory() throws {
        let defaults = try #require(UserDefaults(suiteName: "check-in-watch"))
        defer { defaults.removePersistentDomain(forName: "check-in-watch") }
        let memory = WatchSendMemory(defaults: defaults)
        memory.expire()
        #expect(memory.sentKey == nil)
        memory.sentKey = WatchSendMemory.key(planId: "p", revision: 1, today: "2026-12-10")
        memory.expire()
        #expect(memory.sentKey == "expired")
    }
}
