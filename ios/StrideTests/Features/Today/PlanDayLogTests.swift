import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The log of the days a check-in held or tired readings eased (#1311; Android `PlanDayLogTest`): nothing on them counts
/// against the runner, and the log is kept and deleted as the answers are.
@Suite("Plan day log", .appCheckInsStayEmpty)
struct PlanDayLogTests {
    private struct Folder {
        let url = FileManager.default.temporaryDirectory.appending(
            component: "plan-days-\(UUID().uuidString)", directoryHint: .isDirectory)
        var file: URL { url.appending(component: PlanDayLogs.fileName) }
        var exists: Bool { FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) }
        func remove() { try? FileManager.default.removeItem(at: url) }
    }

    /// The days in the log; only a test reads its text.
    static func excused(_ log: PlanDayLog) throws -> [String] {
        guard let text = log.stored else { return [] }
        let root = try #require(try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        return (root["excused"] as? [String] ?? []).sorted()
    }

    /// A run done in part on a day before today, and the session it was.
    private static func shortRun(_ fixture: TodayFixture.Synced) throws -> PlanProgressRecord {
        try fixture.store.write { db in
            let rows = try PlanProgressRecord.filter(Column("date") < fixture.clock.today)
                .order(Column("date").desc).fetchAll(db)
            var short = try #require(rows.first { $0.activityId != nil })
            short.status = "partial"
            try short.update(db)
            return short
        }
    }

    private static func eased(_ day: String) -> PlanDayLog {
        PlanDayLog(stored: #"{"excused":["\#(day)"],"since":"2026-09-01"}"#)
    }

    private static func later(days: Double, _ clock: StrideClock = FitnessFixture.clock) -> StrideClock {
        .pinned(at: clock.now.addingTimeInterval(days * 86_400), zone: .gmt)
    }

    private static func works(_ checkIns: CheckInStore, _ fixture: TodayFixture.Synced, days: Int = 0) throws {
        _ = try TodayFixture.loader(fixture, checkIns, days: days).load()
    }

    // MARK: - What it is for

    @Test("An easy run on a day that was eased is not marked against the runner in the plan and the runs list")
    func shortRunOnAnEasedDay() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let short = try Self.shortRun(fixture)
        let checkIns = CheckInStore()
        func state() throws -> SessionState? {
            let day = try TodayFixture.loader(fixture, checkIns).day()
            return day.planSession(short.sessionKey)?.state
        }
        func mark() throws -> String? {
            var context = RunsFixture.context(fixture.store)
            context.clock = fixture.clock
            context.checkIns = checkIns
            return try RunsLoader.list(context: context).rows.first { String($0.id) == short.activityId }?.session
        }
        #expect(try state() == .partlyDone)
        #expect(try mark() == "Plan: Partly done")

        checkIns.changeDays(.real) { _ in Self.eased(short.date) }
        #expect(try state() == .done)
        #expect(try mark() == nil)
        // The demo has a log of its own.
        #expect(checkIns.days(.demo).stored == nil)
    }

    @Test("A week is not judged after its fever was deleted, and nothing tells of the fever")
    @MainActor func deletedFever() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let folder = Folder()
        defer { folder.remove() }
        let checkIns = CheckInStore(directory: folder.url)
        try checkIns.answer(.systemic, .real, clock: fixture.clock)
        try Self.works(checkIns, fixture)
        #expect(try Self.excused(checkIns.days(.real)).contains("2026-12-10"))

        // The Monday after, with the runs in.
        let clock = Self.later(days: 4, fixture.clock)
        try Self.works(checkIns, fixture, days: 4)
        checkIns.changeDays(.real) { StrideEngine.shared.planDaysSynced($0, today: clock.today) }
        try checkIns.deleteAnswers(in: fixture.store, clock: clock)
        #expect(checkIns.kept(.real).stored == nil)
        #expect(try Self.excused(checkIns.days(.real)).isEmpty)
        let text = try String(contentsOf: folder.file, encoding: .utf8)
        #expect(text.contains("2026-12-07"))

        let store = fixture.store
        let profile = fixture.preferences.profile
        let source = FitnessSource(
            store: { store }, profile: { profile }, kept: { checkIns.kept($0) }, clock: clock,
            planDays: { checkIns.days($0) })
        let review = try #require(ReviewFixture.loaded(source, WeekPage.of("2026-12-07")).page?.page.review)
        #expect(review.keptText == nil && review.keySessions.isEmpty)
    }

    /// Last week's page on the fixture's day, after severe pain on its Monday and `answer` on `day` of it, given without
    /// Today having been opened in between.
    @MainActor private static func weekAfterPain(
        then answer: PainReport.Severity, on day: String, daysAgo: Double
    ) throws -> WeekReviewPage {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let answers: [(severity: PainReport.Severity, clock: StrideClock)] = [
            (.severe, later(days: -10, fixture.clock)), (answer, later(days: -daysAgo, fixture.clock)),
        ]
        #expect(answers.map(\.clock.today) == [ReviewFixture.lastWeek, day])
        for given in answers {
            let report = PainReport(area: .knee, severity: given.severity, changesStride: false)
            try checkIns.answer(report, in: fixture.store, clock: given.clock)
        }
        #expect(try excused(checkIns.days(.real)).last.map { $0 < day } == true)
        let store = fixture.store
        let profile = fixture.preferences.profile
        let source = FitnessSource(
            store: { store }, profile: { profile }, kept: { checkIns.kept($0) }, clock: fixture.clock,
            planDays: { checkIns.days($0) })
        return try #require(ReviewFixture.loaded(source, WeekPage.of(ReviewFixture.lastWeek)).page?.page)
    }

    private static func expectNothingMissed(_ page: WeekReviewPage) {
        #expect(page.review.keptText == nil)
        #expect(page.share.headline.contains(#/^(No runs|\d+ runs?) this week\.$/#))
        #expect(!String(describing: page).contains(#/Not done|did not happen|You did \d+ of/#))
    }

    @Test("A week rested for severe pain is not missed once nothing hurts any more, nor in the shared picture")
    @MainActor func painThatEnded() throws {
        Self.expectNothingMissed(try Self.weekAfterPain(then: .none, on: "2026-12-04", daysAgo: 6))
    }

    @Test("Nor after a second pain answer took the place of the first")
    @MainActor func painAnsweredAgain() throws {
        Self.expectNothingMissed(try Self.weekAfterPain(then: .moderate, on: "2026-12-03", daysAgo: 7))
    }

    @Test("Today is noted whenever it is worked out, a take-back ends that, and a day still held stays")
    func notesToday() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let today = fixture.clock.today
        try Self.works(checkIns, fixture)
        #expect(try !Self.excused(checkIns.days(.real)).contains(today))

        try checkIns.answer(.systemic, .real, clock: fixture.clock)
        try Self.works(checkIns, fixture)
        #expect(try Self.excused(checkIns.days(.real)).contains(today))
        try checkIns.takeBack(.real, clock: fixture.clock)
        #expect(try !Self.excused(checkIns.days(.real)).contains(today))
        try Self.works(checkIns, fixture)
        #expect(try !Self.excused(checkIns.days(.real)).contains(today))

        let sore = PainReport(area: .knee, severity: .severe, changesStride: false, since: today)
        try checkIns.answer(sore, in: fixture.store, clock: fixture.clock)
        try checkIns.answer(.systemic, .real, clock: fixture.clock)
        try checkIns.takeBack(.real, clock: fixture.clock)
        try Self.works(checkIns, fixture)
        #expect(try Self.excused(checkIns.days(.real)).contains(today))
    }

    @Test("A day worked out under an answer that is gone by now is not noted")
    func lateNote() throws {
        let checkIns = CheckInStore()
        let clock = FitnessFixture.clock
        let before = checkIns.kept(.real)
        try checkIns.answer(.systemic, .real, clock: clock)
        checkIns.noteDay(.real, under: before) { _ in Self.eased(clock.today) }
        #expect(checkIns.days(.real).stored == nil)
        checkIns.noteDay(.real, under: checkIns.kept(.real)) { _ in Self.eased(clock.today) }
        #expect(try Self.excused(checkIns.days(.real)) == [clock.today])
    }

    @Test("A new plan, a re-plan, deleting the plan and its undo keep how the past days went")
    func planChanges() throws {
        let (store, context) = try PlanFixture.adaptStore("plan-days")
        #expect(context.checkIns.days(store.mode).stored == nil)
        try PlanLoader.delete(context: context)
        let left = try #require(context.checkIns.days(store.mode).stored)
        #expect(left.contains(#""date""#))
        #expect(try PlanLoader.restore(context: context))
        #expect(context.checkIns.days(store.mode).stored?.contains(#""date""#) == true)

        context.checkIns.changeDays(store.mode) { _ in PlanDayLog(stored: nil) }
        _ = try PlanAdaptLoader.replanNow(
            store, preferences: context.preferences, clock: context.clock, checkIns: context.checkIns)
        #expect(context.checkIns.days(store.mode).stored?.contains(#""date""#) == true)
    }

    // MARK: - Where it is, and how it goes

    @Test("The file is out of every backup and of the export, and goes with all data")
    func privacy() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let folder = Folder()
        defer { folder.remove() }
        let checkIns = CheckInStore(directory: folder.url)
        let profile = fixture.preferences.profile
        let export = try YouDataExporter.json(fixture.store, profile: profile, at: fixture.clock.nowISO)
        try checkIns.answer(.systemic, .real, clock: fixture.clock)
        try Self.works(checkIns, fixture)
        #expect(folder.exists)
        let fresh = URL(fileURLWithPath: folder.file.path(percentEncoded: false))
        #expect(try fresh.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
        let text = try String(contentsOf: folder.file, encoding: .utf8)
        #expect(!text.contains(#/(?i)(ill|fever|sick|systemic|pain|rest)/#))
        #expect(try YouDataExporter.json(fixture.store, profile: profile, at: fixture.clock.nowISO) == export)

        checkIns.changeDays(.demo) { _ in Self.eased("2026-12-01") }
        checkIns.endDemo()
        #expect(checkIns.days(.demo).stored == nil && folder.exists)
        try checkIns.removeAll()
        #expect(!folder.exists && checkIns.days(.real).stored == nil)
    }

    @Test("Deleting a head cold takes its days, and a cardiac answer that stays keeps them")
    func deleting() throws {
        let store = try StrideStore.inMemory(.real)
        let clock = Self.later(days: 7)
        let answers: [(symptom: CheckInSymptom, stays: Bool)] = [(.aboveNeck, false), (.cardiac, true)]
        for answer in answers {
            let checkIns = CheckInStore()
            try checkIns.answer(answer.symptom, .real, clock: FitnessFixture.clock)
            checkIns.changeDays(.real) { _ in Self.eased(FitnessFixture.today) }
            try checkIns.deleteIllness(in: store, clock: clock)
            #expect(try Self.excused(checkIns.days(.real)).isEmpty != answer.stays, "\(answer.symptom)")
        }
    }

    @Test("Days older than eight weeks go when the app opens; the database is only read when there are some")
    func oldDays() throws {
        let folder = Folder()
        defer { folder.remove() }
        let checkIns = CheckInStore(directory: folder.url)
        checkIns.changeDays(.real) { _ in Self.eased(FitnessFixture.today) }
        var reads = 0
        func open(days: Double) throws {
            let clock = Self.later(days: days)
            try checkIns.forgetOldPlanDays(clock: clock) {
                reads += 1
                return .bare(clock)
            }
        }
        // The Monday of its week is 56 days ago.
        try open(days: 53)
        #expect(try Self.excused(checkIns.days(.real)) == [FitnessFixture.today])
        try open(days: 54)
        #expect(try Self.excused(checkIns.days(.real)).isEmpty)
        #expect(reads == 1)
    }

    @Test("A log that cannot be read now is not replaced, and a damaged one starts over")
    func unreadable() throws {
        let folder = Folder()
        defer { folder.remove() }
        try StoreFiles.prepareDirectory(folder.url)
        try Data([0xFF, 0xFE]).write(to: folder.file)
        let checkIns = CheckInStore(directory: folder.url)
        checkIns.changeDays(.real) { StrideEngine.shared.planDaysSynced($0, today: "2026-12-10") }
        #expect(checkIns.days(.real).stored?.contains("2026-12-10") == true)

        try FileManager.default.removeItem(at: folder.file)
        try FileManager.default.createDirectory(at: folder.file, withIntermediateDirectories: false)
        checkIns.changeDays(.real) { _ in Self.eased("2026-12-10") }
        #expect(checkIns.days(.real).stored == nil && folder.exists)
    }
}

extension PlanDayLogTests {
    @Test("The days held before a note on a run stopped training are kept, and the stop never waits for the log")
    func stoppedByRunNote() throws {
        let store = try StrideStore.inMemory(.real)
        let folder = Folder()
        defer { folder.remove() }
        // A folder in the log's place: it can be neither read nor written.
        try FileManager.default.createDirectory(at: folder.file, withIntermediateDirectories: true)
        let clock = FitnessFixture.clock
        let cases: [(CheckInStore, Set<String>)] = [
            (CheckInStore(), ["2026-12-08", "2026-12-09"]), (CheckInStore(directory: folder.url), []),
        ]
        for (checkIns, days) in cases {
            let sore = PainReport(area: .knee, severity: .severe, changesStride: false)
            try checkIns.answer(sore, in: store, clock: Self.later(days: -3))
            // Stride is not opened on the two days after it.
            #expect(try Self.excused(checkIns.days(.real)).isEmpty)
            try checkIns.stop(forRunNote: "severe pain in my shin", .real, clock: clock)
            #expect(checkIns.summary(.real, clock: clock).stopped)
            #expect(try days.isSubset(of: Self.excused(checkIns.days(.real))))
        }
    }

    @Test("The yes to the question about a run's note keeps the days of the pain answer before it")
    func confirmedOnRun() throws {
        let checkIns = CheckInStore()
        let knee = PainReport(area: .knee, severity: .severe, changesStride: false)
        try checkIns.answer(knee, in: try StrideStore.inMemory(.real), clock: Self.later(days: -3))
        try checkIns.confirm(runNote: "I fainted", .real, clock: FitnessFixture.clock)
        #expect(checkIns.summary(.real, clock: FitnessFixture.clock).stopped)
        #expect(try Self.excused(checkIns.days(.real)).contains("2026-12-08"))
    }
}

// MARK: - Deleting the answers

extension PlanDayLogTests {
    /// How the week before the fixture's was judged once the answers were deleted. Its first two sessions were missed,
    /// and `answer` was given on its Monday, without Today having been opened since.
    private static func weekOnceDeleted(
        _ name: String, _ answer: (CheckInStore, StrideStore, StrideClock) throws -> Void
    ) throws -> String? {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.write { db in
            let week = PlanProgressRecord.filter(Column("date") >= "2026-11-30" && Column("date") < "2026-12-07")
            for var row in try week.fetchAll(db) {
                let missed = row.date <= "2026-12-02"
                row.status = missed ? "missed" : "completed"
                if missed { row.activityId = nil }
                try row.update(db)
            }
        }
        let checkIns = CheckInStore()
        checkIns.changeDays(.real) { _ in
            PlanDayLog(stored: #"{"since":"2026-09-01","syncedOn":"2026-12-10"}"#)
        }
        try answer(checkIns, fixture.store, later(days: -10, fixture.clock))
        #expect(try excused(checkIns.days(.real)).isEmpty, "\(name): only the answer knows its days")
        try checkIns.deleteAnswers(in: fixture.store, clock: fixture.clock)
        #expect(checkIns.kept(.real).stored == nil, "\(name)")

        // Only how the week went is left: no day of it, and nothing of why.
        let text = try #require(checkIns.days(.real).stored)
        #expect(try excused(checkIns.days(.real)).allSatisfy { $0 >= "2026-12-07" }, "\(name)")
        #expect(!text.contains(#/2026-12-0[1-6]/#) && !text.contains(#/(?i)(ill|fever|sick|systemic|pain|knee|rest)/#))
        let root = try #require(try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        let weeks = try #require(root["weeks"] as? [[String: Any]])
        return weeks.first { $0["weekStart"] as? String == "2026-11-30" }?["state"] as? String
    }

    @Test("Deleting the answers does not turn the days they held into missed ones")
    func deletedAnswersMissNothing() throws {
        #expect(try Self.weekOnceDeleted("no answer") { _, _, _ in } == "not_kept")
        let fever = try Self.weekOnceDeleted("fever") { checkIns, _, clock in
            try checkIns.answer(.systemic, .real, clock: clock)
        }
        #expect(fever == "kept")
        let stop = try Self.weekOnceDeleted("pain at night") { checkIns, store, clock in
            let report = PainReport(
                area: .knee, severity: .mild, changesStride: false, note: "severe pain at night")
            try checkIns.answer(report, in: store, clock: clock)
        }
        #expect(stop == "kept")
    }

    @Test("An answer is not deleted while the dates it held cannot be")
    func daysThatCannotGo() throws {
        let store = try StrideStore.inMemory(.real)
        let folder = Folder()
        defer { folder.remove() }
        let checkIns = CheckInStore(directory: folder.url)
        try checkIns.answer(.systemic, .real, clock: FitnessFixture.clock)
        try FileManager.default.createDirectory(at: folder.file, withIntermediateDirectories: false)
        #expect(throws: (any Error).self) { try checkIns.deleteAnswers(in: store, clock: Self.later(days: 7)) }
        #expect(checkIns.kept(.real).stored != nil)

        try FileManager.default.removeItem(at: folder.file)
        try checkIns.deleteAnswers(in: store, clock: Self.later(days: 7))
        #expect(checkIns.kept(.real).stored == nil)
    }
}
