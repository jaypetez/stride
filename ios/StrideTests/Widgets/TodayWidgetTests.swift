import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The Today widget's snapshot (IOS-092): what the app writes to the app group after a sync, what the widget reads
/// back, when it rewrites it, and what each state of the day says.
@Suite("Today widget", .appCheckInsStayEmpty)
struct TodayWidgetTests {
    @Test("The snapshot the app writes reads back in the widget with every engine string")
    func snapshotRoundTrip() throws {
        let widget = try TodayWidgetFixture.demoWidget()
        let snapshot = try TodayWidgetFixture.snapshot(widget)
        #expect(snapshot.date == widget.date)
        #expect(snapshot.kind.rawValue == widget.kind)
        #expect(snapshot.answer == widget.answer)
        #expect(snapshot.planned == widget.planned)
        #expect(snapshot.note == widget.note)
        #expect(snapshot.sessions.map(\.title) == widget.sessions.map(\.title))
        #expect(snapshot.sessions.map(\.detailsText) == widget.sessions.map(\.detailsText))
        #expect(snapshot.sessions.map(\.stepsText) == widget.sessions.map(\.stepsText))
        #expect(snapshot.sessions.map(\.paceText) == widget.sessions.map(\.paceText))
        #expect(snapshot.sessions.flatMap(\.paces).map(\.label) == widget.sessions.flatMap(\.paces).map(\.label))
        #expect(snapshot.week.doneText == widget.week.doneText)
        #expect(snapshot.week.plannedText == widget.week.plannedText)
        #expect(snapshot.week.weekNumber == widget.week.weekNumber)
        #expect(snapshot.week.fraction == widget.week.fraction)
    }

    @Test("The demo day's snapshot is today's plan session in the plan screen's words")
    func demoDayMatchesThePlanScreen() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let widget = try TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
            .widget()
        var context = PlanContext(store: { fixture.store }, clock: fixture.clock, units: { .metric })
        context.preferences = fixture.preferences
        let view = try #require(try PlanLoader.load(context: context).saved?.view)
        let today = try #require(view.weeks.flatMap(\.days).first { $0.isToday })
        let sessions = today.sessions.filter { !$0.rest }

        #expect(widget.kind == "session")
        #expect(widget.date == fixture.clock.today)
        #expect(widget.planned.isEmpty)
        #expect(widget.sessions.map(\.title) == sessions.map(\.title))
        #expect(widget.sessions.map(\.stepsText) == sessions.map(\.stepsText))
        #expect(widget.sessions.map(\.detailsText) == sessions.map(\.detailsText))
        #expect(widget.sessions.flatMap(\.paces).map(\.label) == sessions.flatMap(\.paces).map(\.label))
        #expect(widget.week.weekNumber == view.weeks[try #require(view.currentWeekIndex)].weekNumber)
    }

    @Test("Publishing writes the snapshot and reloads the widget once, then only when it changes")
    func publishWritesOnChange() throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        let widget = try TodayWidgetFixture.demoWidget()
        let reloads = ReloadCounter()
        let publisher = TodayWidgetPublisher(
            snapshot: { widget }, unread: { widget }, file: file, reload: reloads.reload)

        #expect(publisher.publish() == .written)
        #expect(reloads.count == 1)
        #expect(file.read() == (try TodayWidgetFixture.snapshot(widget)))
        #expect(publisher.publish() == .unchanged)
        #expect(reloads.count == 1)

        let imperial = try TodayWidgetFixture.demoWidget(imperial: true)
        let miles = TodayWidgetPublisher(
            snapshot: { imperial }, unread: { imperial }, file: file, reload: reloads.reload)
        #expect(miles.publish() == .written)
        #expect(reloads.count == 2)
        #expect(file.read()?.week.doneText == imperial.week.doneText)
    }

    /// What the kept check-in says while the database cannot be read.
    enum Kept: CaseIterable {
        case nothing, mild, stop, unreadable
    }

    @Test("An unreadable database leaves no session, and only a stop reads as one", arguments: Kept.allCases)
    func failedReadHasNoSession(kept: Kept) throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let answers = file.url.deletingLastPathComponent().appending(component: "Store", directoryHint: .isDirectory)
        let checkIns = CheckInStore(directory: answers)
        let loader = TodayFixture.loader(fixture, checkIns)
        let mode = fixture.store.mode
        let reloads = ReloadCounter()
        let publisher = TodayWidgetPublisher(
            snapshot: { try loader.widget() },
            unread: { try TodayLoader.unreadWidget(checkIns, mode: mode, clock: loader.clock) },
            file: file, reload: reloads.reload)
        #expect(publisher.publish() == .written)
        #expect(file.read()?.sessions.isEmpty == false)

        switch kept {
        case .nothing: break
        case .mild: try checkIns.answer(.aboveNeck, mode, clock: loader.clock)
        case .stop: try checkIns.answer(.cardiac, mode, clock: loader.clock)
        case .unreadable:
            try FileManager.default.createDirectory(at: answers, withIntermediateDirectories: true)
            try Data([0xFF, 0xFE, 0xFF]).write(to: answers.appending(component: CheckInStore.fileName))
        }
        try fixture.store.close()
        #expect(throws: (any Error).self) { try loader.widget() }
        #expect(publisher.publish() == .written)
        #expect(reloads.count == 2)

        let shown = try #require(file.read())
        let content = TodayWidgetContent(snapshot: shown, isCurrent: true)
        #expect(shown.date == loader.clock.today)
        #expect(shown.sessions.isEmpty && shown.planned.isEmpty && shown.note == nil)
        if kept == .stop || kept == .unreadable {
            #expect(shown.kind == .halted && content.title == WidgetText.paused)
            #expect(shown.answer == "Coaching is paused today. Open Stride to see why.")
        } else {
            #expect(shown.kind == .unread && content.title == WidgetText.stale)
            #expect(content.message == nil && content.weekLine == nil && shown.answer == WidgetText.noAnswer)
        }
        #expect(publisher.publish() == .unchanged)
        // The morning notification has nothing to read, so none is posted.
        #expect(throws: (any Error).self) { try loader.morningReport() }
    }

    @Test("With nothing to show at all, no snapshot stays")
    func nothingToShow() throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        try file.write(try JSONEncoder().encode(try TodayWidgetFixture.demoWidget()))
        let reloads = ReloadCounter()
        let broken = TodayWidgetPublisher(
            snapshot: { throw CancellationError() }, unread: { throw CancellationError() }, file: file,
            reload: reloads.reload)
        #expect(broken.publish() == .failed)
        #expect(file.read() == nil)
        #expect(reloads.count == 1)
    }

    @Test("Until the first start is finished nothing is suggested, and an older snapshot goes (IOS-135)")
    func nothingBeforeTheFirstStartIsFinished() throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        let widget = try TodayWidgetFixture.demoWidget()
        let reloads = ReloadCounter()
        _ = TodayWidgetPublisher(
            snapshot: { widget }, unread: { widget }, file: file, reload: reloads.reload
        ).publish()

        let early = TodayWidgetPublisher(
            snapshot: { widget }, unread: { widget }, file: file, reload: reloads.reload, isReady: { false })
        #expect(early.publish() == .withheld)
        #expect(file.read() == nil && reloads.count == 2)
        #expect(early.publish() == .withheld)
        #expect(reloads.count == 2, "nothing to remove any more")
    }

    @Test("A file the widget cannot read is no snapshot")
    func unreadableFile() throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        #expect(file.read() == nil)
        try file.write(Data("{}".utf8))
        #expect(file.read() == nil)
    }

    @Test("A snapshot of the first version is never shown, and goes with the next one")
    func oldSnapshot() throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        let old = file.url.deletingLastPathComponent().appendingPathComponent(TodaySnapshotFile.oldFileName)
        func exists() -> Bool { FileManager.default.fileExists(atPath: old.path(percentEncoded: false)) }
        let widget = try JSONEncoder().encode(try TodayWidgetFixture.demoWidget())
        #expect(TodaySnapshotFile.fileName != TodaySnapshotFile.oldFileName)

        try widget.write(to: old)
        #expect(file.read() == nil)
        try file.write(widget)
        #expect(file.read() != nil && !exists())

        try widget.write(to: old)
        file.remove()
        #expect(file.read() == nil && !exists())
    }

    @Test("Deleting all data in You removes the widget's snapshot")
    func deleteAllDataClearsTheWidget() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let cleared = ReloadCounter()
        var services = harness.services
        services.clearWidget = cleared.reload
        try await YouDataEraser.wipeEverything(services: services)
        #expect(cleared.count == 1)
    }

    @Test("Days for the timeline: today's key and the next midnight in the zone")
    func days() throws {
        let zone = try #require(TimeZone(identifier: "America/New_York"))
        // 2026-12-11 03:00 UTC is still 10 December in New York.
        let instant = Date(timeIntervalSince1970: 1_796_958_000)
        #expect(TodaySnapshotDay.key(of: instant, in: .gmt) == "2026-12-11")
        #expect(TodaySnapshotDay.key(of: instant, in: zone) == "2026-12-10")
        let next = TodaySnapshotDay.nextDay(after: instant, in: zone)
        #expect(TodaySnapshotDay.key(of: next, in: zone) == "2026-12-11")
        #expect(TodaySnapshotDay.key(of: next.addingTimeInterval(-1), in: zone) == "2026-12-10")
    }

    @Test("Each state of the day has its own words")
    func contentByKind() throws {
        let demo = try TodayWidgetFixture.demoSnapshot()
        let session = TodayWidgetContent(snapshot: demo, isCurrent: true)
        let week = try #require(demo.week.weekNumber)
        #expect(session.header == WidgetText.todayInWeek(week))
        #expect(session.title == demo.sessions.first?.title)
        #expect(session.session == demo.sessions.first)
        #expect(session.inline == WidgetText.inlineRun(session.title))
        let weekDone = demo.week.doneText
        #expect(session.weekLine == WidgetText.weekProgress(weekDone, of: try #require(demo.week.plannedText)))

        let rest = TodayWidgetContent(snapshot: try TodayWidgetFixture.snapshot(kind: .rest), isCurrent: true)
        #expect(rest.title == WidgetText.restDay)
        #expect(rest.session == nil)
        #expect(rest.message == WidgetText.restMessage)
        let held = TodayWidgetContent(
            snapshot: try TodayWidgetFixture.snapshot(kind: .rest, note: "Do not race."), isCurrent: true)
        #expect(held.title == WidgetText.restDay)
        #expect(held.message == "Do not race.")

        let done = TodayWidgetContent(
            snapshot: try TodayWidgetFixture.snapshot(kind: .done, note: "Easy run."), isCurrent: true)
        #expect(done.title == WidgetText.done)
        #expect(done.message == "Easy run.")
        #expect(done.session == nil)
        #expect(done.inline == WidgetText.done)

        let halted = TodayWidgetContent(
            snapshot: try TodayWidgetFixture.snapshot(kind: .halted, note: "See a doctor."), isCurrent: true)
        #expect(halted.title == WidgetText.paused)
        #expect(halted.message == "See a doctor.")

        let empty = TodayWidgetContent(snapshot: try TodayWidgetFixture.snapshot(kind: .empty), isCurrent: true)
        #expect(empty.title == WidgetText.nothingPlanned)

        let stale = TodayWidgetContent(snapshot: demo, isCurrent: false)
        #expect(stale.title == WidgetText.stale)
        #expect(stale.week == nil)

        let none = TodayWidgetContent(snapshot: nil, isCurrent: true)
        #expect(none.title == WidgetText.nothingPlanned)
        #expect(none.weekLine == nil)
    }

    @Test("Without a plan the widget shows the suggested workout and this week's distance")
    func suggestedWorkout() throws {
        let store = try StrideStore.inMemory(.real)
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        try DemoMode.load(into: store, today: clock.today, fallbackZone: .gmt)
        let suite = "TodayWidget-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        let widget = try TodayLoader(store: store, preferences: preferences, clock: clock).widget()
        let content = TodayWidgetContent(snapshot: try TodayWidgetFixture.snapshot(widget), isCurrent: true)

        #expect(widget.kind == "suggested")
        #expect(widget.week.plannedText == nil)
        #expect(content.header == WidgetText.suggested)
        #expect(content.weekLine == WidgetText.weekDone(widget.week.doneText))
    }
}
