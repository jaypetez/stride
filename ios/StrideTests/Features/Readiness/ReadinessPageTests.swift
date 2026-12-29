import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The readiness page (IOS-123): what it shows of each day the engine gives, and that the runner's own answers change it
/// as on Android and never lift a hold.
@MainActor
@Suite("Readiness page", .appCheckInsStayEmpty)
struct ReadinessPageTests {
    private static let bad = (energy: 1, soreness: 5, stress: 5)
    private static let great = (energy: 5, soreness: 1, stress: 1)

    @Test("A signal without a reading says what is missing and shows no number")
    func missingSignals() throws {
        let model = try #require(try TodayFixture.page("race day").report.readiness)
        let missing = model.signals.filter { $0.status == .noData }
        #expect(missing.map(\.id).contains(.restingHr) && missing.map(\.id).contains(.selfReport))
        for signal in missing {
            #expect(signal.value == nil && signal.normal == nil && signal.trackPosition == nil, "\(signal.id)")
            #expect(!signal.sentence.isEmpty && !signal.word.isEmpty, "\(signal.id)")
        }
        let sleep = try #require(model.signals.first { $0.id == .sleep })
        #expect(sleep.word == TodayText.learning("0 of 14"))
    }

    @Test("Every signal of a full day has its value, the normal range and a word")
    func fullDay() throws {
        let model = try #require(try TodayFixture.page("a hard day eased by the readings").report.readiness)
        #expect(model.signals.count == 5)
        for signal in model.signals where signal.id != .selfReport {
            #expect(signal.value != nil && signal.normal != nil && !signal.word.isEmpty, "\(signal.id)")
        }
        #expect(ReadinessContent.tone(model.verdict) == .caution)
    }

    @Test("Each signal opens the metric page Android opens, and that page exists")
    func trends() {
        let pages: [ReadinessSignalModel.Signal: MetricId] = [
            .restingHr: .restingHr, .hrv: .hrv, .sleep: .sleep, .load: .fatigue,
        ]
        for (signal, metric) in pages {
            #expect(signal.metric == metric)
            #expect(Route.metric(id: metric.rawValue).hasScreen)
        }
        #expect(ReadinessSignalModel.Signal.selfReport.metric == nil)
    }

    @Test("The method it links to is on the bundled page")
    func method() throws {
        #expect(try #require(MethodsPage.bundled()).anchors["readiness"] != nil)
    }

    @Test(
        "While training is stopped only the stop is there, in Today's words",
        arguments: [
            "a cardiac sign", "the day after a cardiac sign", "a warning sign in a pain note",
            "an answer that cannot be read", "a plan state that cannot be read",
        ])
    func stopped(name: String) throws {
        let page = try TodayFixture.page(name)
        guard case .stop(let shown) = ReadinessShown(.loaded(page)) else {
            Issue.record("the page shows more than the stop")
            return
        }
        #expect(shown.report.answer == page.report.answer)
        let hero = TodayHeroContent(page)
        #expect(hero.tone == .stop && !hero.lines.isEmpty)
        #expect(hero.number == nil && hero.steps.isEmpty && hero.details == nil)
    }

    @Test("Loading, a failure, a day without readiness, a stop and a normal day each have a page of their own")
    func shown() throws {
        func name(_ state: TodayState) -> String {
            switch ReadinessShown(state) {
            case .loading: "loading"
            case .error: "error"
            case .stop: "stop"
            case .readiness: "readiness"
            }
        }
        #expect(name(.loading) == "loading")
        #expect(name(.failed) == "error")
        #expect(name(.loaded(try TodayFixture.page("a normal day") { $0["readiness"] = nil })) == "error")
        #expect(name(.loaded(try TodayFixture.page("a cardiac sign"))) == "stop")
        #expect(name(.loaded(try TodayFixture.page("a normal day"))) == "readiness")
    }

    @Test(
        "A held day says so first, whatever the signals say",
        arguments: [
            ("a fever", "You are ill. Rest until you are better."),
            ("a head cold", "You have a cold. Easy running at most today."),
            ("severe pain", "No running today, whatever your signals say."),
            ("mild pain and tired", "Easy running at most today, whatever your signals say."),
        ])
    func held(name: String, headline: String) throws {
        let page = try TodayFixture.page(name)
        #expect(page.report.answer.kind != .halted)
        let model = try #require(page.report.readiness)
        #expect(model.headline == headline && !model.waitingForToday)
        #expect(ReadinessContent.tone(model.verdict) == .caution)
    }

    @Test("Bad answers make today easier, another answer replaces them, and removing them gives the day back")
    func ownAnswers() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try TodayFixture.unlinkToday(fixture)
        let checkIns = CheckInStore()
        let plan = PlanModel(context: TodayCheckInTests.context(fixture, checkIns, fixture.clock))
        await plan.load()
        let loader = TodayFixture.loader(fixture, checkIns)
        let before = try loader.load()

        await plan.saveFeel(energy: Self.bad.energy, soreness: Self.bad.soreness, stress: Self.bad.stress)
        let tired = try loader.load()
        let readiness = try #require(tired.report.readiness)
        #expect(readiness.verdict == .ease && readiness.selfReport?.energy == 1)
        #expect(readiness.signals.first { $0.id == .selfReport }?.status == .strained)

        await plan.saveFeel(energy: Self.great.energy, soreness: Self.great.soreness, stress: Self.great.stress)
        let fresh = try loader.load()
        #expect(fresh.feel?.soreness == 1)
        #expect(fresh.report.answer == before.report.answer, "good answers add nothing")

        await plan.removeFeel()
        #expect(try fixture.store.selfReport(date: fixture.clock.today) == nil)
        #expect(plan.adaptMessage == nil)
        let after = try loader.load()
        #expect(after.feel == nil && after.report == before.report)
    }

    @Test("Good answers lift no hold and end no stop", arguments: [CheckInSymptom.systemic, .cardiac])
    func answersLiftNoHold(symptom: CheckInSymptom) async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try TodayFixture.unlinkToday(fixture)
        let checkIns = CheckInStore()
        try checkIns.answer(symptom, fixture.store.mode, clock: fixture.clock)
        let plan = PlanModel(context: TodayCheckInTests.context(fixture, checkIns, fixture.clock))
        await plan.load()
        let loader = TodayFixture.loader(fixture, checkIns)
        let before = try loader.load().report

        await plan.saveFeel(energy: Self.great.energy, soreness: Self.great.soreness, stress: Self.great.stress)
        let after = try loader.load().report
        #expect(after.answer == before.answer && after.checkIn == before.checkIn)
        #expect(after.readiness?.headline == before.readiness?.headline)
        #expect((after.answer.kind == .halted) == (symptom == .cardiac))
    }

    @Test("Answers that cannot be removed say so and stay")
    func removalFails() async throws {
        let context = PlanContext(
            store: { nil }, clock: .pinned(at: PlanFixture.now, zone: .gmt), units: { .metric })
        let plan = PlanModel(context: context)
        await plan.removeFeel()
        #expect(plan.adaptMessage == CheckInText.notChanged)
    }

    @Test("The words are in the page's own catalog")
    func words() {
        #expect(ReadinessText.normal("45 to 52 bpm") == "Your normal: 45 to 52 bpm")
        #expect(ReadinessText.effort(7) == "7 of 10 · Hard")
        #expect(ReadinessText.effortChoice(10) == "10, All out")
    }
}
