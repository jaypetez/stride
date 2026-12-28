import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The pain check-in and the self-report (IOS-121; Android `TodayViewModelTest`): the answer holds before anything
/// else, a question about a warning sign comes before every advice, the plan changes only when the runner says so, and
/// Today, the widget and the morning report follow without the reason.
@MainActor
@Suite("Pain check-in")
struct PainCheckInTests {
    private static func model(_ fixture: TodayFixture.Synced, _ checkIns: CheckInStore) -> PlanModel {
        let model = PlanModel(context: TodayCheckInTests.context(fixture, checkIns, fixture.clock))
        model.setCheckInOpen(true, topic: .pain)
        return model
    }

    /// `body` with the demo season after a sync, today's run off its session, and a store of its own.
    private static func withFixture(
        _ body: (TodayFixture.Synced, CheckInStore, PlanModel) async throws -> Void
    ) async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try TodayFixture.unlinkToday(fixture)
        let checkIns = CheckInStore()
        let model = model(fixture, checkIns)
        // The day's own adaptation first, so that only the pain changes the plan below.
        await model.load()
        try await body(fixture, checkIns, model)
    }

    @Test("Severe pain rests today everywhere at once, and the plan changes only when the runner says so")
    func severePain() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            let loader = TodayFixture.loader(fixture, checkIns)
            let before = try fixture.store.savedPlan()
            model.checkIn.form = PainForm(severity: .severe, area: .knee)
            await model.runPain()

            let advice = try #require(model.checkIn.pain.advice)
            #expect(advice.level == .stop && !advice.runToday && advice.canApply)
            #expect(model.checkIn.kept?.painPhase == .rest)
            #expect(try fixture.store.savedPlan() == before)
            let page = try loader.load()
            #expect(page.report.answer.session == nil && page.report.checkIn.pain?.canApply == true)
            for text in [try loader.widget().answer, try loader.morningReport().body] {
                #expect(!text.localizedCaseInsensitiveContains("pain") && !text.contains("knee"))
            }

            await model.applyPain()
            #expect(model.checkIn.pain.applied)
            #expect(try fixture.store.savedPlan() != before)
            var previous = before
            previous?.slot = .previous
            #expect(try fixture.store.previousPlan() == previous)
            #expect(try loader.load().report.checkIn.pain?.inPlan == true)
        }
    }

    @Test("No symptoms after severe pain offers no run: the card says what Today says")
    func noSymptomsAfterSeverePain() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            await model.runCheckIn(.none)
            let fine = try #require(model.checkIn.result)
            #expect(!fine.today.isEmpty, "today has a run without the pain")
            model.checkIn.form = PainForm(severity: .severe, area: .knee)
            await model.runPain()
            model.setCheckInOpen(true)
            await model.runCheckIn(.none)
            let result = try #require(model.checkIn.result)
            #expect(result.today.isEmpty && !result.halted)
            #expect(result.changes.contains { $0.date == fixture.clock.today } && !result.reasons.isEmpty)
            #expect(try TodayFixture.loader(fixture, checkIns).load().report.answer.session == nil)
        }
    }

    @Test("A stop for pain stays a stop after no symptoms, with or without a plan; only the pain form ends it")
    func noSymptomsAfterAPainStop() async throws {
        for hasPlan in [true, false] {
            try await Self.withFixture { fixture, checkIns, model in
                if !hasPlan { try fixture.store.deletePlan() }
                model.checkIn.form = PainForm(severity: .mild, area: .hip, note: "severe pain at night")
                await model.runPain()
                #expect(model.checkIn.pain.asking == nil && model.checkIn.isStopped)
                model.setCheckInOpen(true)
                #expect(model.checkIn.isStopped, "before any answer")
                await model.runCheckIn(.none)
                let result = try #require(model.checkIn.result)
                #expect(result.halted && result.today.isEmpty && result.changes.isEmpty && !result.reasons.isEmpty)
                #expect(model.checkIn.isStopped)
                #expect(try TodayFixture.loader(fixture, checkIns).load().report.answer.kind == .halted)
                model.setCheckInOpen(true, topic: .pain)
                #expect(!model.checkIn.isStopped, "the form that ends it")
                model.checkIn.form = PainForm(severity: PainReport.Severity.none)
                await model.runPain()
                #expect(try !TodayFixture.loader(fixture, checkIns).load().report.checkIn.stopped)
            }
        }
    }

    @Test("The kept answer can change the plan later, from its card")
    func keptPain() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            model.checkIn.form = PainForm(severity: .severe, area: .knee)
            await model.runPain()
            model.setCheckInOpen(false)
            let before = try fixture.store.savedPlan()
            await model.applyKeptPain()
            #expect(model.adaptMessage == nil)
            #expect(try fixture.store.savedPlan() != before)
            #expect(try TodayFixture.loader(fixture, checkIns).load().report.checkIn.pain?.canApply == false)
        }
    }

    @Test("A plan that changed after the advice is not overwritten: new advice waits to be confirmed")
    func planChangedMeanwhile() async throws {
        try await Self.withFixture { fixture, _, model in
            model.checkIn.form = PainForm(severity: .severe, area: .knee)
            await model.runPain()
            let saved = try #require(try fixture.store.savedPlan())
            try fixture.store.savePlan(
                id: saved.planId, json: saved.planJson, state: nil, keepingPrevious: true)
            let now = try fixture.store.savedPlan()
            await model.applyPain()
            #expect(try fixture.store.savedPlan() == now)
            #expect(model.checkIn.pain.planChanged && !model.checkIn.pain.applied)
            await model.applyPain()
            #expect(model.checkIn.pain.applied)
        }
    }

    @Test("A warning sign in the note stops training and is asked about alone; a yes keeps the stop")
    func warningSignYes() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            model.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            await model.runPain()
            #expect(model.checkIn.pain.asking != nil)
            let loader = TodayFixture.loader(fixture, checkIns)
            let stopped = try loader.load().report
            #expect(stopped.answer.kind == .halted)
            await model.answerSign(had: true)
            #expect(model.checkIn.pain.asking == nil && model.checkIn.pain.advice?.level == .halt)
            let answered = try loader.load().report
            #expect(answered.checkIn.needsClearance)
        }
    }

    @Test("A no ends the stop, keeps the pain, and forgets the words")
    func warningSignNo() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            model.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            await model.runPain()
            await model.answerSign(had: false)
            #expect(model.checkIn.pain.asking == nil && model.checkIn.form.note.isEmpty)
            #expect(model.checkIn.pain.advice?.level != .halt && model.checkIn.pain.advice != nil)
            let checkIn = try TodayFixture.loader(fixture, checkIns).load().report.checkIn
            #expect(!checkIn.stopped && checkIn.painPhase != nil)
        }
    }

    @Test("Closing the sheet leaves the stop and forgets everything typed")
    func closed() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            model.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            await model.runPain()
            model.setCheckInOpen(false)
            #expect(model.checkIn == PlanCheckInState() && model.painReport == nil && model.painDraft == nil)
            await model.answerSign(had: false)
            let report = try TodayFixture.loader(fixture, checkIns).load().report
            #expect(report.checkIn.needsClearance)
        }
    }

    @Test("Pain can be reported without a plan")
    func withoutAPlan() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            try fixture.store.deletePlan()
            model.checkIn.form = PainForm(severity: .severe, area: .foot)
            await model.runPain()
            #expect(model.checkIn.pain.advice?.canApply == false)
            #expect(try TodayFixture.loader(fixture, checkIns).load().report.answer.session == nil)
        }
    }

    @Test("Nothing is asked for until the form is complete, and a mild answer needs no area to be none")
    func form() {
        var form = PainForm()
        #expect(form.report(since: "2026-12-10") == nil)
        form.severity = PainReport.Severity.none
        form.note = "left over"
        #expect(form.report(since: "2026-12-10")?.note == nil)
        form.severity = .mild
        #expect(form.report(since: "2026-12-10") == nil)
        form.area = .shin
        #expect(form.report(since: "2026-12-10")?.note == "left over")
        #expect(PainCheckInLoader.since(.week, clock: .pinned(at: PlanFixture.now, zone: .gmt)) == "2026-12-03")
    }

    @Test("Three answers are saved for today, on Today at once, and never make the day harder")
    func selfReport() async throws {
        try await Self.withFixture { fixture, checkIns, model in
            let loader = TodayFixture.loader(fixture, checkIns)
            let before = try loader.load()
            #expect(before.feel == nil)
            await model.saveFeel(energy: 5, soreness: 1, stress: 1)
            let fresh = try loader.load()
            #expect(fresh.feel?.energy == 5 && !model.checkIn.feelFailed)
            #expect(fresh.report.answer.session == before.report.answer.session)
            let stored = try #require(try fixture.store.selfReport(date: fixture.clock.today))
            #expect(stored.soreness == 1 && stored.recordedAt == fixture.clock.nowISO)
            await model.saveFeel(energy: 1, soreness: 5, stress: 5)
            #expect(try loader.load().feel?.energy == 1)
        }
    }

    // MARK: - VoiceOver

    /// The state with a cold's outcome, as a base for the changes below.
    private static func outcome() throws -> PlanCheckInState {
        let store = CheckInStore()
        let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)
        try store.answer(.aboveNeck, .real, clock: clock)
        var state = PlanCheckInState(open: true)
        state.result = StrideEngine.shared.checkInWithoutPlan(store.kept(.real).checkIn, today: clock.today)
        return state
    }

    @Test("VoiceOver goes to the card that takes the form's place, the question and the stop first")
    func focusFollowsTheAnswer() async throws {
        try await Self.withFixture { _, _, model in
            var before = model.checkIn
            model.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            #expect(model.checkIn.focus(after: before) == nil, "typing moves nothing")
            before = model.checkIn
            await model.runPain()
            #expect(model.checkIn.focus(after: before) == .sign)
            before = model.checkIn
            await model.answerSign(had: true)
            #expect(model.checkIn.focus(after: before) == .stop)
        }
        try await Self.withFixture { _, _, model in
            model.checkIn.form = PainForm(severity: .mild, area: .knee, note: "I fainted on Tuesday")
            await model.runPain()
            let before = model.checkIn
            await model.answerSign(had: false)
            #expect(model.checkIn.focus(after: before) == .advice)
        }
    }

    @Test("An illness answer moves VoiceOver each time, and another topic does not")
    func focusOnTheOutcome() throws {
        let done = try Self.outcome()
        var running = done
        running.running = true
        #expect(done.focus(after: running) == .outcome, "the same answer again")
        #expect(done.focus(after: PlanCheckInState(open: true)) == .outcome)
        var pain = done
        pain.topic = .pain
        #expect(pain.focus(after: done) == nil && done.focus(after: pain) == nil)
        var failed = running
        failed.result = nil
        failed.running = false
        failed.failed = true
        #expect(failed.focus(after: running) == nil && failed.news(after: running) == PlanAdaptText.checkInFailed)
    }

    @Test("What failed is said once, each time it happens")
    func newsOfFailures() {
        let quiet = PlanCheckInState(open: true)
        #expect(quiet.news(after: quiet) == nil)
        let changes: [(WritableKeyPath<PlanCheckInState, Bool>, String)] = [
            (\.pain.signFailed, CheckInText.signFailed), (\.pain.failed, PlanAdaptText.checkInFailed),
            (\.pain.planChanged, CheckInText.planChanged), (\.pain.applied, CheckInText.applied),
            (\.feelFailed, CheckInText.feelFailed),
        ]
        for (path, words) in changes {
            var next = quiet
            next[keyPath: path] = true
            #expect(next.news(after: quiet) == words)
            #expect(next.news(after: next) == nil && quiet.news(after: next) == nil)
        }
        var message = quiet
        message.message = CheckInText.notCounted
        #expect(message.news(after: quiet) == CheckInText.notCounted)
    }
}
