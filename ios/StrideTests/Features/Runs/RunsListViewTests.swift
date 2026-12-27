import StrideEngine
import SwiftUI
import Testing

@testable import Stride

/// How the runs list and the Records page behave (IOS-131): the newest load and the last answer win, the filter is
/// kept, and no text is squeezed.
@MainActor
@Suite("Runs list and Records views")
struct RunsListViewTests {
    private enum ReadError: Error {
        case broken
    }

    /// Lets a test decide when a read is done.
    private actor Gate {
        private var isOpen = false
        private var waiting: [CheckedContinuation<Void, Never>] = []

        func pass() async {
            if isOpen { return }
            await withCheckedContinuation { waiting.append($0) }
        }

        func open() {
            isOpen = true
            waiting.forEach { $0.resume() }
            waiting = []
        }
    }

    @Test("A slow load never replaces what a later one read")
    func newestLoadWins() async {
        let list = NewestLoad<String>()
        #expect(list.state == .loading)
        let gate = Gate()
        let slow = Task {
            await list.load {
                await gate.pass()
                return "old"
            }
        }
        // The slow load has to start first.
        while !list.hasStarted { await Task.yield() }
        await list.load { "new" }
        #expect(list.state == .loaded("new"))
        await gate.open()
        await slow.value
        #expect(list.state == .loaded("new"))

        await list.load { throw ReadError.broken }
        #expect(list.state == .failed)
    }

    private actor Written {
        private(set) var values: [String] = []
        func add(_ value: String) { values.append(value) }
    }

    @Test("Answers are stored in the order they were given, and a failed one says so")
    func answersKeepTheirOrder() async {
        let queue = VerdictQueue()
        let gate = Gate()
        let written = Written()
        let first = Task {
            await queue.save {
                await gate.pass()
                await written.add("yes")
            }
        }
        while !queue.isSaving { await Task.yield() }
        let second = Task { await queue.save { await written.add("undo") } }
        for _ in 0..<20 { await Task.yield() }
        #expect(await written.values.isEmpty)
        await gate.open()
        #expect(await first.value)
        #expect(await second.value)
        #expect(await written.values == ["yes", "undo"])
        #expect(await queue.save { throw ReadError.broken } == false)
    }

    @Test("A window keeps the runs filter while other screens are shown, and starts with everything")
    func filterSurvivesLeavingTheList() {
        let navigation = AppNavigation()
        #expect(navigation.runsFilter == RunsFilterModel.everything)
        navigation.progressSection = .runs
        navigation.runsFilter = "races"
        navigation.progressSection = .records
        navigation.selected = .today
        navigation.open(NavigationTarget(destination: .progress))
        #expect(navigation.runsFilter == "races")
    }

    /// The rows' heights, in the widths of an iPhone and of the list beside an open run.
    @Test("Every row and card keeps its height when it is offered less, so no text is drawn over another")
    func nothingIsSqueezed() throws {
        let store = try RacesFixture.store()
        let context = RacesFixture.context(store)
        let first = try RacesLoader.load(context: context)
        let rejected = try #require(first.history.first)
        try RacesLoader.setVerdict(.rejected, activityId: rejected.id, context: context)
        let page = try RacesLoader.load(context: context)
        let list = try RunsLoader.list(context: RunsFixture.context(store))
        let month = try #require(list.filters.first?.months.first)
        let race = try #require(list.rows.first { $0.isRace })

        let parts: [(String, AnyView)] = [
            ("run", AnyView(RunRow(row: try #require(month.rows.first)))),
            ("race", AnyView(RunRow(row: race, isSelected: true))),
            ("month", AnyView(RunsMonthHeader(month: month))),
            ("question", AnyView(RacesConfirmCard(run: try #require(page.toConfirm.first)) { _, _ in })),
            ("latest", AnyView(RacesLatestRecord(record: try #require(page.latest)))),
            ("records", AnyView(RacesRecordTiles(records: page.records))),
            ("past race", AnyView(RacesRunCard(run: try #require(page.history.first)) { _, _ in })),
            ("rejected", AnyView(RacesRunCard(run: try #require(page.rejected.first)) { _, _ in })),
            ("note", AnyView(RacesNote(text: try #require(page.missing)))),
        ]
        for (name, part) in parts {
            for text in [DynamicTypeSize.large, .accessibility5] {
                for width in [CGFloat(358), 264] {
                    let view = part.environment(\.dynamicTypeSize, text)
                    let lost = FloodlitComponentTests.lostHeight(of: view, width: width)
                    #expect(abs(lost) < 1, "\(name) at \(text), \(width) wide, loses \(lost)")
                }
            }
        }
    }
}
