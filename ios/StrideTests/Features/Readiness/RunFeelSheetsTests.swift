import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The sheet of "How did it feel?" as one window keeps it: above the layouts, and open again for what came too late.
@MainActor
@Suite("The sheet for how a run felt")
struct RunFeelSheetsTests {
    private static let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)

    /// The sheets over the demo's runs as the runner's own, and two runs of the last days.
    private static func made() throws -> (sheets: RunFeelSheets, checkIns: CheckInStore, runs: [Int64]) {
        let rows = try StrideStore.inMemory(.real)
        try DemoMode.load(into: rows, today: PlanFixture.today, fallbackZone: .gmt)
        let months = try RunsLoader.list(context: RunsFixture.context(rows)).months
        let runs = Array(months.flatMap(\.rows).map(\.id).prefix(2))
        try #require(runs.count == 2)
        let checkIns = CheckInStore()
        let store = RunFeelStore(store: { rows }, clock: clock, checkIns: checkIns)
        return (RunFeelSheets(store: store), checkIns, runs)
    }

    @Test("What is typed stays with the run until the sheet is gone")
    func draft() async throws {
        let (sheets, _, runs) = try Self.made()
        await sheets.model(runs[0]).load(runs[0])
        sheets.open(runs[0])
        sheets.current?.draft.note = "Windy"
        // A new card on another layout asks for the same model and reads the answer again.
        await sheets.model(runs[0]).load(runs[0])
        #expect(sheets.isOpen && sheets.current?.draft.note == "Windy")
        await sheets.save(effort: 5, note: "Windy")
        #expect(!sheets.isOpen && sheets.saves == 1 && !sheets.dismissed())
        sheets.open(runs[1])
        #expect(sheets.current?.draft == RunFeelDraft(), "never the last run's")
    }

    @Test("Save and then Close at once: the question opens the sheet again", arguments: [true, false])
    func closedBeforeTheResult(isGoneFirst: Bool) async throws {
        let (sheets, checkIns, runs) = try Self.made()
        sheets.open(runs[0])
        let saving = Task { await sheets.save(effort: nil, note: "I fainted") }
        sheets.close()
        if isGoneFirst { sheets.dismissed() }
        await saving.value
        if !isGoneFirst { #expect(!sheets.isOpen && sheets.dismissed()) }
        #expect(sheets.isOpen && sheets.current?.asking != nil)
        #expect(checkIns.summary(.real, clock: Self.clock).stopped)

        await sheets.answer(had: false)
        #expect(!sheets.isOpen && !checkIns.summary(.real, clock: Self.clock).stopped)
        #expect(!sheets.dismissed())
    }

    @Test("A question that was seen and closed does not come back")
    func seen() async throws {
        let (sheets, checkIns, runs) = try Self.made()
        sheets.open(runs[0])
        await sheets.save(effort: nil, note: "I fainted")
        #expect(sheets.isOpen && sheets.current?.asking != nil)
        sheets.close()
        #expect(!sheets.dismissed() && !sheets.isOpen)
        sheets.open(runs[0])
        #expect(sheets.current?.asking == nil && checkIns.summary(.real, clock: Self.clock).stopped)
    }

    @Test("The question about one run waits for the sheet of another")
    func anotherRun() async throws {
        let (sheets, _, runs) = try Self.made()
        sheets.open(runs[0])
        let saving = Task { await sheets.save(effort: nil, note: "I fainted") }
        await Task.yield()
        sheets.close()
        sheets.dismissed()
        sheets.open(runs[1])
        sheets.current?.draft.note = "Windy"
        await saving.value
        #expect(sheets.run == runs[1] && sheets.current?.draft.note == "Windy", "nothing typed is taken away")
        sheets.close()
        #expect(sheets.dismissed())
        #expect(sheets.run == runs[0] && sheets.isOpen && sheets.current?.asking != nil)
    }

    @Test("Each save that fails is said, a second one too")
    func failures() async throws {
        let (sheets, _, runs) = try Self.made()
        sheets.open(runs[0])
        for count in 1...2 {
            await sheets.save(effort: 11, note: nil)
            #expect(sheets.failures == count && sheets.isOpen && sheets.current?.failed == true)
        }
    }
}
