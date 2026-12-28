import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The kept check-in answer (#1134, #1135): on this phone only, in a protected file that no backup, export, watch
/// workout, calendar file or coach request carries, with the runner able to delete it.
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
        #expect(store.state(.real, clock: later).stopped)
        try store.answer(.none, .real, clock: later)
        try store.delete(.real, clock: later)
        #expect(store.state(.real, clock: later).stopped)

        try store.clinicianCleared(.real, clock: later)
        #expect(store.state(.real, clock: later).phase == nil)
        #expect(!FileManager.default.fileExists(atPath: folder.file.path(percentEncoded: false)))
        #expect(CheckInStore(directory: folder.url).text(.real) == nil)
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
        let rest = store.state(.real, clock: Self.clock(day: 1))
        #expect(rest.phase == .rest && rest.canDelete && !rest.needsClearance)
        #expect(store.state(.real, clock: Self.clock(day: 2)).phase == .easy)
        #expect(store.state(.real, clock: Self.clock(day: 30)).phase == nil)
        // Clearing is for a cardiac answer; deleting is the runner's.
        try store.clinicianCleared(.real, clock: Self.clock(day: 1))
        #expect(store.text(.real) != nil)
        try store.delete(.real, clock: Self.clock(day: 1))
        #expect(store.text(.real) == nil)

        try store.answer(.aboveNeck, .real, clock: Self.clock())
        #expect(store.state(.real, clock: Self.clock()).phase == .easy)
        #expect(store.state(.real, clock: Self.clock(day: 1)).phase == nil)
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
            let state = store.state(.real, clock: Self.clock())
            #expect(state.stopped && state.unreadable)
            try store.answer(.none, .real, clock: Self.clock())
            #expect(store.state(.real, clock: Self.clock()).phase == nil)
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
        #expect(store.state(.real, clock: Self.clock()).stopped)
        // The same answer again tries again.
        #expect(throws: (any Error).self) { try store.answer(.cardiac, .real, clock: Self.clock()) }
    }

    @Test("A tap by mistake is taken back for ten minutes and puts back what was there")
    func takeBack() throws {
        let store = CheckInStore()
        try store.answer(.systemic, .real, clock: Self.clock())
        let fever = store.text(.real)
        try store.answer(.cardiac, .real, clock: Self.clock(minutes: 60))
        #expect(store.state(.real, clock: Self.clock(minutes: 69)).canTakeBack)
        try store.takeBack(.real, clock: Self.clock(minutes: 69))
        #expect(store.text(.real) == fever)

        try store.answer(.cardiac, .real, clock: Self.clock(minutes: 80))
        #expect(!store.state(.real, clock: Self.clock(minutes: 90)).canTakeBack)
        try store.takeBack(.real, clock: Self.clock(minutes: 90))
        #expect(store.state(.real, clock: Self.clock(minutes: 90)).stopped)
    }

    @Test("The demo's answer is its own, never in a file, and goes with the demo")
    func demo() throws {
        let folder = Folder()
        defer { folder.remove() }
        let store = CheckInStore(directory: folder.url)
        try store.answer(.cardiac, .demo, clock: Self.clock())
        #expect(store.state(.demo, clock: Self.clock()).stopped)
        #expect(store.text(.real) == nil)
        #expect(!FileManager.default.fileExists(atPath: folder.file.path(percentEncoded: false)))
        store.endDemo()
        #expect(store.text(.demo) == nil)
    }

    @Test("Deleting all data deletes the answer, a cardiac one too")
    func removeAll() async throws {
        let folder = Folder()
        defer { folder.remove() }
        let store = CheckInStore(directory: folder.url)
        try store.answer(.cardiac, .real, clock: Self.clock())
        try store.removeAll()
        #expect(store.text(.real) == nil)
        #expect(!FileManager.default.fileExists(atPath: folder.file.path(percentEncoded: false)))

        let harness = try YouHarness()
        defer { harness.remove() }
        try CheckInStore.app.answer(.cardiac, .real, clock: Self.clock())
        try await YouDataEraser.wipeEverything(services: harness.services)
        #expect(CheckInStore.app.text(.real) == nil)
    }

    // MARK: - What leaves the app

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

    @Test("The export never holds the answer")
    func exportHasNoAnswer() throws {
        let (store, context) = try PlanFixture.adaptStore("export-answer")
        let profile = context.preferences.profile
        let before = try YouDataExporter.json(store, profile: profile, at: context.clock.nowISO)
        for symptom in [CheckInSymptom.systemic, .cardiac] {
            try context.checkIns.answer(symptom, store.mode, clock: context.clock)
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
