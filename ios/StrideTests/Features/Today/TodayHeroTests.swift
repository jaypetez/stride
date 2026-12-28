import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The one place that says what to do today (IOS-120): what the hero picks from each day the engine gives, and that
/// nothing beside it says otherwise.
@MainActor
@Suite("Today's hero")
struct TodayHeroTests {
    @Test("A planned session: its number, time, steps and why, with one main button")
    func session() throws {
        let page = try TodayFixture.page("a normal day")
        let session = try #require(page.report.answer.session)
        let hero = TodayHeroContent(page)
        #expect(hero.tone == .go && hero.tag == TodayText.title)
        #expect(hero.title == session.title && hero.number == session.number && hero.unit == session.unit)
        #expect(hero.supporting == "About 39m, with 10 min at 4:16 /km")
        #expect(hero.details == session.description && hero.steps == session.steps)
        #expect(hero.change == nil)
        #expect(hero.actions == [.openSession(date: TodayFixture.day, index: 0), .adjust])
    }

    @Test("A changed session says what was planned, what happened to it, and only that")
    func changed() throws {
        let page = try TodayFixture.page("a hard day eased by the readings")
        let change = try #require(page.report.answer.change)
        let hero = TodayHeroContent(page)
        #expect(hero.tone == .caution && hero.tag == TodayText.tagChanged)
        #expect(hero.change == change.sentence)
        // The sentence names the planned session, so it is not struck through a second time.
        #expect(hero.struck == nil)

        let pain = TodayHeroContent(try TodayFixture.page("mild pain"))
        #expect(pain.struck == "Interval run")
    }

    @Test("Rest, a hold's rest and nothing to suggest are calm, with no number to chase")
    func rest() throws {
        let rest = TodayHeroContent(try TodayFixture.page("a rest day of the plan"))
        #expect(rest.tone == .calm && rest.number == TodayText.rest && rest.title == TodayText.restTitle)
        #expect(rest.supporting == TodayText.restMessage && rest.actions == [.openPlan])

        let fever = TodayHeroContent(try TodayFixture.page("a fever"))
        #expect(fever.tone == .calm && fever.tag == TodayText.tagChanged && fever.title == "Rest instead")
        #expect(fever.supporting == nil && fever.change == "Interval run became a rest day.")

        let none = TodayHeroContent(TodayFixture.firstStart())
        #expect(none.title == TodayText.noneTitle && none.number == nil && none.actions.isEmpty)
    }

    @Test("Race day, and a race a check-in holds")
    func race() throws {
        let race = TodayHeroContent(try TodayFixture.page("race day"))
        #expect(race.title == "Race" && race.tone == .go)
        let page = try TodayFixture.page("race day with a head cold")
        let held = TodayHeroContent(page)
        #expect(held.tone == .calm && held.title == TodayText.noRacing && held.number == TodayText.rest)
        #expect(TodayScreen.race(page.report) == TodayText.noRacing)
    }

    @Test("Done opens the run, skipped the plan, and a suggestion says that it is one")
    func otherSessions() throws {
        let done = TodayHeroContent(try TodayFixture.done(run: 7))
        #expect(done.tag == TodayText.tagDone && done.title == "Interval run, done")
        #expect(done.supporting == "39m" && done.actions == [.openRun(7)])

        let skipped = TodayHeroContent(try TodayFixture.session("SKIPPED", ["skipped": true]))
        #expect(skipped.tone == .calm && skipped.tag == TodayText.tagSkipped)
        #expect(skipped.number == nil && skipped.steps.isEmpty)
        #expect(skipped.actions == [.openSession(date: TodayFixture.day, index: 0)])

        let suggested = TodayHeroContent(try TodayFixture.page("no plan"))
        #expect(suggested.tag == TodayText.tagSuggested)
        #expect(suggested.actions == [.openSession(date: TodayFixture.day, index: 0)])
        let next = TodayHeroContent(
            try TodayFixture.page("no plan") { report in
                try TodayFixture.edit(&report, "beside") { $0["ranToday"] = true }
            })
        #expect(next.tag == TodayText.tagNext)
        let waiting = TodayHeroContent(try TodayFixture.session("WAITING", [:]))
        #expect(waiting.title == TodayText.waitingTitle && waiting.number == nil && waiting.steps.isEmpty)
    }

    @Test("A run that may have been the session is asked about instead of offering a second one")
    func ranToday() throws {
        let page = try TodayFixture.ranToday()
        let hero = TodayHeroContent(page)
        #expect(hero.title == TodayText.replacedTitle && hero.number == nil && hero.steps.isEmpty)
        let run = try #require(page.report.beside.lastRun)
        #expect(hero.supporting == "You ran \(run.distance) today. Planned: Interval run, 7.5 km.")
        #expect(hero.actions == [.replaced(true), .replaced(false)])
    }

    /// The days on which training is stopped, and the check-in kept on them.
    nonisolated private static let stops = [
        Stop(name: "a cardiac sign"), Stop(name: "the day after a cardiac sign"),
        Stop(name: "a warning sign in a pain note", again: .pain), Stop(name: "no plan, with a cardiac sign"),
        Stop(name: "an answer that cannot be read", again: .illness), Stop(name: "a plan state that cannot be read"),
        Stop(name: "a plan state that cannot be read, after a fever"),
    ]

    struct Stop: Sendable {
        let name: String
        /// What the hero asks about again; nil when a new answer would change nothing.
        var again: CheckInTopic?
    }

    @Test("While training is stopped the page has no session, pace, distance or countdown", arguments: stops)
    func stopped(_ stop: Stop) throws {
        let page = try TodayFixture.page(stop.name)
        let hero = TodayHeroContent(page)
        #expect(hero.tone == .stop && hero.tag == TodayText.tagStop)
        #expect(hero.number == nil && hero.steps.isEmpty && hero.details == nil && hero.change == nil)
        #expect(hero.actions == stop.again.map { [TodayHeroContent.Action.checkInAgain($0)] } ?? [])
        for words in hero.words + [TodayScreen.subtitle(page.report, isShort: false)] {
            #expect(words.range(of: #"\d ?(km|mi|min|m|h)\b|\d:\d\d|race|week"#, options: .regularExpression) == nil)
        }
        #expect(page.report.beside.lastRun == nil && page.report.beside.race == nil)
        #expect(TodayScreen.race(page.report) == nil)
    }

    @Test("A stop says when to call for help, except when only the saved data cannot be read")
    func emergency() throws {
        for name in ["a cardiac sign", "a warning sign in a pain note", "no plan, with a cardiac sign"] {
            let hero = TodayHeroContent(try TodayFixture.page(name))
            #expect(hero.title == PlanAdaptText.checkInStopTitle && hero.emergency == PlanAdaptText.emergency)
        }
        let lost = TodayHeroContent(try TodayFixture.page("an answer that cannot be read"))
        #expect(lost.title == PlanAdaptText.checkInAgainTitle)
        #expect(lost.emergency == PlanAdaptText.unreadableEmergency)
        let data = TodayHeroContent(try TodayFixture.page("a plan state that cannot be read"))
        #expect(data.title == TodayText.notWorkedOutTitle && data.emergency == nil && !data.lines.isEmpty)
    }

    /// A stop for pain the saved plan has, whatever else cannot be read.
    private static func painStop(_ values: [String: Any]) throws -> TodayPage {
        try TodayFixture.page("a warning sign in a pain note") { report in
            try TodayFixture.edit(&report, "checkIn") { $0.merge(values) { $1 } }
        }
    }

    @Test("A stop for pain can be answered again from Today, also when only the saved plan has it")
    func painStop() throws {
        let plan = TodayHeroContent(try Self.painStop(["pain": NSNull()]))
        #expect(plan.actions == [.checkInAgain(.pain)] && plan.emergency == PlanAdaptText.emergency)

        let unreadable = TodayHeroContent(try Self.painStop(["pain": NSNull(), "painUnreadable": true]))
        #expect(unreadable.title == PlanAdaptText.checkInAgainTitle)
        #expect(unreadable.lines == [CheckInText.painUnreadable] && unreadable.actions == [.checkInAgain(.pain)])
        #expect(unreadable.emergency == PlanAdaptText.unreadableEmergency)
    }

    @Test("A plan that cannot be read is said before a stop for pain, for no answer brings the session back")
    func planBeforePain() throws {
        var page = try Self.painStop(["planUnreadable": true])
        page.planUnreadable = true
        let hero = TodayHeroContent(page)
        #expect(hero.title == TodayText.planUnreadableTitle)
        #expect(hero.lines.first == TodayText.planUnreadableMessage && hero.lines.count > 1)
        #expect(hero.actions == [.checkInAgain(.pain)] && hero.emergency == PlanAdaptText.emergency)

        page = try Self.painStop(["planUnreadable": true, "pain": NSNull(), "painUnreadable": true])
        page.planUnreadable = true
        #expect(TodayHeroContent(page).emergency == PlanAdaptText.unreadableEmergency)
    }

    @Test(
        "The readiness card's word and the hero come from one day: ready beside a kept session, ease beside an eased one"
    )
    func readinessAgrees() throws {
        let ready = try TodayFixture.page("a normal day").report
        #expect(ready.readiness?.verdict == .ready && ready.readiness?.change.kind == .kept)
        let eased = try TodayFixture.page("a hard day eased by the readings").report
        let readiness = try #require(eased.readiness)
        #expect(readiness.verdict == .ease)
        #expect(readiness.change.sentence == eased.answer.change?.sentence)
        #expect(TodayReadinessCard.signals(readiness).contains { $0.status == .strained })
        let strained = try #require(readiness.signals.first { $0.status == .strained })
        #expect(TodayReadinessCard.status(strained).contains(try #require(strained.normal)))
    }

    @Test("What was not measured last night is not in yet, never a zero, and yesterday's is named so")
    func readings() throws {
        let page = try TodayFixture.page("a normal day")
        let all = TodayReading.all(page.report.beside)
        #expect(all.map(\.id) == ["restingHr", "sleep", "hrv", "bodyBattery", "stress"])
        #expect(all.allSatisfy { !$0.isMissing })

        let earlier = TodayReading.all(try TodayFixture.page("a rest day of the plan").report.beside)
        #expect(earlier.map(\.id) == ["restingHr", "sleep"])
        #expect(earlier.allSatisfy { $0.isMissing && $0.value == "–" })
        #expect(earlier.first?.caption?.contains("47 bpm") == true)

        let noSleep = try TodayFixture.page("a normal day") { report in
            try TodayFixture.edit(&report, "beside") { beside in
                try TodayFixture.edit(&beside, "body") { $0["tiles"] = [["kind": "restingHr", "value": "47"]] }
            }
        }
        let sleep = try #require(TodayReading.all(noSleep.report.beside).first { $0.id == "sleep" })
        #expect(sleep.isMissing && sleep.value == "–" && sleep.caption == TodayText.notIn)
        let none = TodayReading.all(TodayFixture.firstStart().report.beside)
        #expect(none.map(\.value) == ["–", "–"])
    }

    @Test("The line under the title: the day, the week of the plan and the countdown")
    func subtitle() throws {
        let report = try TodayFixture.page("a normal day").report
        let day = TodayDates.day("2026-12-10")
        #expect(TodayScreen.subtitle(report, isShort: false) == "\(day) · Week 5 of 12 · 52 days to race")
        #expect(TodayScreen.subtitle(report, isShort: true) == day)
        #expect(TodayText.daysToRace(1) == "1 day to race")
    }

    @Test("Only buttons whose page exists are offered")
    func onlyBuiltPages() throws {
        #expect(BuiltPage.session(date: TodayFixture.day, index: 0) != nil)
        #expect(BuiltPage.planEdit == .planEdit && Route.readiness.hasScreen)
        #expect(TodayScreen.coach(try TodayFixture.page("a normal day").report).hasScreen)
        #expect(Route.metric(id: "restingHr").hasScreen && Route.metric(id: "sleep").hasScreen)
    }

    @Test("An engine text as its number and its unit")
    func figure() {
        #expect(TodayFigure("20.53 km").value == "20.53" && TodayFigure("20.53 km").unit == "km")
        #expect(TodayFigure("1:55:00").value == "1:55:00" && TodayFigure("1:55:00").unit == nil)
    }
}

/// The cards beside the hero say what it says.
extension TodayHeroTests {
    private func readiness(_ page: TodayPage) throws -> ReadinessHeading {
        ReadinessHeading(try #require(page.report.readiness), on: page.report)
    }

    @Test("A day a check-in holds to rest says rest on the readiness card too, an easy day does not")
    func readinessOnAHeldDay() throws {
        for name in ["a fever", "severe pain", "a head cold and pain", "no plan, with a fever"] {
            let heading = try readiness(try TodayFixture.page(name))
            #expect(heading.title == TodayText.readinessRest && heading.word == TodayText.rest, "\(name)")
        }
        // The readings are not in yet: the rest is still said.
        let waiting = try TodayFixture.page("a fever") { report in
            try TodayFixture.edit(&report, "readiness") { $0["waitingForToday"] = true }
        }
        #expect(try readiness(waiting).title == TodayText.readinessRest)
        for name in ["a head cold", "mild pain", "a hard day eased by the readings"] {
            let heading = try readiness(try TodayFixture.page(name))
            #expect(heading.title == TodayText.readiness(.ease) && heading.word == "Ease off", "\(name)")
        }
    }

    @Test("Nothing says to train once the session is done, skipped or run")
    func readinessAfterTheRun() throws {
        #expect(try readiness(try TodayFixture.page("a normal day")).headline.contains("Train as planned"))
        let next = try TodayFixture.page("no plan") { report in
            try TodayFixture.edit(&report, "beside") { $0["ranToday"] = true }
        }
        let after = [
            try TodayFixture.done(run: 7), try TodayFixture.session("SKIPPED", ["skipped": true]),
            try TodayFixture.ranToday(), next,
        ]
        for page in after {
            let heading = try readiness(page)
            #expect(heading.headline == TodayText.readinessNormal)
            #expect(heading.title == TodayText.readiness(.ready) && heading.word == "Ready")
        }
    }

    @Test("The check-in card that holds more comes first")
    func strictestCardFirst() throws {
        #expect(try TodayFixture.page("a head cold and pain").report.checkIn.painHoldsMore)
        for name in ["a fever", "a head cold", "mild pain", "a cardiac sign", "an answer that cannot be read"] {
            let checkIn = try TodayFixture.page(name).report.checkIn
            #expect(!checkIn.painHoldsMore, "\(name)")
        }
    }
}
