import Foundation
import StrideEngine
import Testing

@testable import Stride

/// "What's my run today?" (IOS-092): the answer is the engine's sentence for today's session in the plan screen's own
/// words, read from the database only.
@Suite("Today's run intent", .appCheckInsStayEmpty)
struct TodayRunIntentTests {
    @Test("The answer gives today's session with the plan screen's title, totals and step text")
    func answerIsThePlanScreensText() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let loader = TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
        let answer = TodayRunAnswer(live: { try loader.widget() })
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

    @Test("When the database cannot be read Siri says to open Stride and names no session")
    func cannotBeRead() async throws {
        #expect(await TodayRunAnswer(live: { throw CancellationError() }).text() == WidgetText.noAnswer)

        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let loader = TodayFixture.loader(fixture, CheckInStore())
        try fixture.store.close()
        #expect(await TodayRunAnswer(live: { try loader.widget() }).text() == WidgetText.noAnswer)
    }

    @Test("Until the first start is finished Siri says to open Stride, whatever is stored (IOS-135)")
    func beforeTheFirstStartIsFinished() async throws {
        let widget = try TodayWidgetFixture.demoWidget()
        let answer = TodayRunAnswer(live: { widget }, isReady: { false })
        #expect(await answer.text() == WidgetText.noAnswer)
    }

    @Test("The shortcut offers the intent")
    func shortcut() {
        #expect(StrideShortcuts.appShortcuts.count == 1)
        #expect(String(localized: TodayRunIntent.title) == "What's my run today?")
    }
}
