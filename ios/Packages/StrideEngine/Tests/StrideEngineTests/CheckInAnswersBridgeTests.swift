import Foundation
import StrideEngine
import Testing

/// Pain and illness as they are kept (IOS-114): check-in-answers.json, step by step, through the facade, and
/// plan-models.json's pain cases with the same plan and rows. Both are Kotlin-generated from core:shared's rules, which
/// Android's store uses, so a match here means an answer holds, ends and is deleted on iOS as on Android.
@Suite struct CheckInAnswersBridgeTests {
    /// The plan and the stored rows both files were built from.
    struct Fixture {
        let plan: TrainingPlan
        let stateJson: String
        let rows: PlanAdaptRows

        init() throws {
            let data = try Data(contentsOf: Golden.directory.appendingPathComponent("check-in-answers.json"))
            let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
            let fixture = try #require(root["fixture"] as? [String: Any])
            plan = try TrainingPlan(json: try Golden.text(try #require(fixture["plan"])))
            stateJson = try #require(fixture["stateJson"] as? String)
            rows = try JSONDecoder().decode(
                PlanAdaptRows.self, from: Data(try Golden.text(try #require(fixture["rows"])).utf8))
        }

        func request(_ today: String) -> PlanAdaptRequest {
            PlanAdaptRequest(stateJson: stateJson, rows: rows, today: today, now: "\(today)T12:00:00Z", zone: "UTC")
        }
    }

    /// One step of a case, as the runner or the clock takes it.
    struct Step: Decodable {
        let today: String
        let `do`: String
        let symptom: String?
        let report: PainReport?
        let minutesLater: Int64?
        /// What the app finds in its store, for a damaged one.
        let stored: String?
    }

    let engine = StrideEngine.shared

    private func symptom(_ step: Step) throws -> CheckInSymptom {
        let name = try #require(step.symptom)
        return try #require(CheckInSymptom(rawValue: name.uppercased()))
    }

    /// What is kept after `step`. The last illness answer is always given at 0.
    private func take(_ step: Step, _ kept: KeptCheckIns) throws -> KeptCheckIns {
        switch step.do {
        case "illness":
            return try engine.illnessAnswered(kept, symptom: try symptom(step), today: step.today, at: 0)
        case "pain":
            return try engine.painAnswered(kept, report: try #require(step.report), today: step.today, plans: []).kept
        case "take_back":
            let now = try #require(step.minutesLater) * 60
            let next = engine.takenBack(kept, now: now)
            #expect((engine.takeBackLeft(kept, now: now) == nil) == (next == kept))
            return next
        case "cleared":
            return try engine.clearedByClinician(kept, today: step.today)
        case "delete_illness":
            return try engine.illnessDeleted(kept, today: step.today, plans: []).kept
        case "delete_pain":
            return try engine.painDeleted(kept, plans: []).kept
        case "open":
            return try engine.oldCheckInDaysForgotten(kept, today: step.today)
        default:
            // A damaged file, as the app finds it: the engine writes back what it makes of it.
            let stored: String = try #require(step.stored)
            return try engine.oldCheckInDaysForgotten(KeptCheckIns(stored: stored), today: step.today)
        }
    }

    private func days(_ plan: TrainingPlan) -> [(date: String, sessions: [PlanSession])] {
        plan.weeks.flatMap(\.days).map { ($0.date ?? "", $0.sessions) }
    }

    /// The days `shown` draws otherwise than the saved plan.
    private func changed(_ saved: TrainingPlan, _ shown: TrainingPlan) -> [[String: Any]] {
        zip(days(saved), days(shown)).filter { $0.sessions != $1.sessions }.flatMap { _, now in
            now.sessions.map { s in
                [
                    "date": now.date, "type": s.type, "title": s.title,
                    "targetDurationSec": s.targetDurationSec ?? NSNull(), "rationale": s.rationale,
                ]
            }
        }
    }

    @Test func checkInAnswersGoldenMatches() throws {
        let fixture = try Fixture()
        let checked = try Golden.replay(
            "check-in-answers.json",
            [
                "checkIns": { c in
                    var kept = KeptCheckIns(stored: nil)
                    return try c.decode([Step].self, "steps").map { step -> [String: Any] in
                        kept = try take(step, kept)
                        let request = fixture.request(step.today)
                        let day = engine.checkInDay(kept, plan: fixture.plan, request: request, units: .metric)
                        return [
                            "kept": try kept.stored.map { try Golden.parse($0) } ?? NSNull(),
                            "summary": try Golden.tree(day.summary),
                            "withoutPlan": try Golden.tree(engine.checkInSummary(kept, today: step.today)),
                            "changed": changed(fixture.plan, try #require(day.plan)),
                        ]
                    }
                }
            ])
        #expect(checked > 30)
    }

    @Test func painCasesOfThePlanModelsMatch() throws {
        let fixture = try Fixture()
        let checked = try Golden.replay(
            "plan-models.json",
            [
                "pain": { c in
                    let name = try #require(c.string("severity"))
                    let report = PainReport(
                        area: .knee, severity: try #require(PainReport.Severity(rawValue: name)),
                        changesStride: try #require(c.input["changesStride"] as? Bool))
                    let request = fixture.request(try #require(c.string("today")))
                    let pain = try engine.painPlan(
                        fixture.plan, kept: KeptCheckIns(stored: nil), request: request, report: report, units: .metric)
                    #expect((pain.plan != nil) == pain.advice.canApply)
                    #expect((pain.stateJson != nil) == pain.advice.canApply)
                    return try Golden.tree(pain.advice)
                }
            ], only: ["pain"])
        #expect(checked == 4)
    }

    /// Once the eased plan is saved the answer is in it, and what every copy of a plan says of it goes when the answer does.
    @Test func aSavedPainPlanIsForgottenWithItsAnswer() throws {
        let fixture = try Fixture()
        let today = "2027-01-13"
        let report = PainReport(
            area: .knee, severity: .moderate, changesStride: false, since: nil, note: "worse on the stairs")
        let none = KeptCheckIns(stored: nil)
        let kept = try engine.painAnswered(none, report: report, today: today, plans: []).kept
        #expect(kept.stored?.contains("stairs") == false)

        let eased = try engine.painPlan(
            fixture.plan, kept: kept, request: fixture.request(today), report: report, units: .metric)
        let again = try #require(
            try engine.keptPainPlan(fixture.plan, kept: kept, request: fixture.request(today), units: .metric))
        #expect(again.advice == eased.advice && again.plan?.json == eased.plan?.json)
        let plan = try #require(eased.plan)
        let state: String = try #require(eased.stateJson)
        let saved = KeptPlan(plan: plan, stateJson: state)
        var request = fixture.request(today)
        request.stateJson = saved.stateJson
        #expect(engine.checkInDay(kept, plan: plan, request: request, units: .metric).summary.pain?.inPlan == true)
        #expect(try engine.keptPainPlan(plan, kept: kept, request: request, units: .metric) == nil)

        let undo = KeptPlan(plan: fixture.plan, stateJson: fixture.stateJson)
        let fine = PainReport(area: .knee, severity: .none, changesStride: false)
        for change in [
            try engine.painDeleted(kept, plans: [undo, saved]),
            try engine.painAnswered(kept, report: fine, today: "2027-01-14", plans: [undo, saved]),
        ] {
            #expect(change.plans.count == 2 && change.plans[0].plan.json == fixture.plan.json)
            let neutral = change.plans[1]
            #expect(plan.json.contains("Knee pain") && !neutral.plan.json.contains("Knee pain"))
            #expect(neutral.stateJson?.lowercased().contains("knee") == false)
            request.stateJson = neutral.stateJson
            let after = engine.checkInDay(change.kept, plan: neutral.plan, request: request, units: .metric).summary
            #expect(after.pain == nil && after.painPhase == .rest)
        }
        #expect(try engine.painDeleted(kept, plans: []).kept == none)
    }

    /// Without the file only the part of an answer that adds a hold counts.
    @Test func anUnsavedAnswerEasesNothing() throws {
        let today = "2027-01-13"
        func hurts(_ kept: KeptCheckIns, _ severity: PainReport.Severity, note: String? = nil) throws -> KeptCheckIns {
            let report = PainReport(area: .knee, severity: severity, changesStride: false, note: note)
            return try engine.painAnswered(kept, report: report, today: today, plans: []).kept
        }
        let none = KeptCheckIns(stored: nil)
        let severe = try hurts(none, .severe)
        #expect(try engine.checkInsWithUnsaved(none, next: severe, today: today) == severe)
        for milder in [PainReport.Severity.none, .mild] {
            #expect(try engine.checkInsWithUnsaved(severe, next: try hurts(severe, milder), today: today) == severe)
        }
        let sign = try engine.checkInsWithUnsaved(
            severe, next: try hurts(severe, .mild, note: "I fainted on Tuesday"), today: today)
        #expect(engine.checkInSummary(sign, today: today).needsClearance)
        #expect(engine.signQuestion(sign, note: "I fainted on Tuesday") != nil)
        let fine = try engine.illnessAnswered(.unreadable, symptom: .none, today: today, at: 0)
        #expect(try engine.checkInsWithUnsaved(.unreadable, next: fine, today: today).stored != fine.stored)
    }

    /// A failure never shows the saved plan, and never says what the runner answered.
    @Test func whatCannotBeWorkedOutIsAStop() throws {
        let fixture = try Fixture()
        let today = "2027-01-13"
        let none = KeptCheckIns(stored: nil)
        var request = fixture.request(today)
        #expect(!engine.checkInDay(none, plan: fixture.plan, request: request, units: .metric).summary.stopped)
        request.stateJson = "{"
        let day = engine.checkInDay(none, plan: fixture.plan, request: request, units: .metric)
        #expect(day.summary.stopped && day.summary.phase == .stopped && day.summary.advice == nil)
        #expect(day.summary.planUnreadable && !day.summary.unreadable && !day.summary.painUnreadable)
        #expect(!day.summary.needsClearance && day.summary.deleting == nil)

        // Fine again after a head cold: only the days of it are kept.
        let cold = try engine.illnessAnswered(none, symptom: .aboveNeck, today: "2027-01-12", at: 0)
        let fine = try engine.illnessAnswered(cold, symptom: .none, today: today, at: 0)
        let well = engine.checkInDay(fine, plan: fixture.plan, request: request, units: .metric).summary
        #expect(well.stopped && well.planUnreadable && !well.unreadable && !well.needsClearance)
        #expect(well.deleting != nil)

        let heart = try engine.illnessAnswered(none, symptom: .cardiac, today: today, at: 0)
        let stop = engine.checkInDay(heart, plan: fixture.plan, request: request, units: .metric).summary
        #expect(stop.stopped && stop.planUnreadable && !stop.unreadable && stop.needsClearance)
        #expect(stop.symptom == .cardiac && stop.deleting == nil)
        let ahead = days(try #require(day.plan)).filter { $0.date > today }.flatMap(\.sessions)
        #expect(!ahead.isEmpty && ahead.allSatisfy { $0.type == "rest" || $0.type == "race" })

        #expect(engine.checkInSummary(.unreadable, today: today).stopped)
        #expect(KeptCheckIns(checkIn: "broken").checkIn == KeptCheckIns.unreadable.checkIn)
        #expect(KeptCheckIns(checkIn: nil) == none)

        let damaged = #"{"symptom":"cardiac"}"#
        let calls: [() throws -> Void] = [
            { _ = try engine.checkInHold(answerJSON: damaged, today: today, cleared: false) },
            { _ = try engine.planInHold(fixture.plan, holdJSON: damaged, today: today, ran: []) },
        ]
        var named = fixture.request(today)
        named.stateJson = #"{"adaptation":"Knee pain check-in"}"#
        let state = #expect(throws: EngineError.self) { try engine.adaptPlan(fixture.plan, request: named) }
        #expect(state?.message == "the plan's state could not be read")
        let plan = #expect(throws: EngineError.self) { try TrainingPlan(json: #"{"weeks":"Knee pain check-in"}"#) }
        #expect(plan?.message == "the plan could not be read")
        for call in calls {
            let error = #expect(throws: EngineError.self) { try call() }
            #expect(error?.message == "the check-in could not be worked out")
        }
    }
}
