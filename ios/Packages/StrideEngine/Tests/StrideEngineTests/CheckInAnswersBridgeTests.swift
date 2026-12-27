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
        let kept: KeptCheckIns?
    }

    let engine = StrideEngine.shared

    private func symptom(_ step: Step) throws -> CheckInSymptom {
        try #require(CheckInSymptom(rawValue: try #require(step.symptom).uppercased()))
    }

    /// What is kept after `step`; `before` is what the last illness answer replaced.
    private func take(_ step: Step, _ kept: KeptCheckIns, before: inout KeptCheckIns?) throws -> KeptCheckIns {
        switch step.do {
        case "illness":
            let next = try engine.illnessAnswered(kept, symptom: try symptom(step), today: step.today)
            if next != kept { before = kept }
            return next
        case "pain":
            return try engine.painAnswered(kept, report: try #require(step.report), today: step.today)
        case "take_back":
            let now = try #require(step.minutesLater) * 60
            guard let last = before, engine.canTakeBackCheckIn(answered: 0, now: now) else { return kept }
            return KeptCheckIns(
                checkIn: last.checkIn, sickDays: last.sickDays, pain: kept.pain, painDays: kept.painDays)
        case "cleared":
            return try engine.clearedByClinician(kept, today: step.today)
        case "delete_illness":
            return try engine.illnessDeleted(kept, today: step.today)
        case "delete_pain":
            return try engine.painDeleted(kept)
        case "open":
            return try engine.oldCheckInDaysForgotten(kept, today: step.today)
        default:
            // A damaged file, as the app finds it.
            return try engine.oldCheckInDaysForgotten(try #require(step.kept), today: step.today)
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
                    var kept = KeptCheckIns()
                    var before: KeptCheckIns?
                    return try c.decode([Step].self, "steps").map { step -> [String: Any] in
                        kept = try take(step, kept, before: &before)
                        let request = fixture.request(step.today)
                        let shown = try engine.shownPlan(fixture.plan, kept: kept, request: request)
                        return [
                            "kept": try Golden.tree(kept),
                            "summary": try Golden.tree(
                                try engine.checkInSummary(kept, plan: fixture.plan, request: request)),
                            "withoutPlan": try Golden.tree(try engine.checkInSummary(kept, today: step.today)),
                            "changed": changed(fixture.plan, shown),
                        ]
                    }
                }
            ])
        #expect(checked > 20)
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
                    let pain = try engine.painPlan(fixture.plan, request: request, report: report, units: .metric)
                    #expect((pain.plan != nil) == pain.advice.canApply)
                    #expect((pain.stateJson != nil) == pain.advice.canApply)
                    return try Golden.tree(pain.advice)
                }
            ], only: ["pain"])
        #expect(checked == 4)
    }

    /// Once the eased plan is saved the answer is in it, and what the plan says of it goes when the answer does.
    @Test func aSavedPainPlanIsForgottenWithItsAnswer() throws {
        let fixture = try Fixture()
        let today = "2027-01-13"
        let report = PainReport(
            area: .knee, severity: .moderate, changesStride: false, since: nil, note: "worse on the stairs")
        let kept = try engine.painAnswered(KeptCheckIns(), report: report, today: today)
        #expect(kept.pain?.contains("stairs") == false)

        let eased = try engine.painPlan(fixture.plan, request: fixture.request(today), report: report, units: .metric)
        let plan = try #require(eased.plan)
        let state = try #require(eased.stateJson)
        var request = fixture.request(today)
        request.stateJson = state
        #expect(try engine.checkInSummary(kept, plan: plan, request: request).pain?.inPlan == true)

        let deleted = try engine.painDeleted(kept)
        #expect(deleted == KeptCheckIns())
        #expect(try engine.checkInSummary(deleted, plan: plan, request: request).deleting != nil)
        let neutral = engine.painForgotten(plan)
        request.stateJson = try engine.painForgotten(stateJson: state)
        let after = try engine.checkInSummary(deleted, plan: neutral, request: request)
        #expect(after.deleting == nil && after.pain == nil && after.painPhase == .rest)
        #expect(plan.json.contains("Knee pain") && !neutral.json.contains("Knee pain"))
        #expect(request.stateJson?.lowercased().contains("knee") == false)
    }
}
