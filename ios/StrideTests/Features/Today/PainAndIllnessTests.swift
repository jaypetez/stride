import StrideEngine
import Testing

@testable import Stride

/// An illness answer given while a pain answer still counts (#1236).
extension PainCheckInTests {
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
}
