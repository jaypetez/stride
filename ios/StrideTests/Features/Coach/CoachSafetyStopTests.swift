import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The coach while a check-in stops training: nothing is sent or shown for any subject, whenever the answer is given
/// (Android `CoachViewModel.safetyStop`).
@MainActor
@Suite("Coach safety stop", .appCheckInsStayEmpty)
struct CoachSafetyStopTests {
    private static let metric = CoachMetric(id: .form, range: .fourWeeks)

    /// The coach turned on and allowed to send, with facts for every subject.
    private static func bed(llm: (any CoachLLM)? = nil) throws -> CoachTestbed {
        let facts = try CoachFixtures.trendFacts()
        let all = Dictionary(uniqueKeysWithValues: CoachSubject.allCases.map { ($0, facts) })
        let bed = CoachTestbed(facts: all, metric: metric, llm: llm)
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        return bed
    }

    private static func expectOnlyTheMessage(_ bed: CoachTestbed, _ what: Comment) {
        #expect(bed.model.safetyStop == StopSwitch.warning, what)
        #expect(bed.model.facts == nil, what)
        #expect(!bed.model.noData, what)
        #expect(bed.model.answer == nil, what)
        #expect(bed.model.message == nil, what)
        #expect(!bed.model.asking, what)
        #expect(!bed.model.showsConsent, what)
    }

    @Test("No subject has facts, and asking sends nothing", arguments: CoachSubject.allCases)
    func noSubject(_ subject: CoachSubject) async throws {
        let bed = try Self.bed()
        bed.stop.set(StopSwitch.warning)
        await bed.model.load(activityId: 42, metric: Self.metric)
        await bed.model.choose(subject)
        Self.expectOnlyTheMessage(bed, "\(subject)")
        bed.model.ask()
        #expect(bed.model.pending == nil)
        #expect(bed.messages.isEmpty)

        // Once a clinician has cleared the runner the coach is back.
        bed.stop.set(nil)
        await bed.model.load(activityId: 42, metric: Self.metric)
        #expect(bed.model.safetyStop == nil)
        #expect(bed.model.facts != nil)
    }

    @Test("A stop answered after the facts were read stops the request, before and after the consent screen")
    func stopBeforeSending() async throws {
        let bed = try Self.bed()
        await bed.model.load(activityId: nil)
        #expect(bed.model.facts != nil)
        bed.stop.set(StopSwitch.warning)
        bed.model.ask()
        Self.expectOnlyTheMessage(bed, "asked")

        bed.stop.set(nil)
        bed.preferences.hasAIConsent = false
        await bed.model.load(activityId: nil)
        bed.model.ask()
        #expect(bed.model.showsConsent)
        bed.stop.set(StopSwitch.warning)
        bed.model.allowAI()
        Self.expectOnlyTheMessage(bed, "allowed")
        #expect(bed.model.pending == nil)
        #expect(bed.messages.isEmpty)
    }

    /// What `reloadsOnDataChange` does for a check-in answered in another window.
    @Test("Loading the same page again after a stop leaves no fact or advice")
    func stopThenReload() async throws {
        let bed = try Self.bed()
        await bed.model.load(activityId: 42, metric: Self.metric)
        #expect(bed.model.facts != nil)
        bed.stop.set(StopSwitch.warning)
        await bed.model.load(activityId: 42, metric: Self.metric)
        Self.expectOnlyTheMessage(bed, "loaded again")
    }

    @Test("A stop answered while a request is in flight drops its answer")
    func stopInFlight() async throws {
        let llm = HeldLLM()
        let bed = try Self.bed(llm: llm)
        await bed.model.load(activityId: nil)
        bed.model.ask()
        let pending = bed.model.pending
        while llm.calls == 0 { await Task.yield() }
        bed.stop.set(StopSwitch.warning)
        llm.release()
        await pending?.value
        Self.expectOnlyTheMessage(bed, "in flight")
    }

    @Test("The kept answer decides: a warning sign and an unreadable answer stop, a fever does not")
    func keptAnswer() throws {
        let directory = FileManager.default.temporaryDirectory
            .appending(component: "coach-stop-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: directory) }
        let holder = try StoreHolder(mode: .real, directory: directory)
        let clock = FitnessFixture.clock
        let checkIns = CheckInStore()
        let source = StoreCoachFactsSource(holder: holder, clock: clock, checkIns: checkIns)
        #expect(source.safetyStop() == nil)
        try checkIns.answer(.systemic, .real, clock: clock)
        #expect(source.safetyStop() == nil)
        try checkIns.answer(.cardiac, .real, clock: clock)
        let stop = try #require(source.safetyStop())
        #expect(!stop.unreadable)
        #expect(stop.messages.contains { $0.contains("clinician") })
        try checkIns.clinicianCleared(.real, clock: clock)
        #expect(source.safetyStop() == nil)

        // Pain holds training without stopping the coach; a warning sign in its note does stop it.
        var report = PainReport(area: .knee, severity: .severe, changesStride: false, since: clock.today)
        try checkIns.answer(report, in: holder.current, clock: clock)
        #expect(source.safetyStop() == nil)
        report.note = "chest pain on the stairs"
        try checkIns.answer(report, in: holder.current, clock: clock)
        #expect(source.safetyStop()?.unreadable == false)
        #expect(source.safetyStop()?.messages.contains { $0.contains("stairs") } == false)
        try checkIns.clinicianCleared(.real, clock: clock)
        try checkIns.deletePain(in: holder.current, clock: clock)
        #expect(source.safetyStop() == nil)

        let lost = directory.appending(component: "lost", directoryHint: .isDirectory)
        try StoreFiles.prepareDirectory(lost)
        try Data("not json".utf8).write(to: lost.appending(component: CheckInStore.fileName))
        let unreadable = StoreCoachFactsSource(holder: holder, clock: clock, checkIns: CheckInStore(directory: lost))
        #expect(
            unreadable.safetyStop()
                == CoachSafetyStop(messages: [PlanAdaptText.holdUnreadable], unreadable: true))
    }
}
