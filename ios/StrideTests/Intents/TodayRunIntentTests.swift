import Foundation
import StrideEngine
import Testing

@testable import Stride

/// "What's my run today?" (IOS-092): the answer is the engine's sentence for today's session in the plan screen's own
/// words, read from the database, else from today's widget snapshot.
@Suite("Today's run intent")
struct TodayRunIntentTests {
    @Test("The answer gives today's session with the plan screen's title, totals and step text")
    func answerIsThePlanScreensText() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let loader = TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
        let answer = TodayRunAnswer(live: { try loader.widget() }, file: nil, today: { fixture.clock.today })
        let text = await answer.text()

        var context = PlanContext(store: { fixture.store }, clock: fixture.clock, units: { .metric })
        context.preferences = fixture.preferences
        let view = try #require(try PlanLoader.load(context: context).saved?.view)
        let session = try #require(view.weeks.flatMap(\.days).first { $0.isToday }?.sessions.first { !$0.rest })
        let steps = try #require(session.stepsText)
        let details = try #require(session.detailsText)

        #expect(text == (try loader.widget()).answer)
        #expect(text == "Today: \(session.title) (\(details)): \(steps).")
    }

    @Test("Without a database the answer is today's widget snapshot")
    func answerFromTodaysSnapshot() async throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        let widget = try TodayWidgetFixture.demoWidget()
        try file.write(try JSONEncoder().encode(widget))

        let today = TodayRunAnswer(live: nil, file: file, today: { widget.date })
        #expect(await today.text() == widget.answer)

        let tomorrow = TodayRunAnswer(live: nil, file: file, today: { "2099-01-01" })
        #expect(await tomorrow.text() == WidgetText.noAnswer)
    }

    @Test("A database that cannot be read falls back to the snapshot, and with neither Stride says to open it")
    func fallbacks() async throws {
        let failing = TodayRunAnswer(live: { throw CancellationError() }, file: nil, today: { "2026-12-10" })
        #expect(await failing.text() == WidgetText.noAnswer)
        #expect(await TodayRunAnswer(live: nil, file: nil, today: { "2026-12-10" }).text() == WidgetText.noAnswer)
    }

    @Test("Until the first start is finished Siri says to open Stride, whatever is stored (IOS-135)")
    func beforeTheFirstStartIsFinished() async throws {
        let file = try TodayWidgetFixture.scratchFile()
        defer { TodayWidgetFixture.remove(file) }
        let widget = try TodayWidgetFixture.demoWidget()
        try file.write(try JSONEncoder().encode(widget))
        let answer = TodayRunAnswer(live: { widget }, file: file, today: { widget.date }, isReady: { false })
        #expect(await answer.text() == WidgetText.noAnswer)
    }

    @Test("The shortcut offers the intent")
    func shortcut() {
        #expect(StrideShortcuts.appShortcuts.count == 1)
        #expect(String(localized: TodayRunIntent.title) == "What's my run today?")
    }
}
