import Foundation
import StrideEngine
import Testing

/// replan.json, every case of the functions the app uses, through the facade (IOS-014). The scenario cases build their lived plan with the engine's
/// own golden fixtures (see EngineFixtures.swift); the re-plan itself is the facade's.
@Suite struct ReplanBridgeTests {
    let engine = StrideEngine.shared

    @Test func replanGoldenMatches() throws {
        try Golden.replay(
            "replan.json",
            [
                "replan": { c in try scenario(c) },
                "replanWeekStart": { c in
                    try engine.replanWeekStart(
                        plan: TrainingPlan(json: c.json("plan")), asOf: try #require(c.string("asOf")))
                },
                "replanEntryOptions": { c in
                    try Golden.tree(try engine.replanEntryOptions(pastWeeks: PlanWeek.list(json: c.json("pastWeeks"))))
                },
                "replanProgress": { c in
                    let progress =
                        c.input["progress"] is NSNull || c.input["progress"] == nil
                        ? nil : try PlanProgress(json: c.json("progress"))
                    let regenerated = try c.decode([String].self, "regenerated")
                    let out = try engine.replanProgress(
                        plan: TrainingPlan(json: c.json("plan")), progress: progress, regenerated: regenerated)
                    return try out.map { try Golden.tree($0) } ?? NSNull()
                },
                "planDayDate": { c in
                    let week = try #require(try PlanWeek.list(json: "[\(c.json("week"))]").first)
                    return try engine.planDayDate(
                        plan: TrainingPlan(json: c.json("plan")), week: week, day: PlanDay(json: c.json("day")))
                },
                // `metresRunByDay` is the engine's own step inside `replan`; the facade does not offer it.
            ], only: ["replan", "replanWeekStart", "replanEntryOptions", "replanProgress", "planDayDate"])
    }

    /// Runs a scenario and projects the result as scripts/science-golden.mts (replanPlanView / violationRow) does.
    private func scenario(_ c: GoldenCase) throws -> Any {
        let fixture = try EngineFixtures.replanScenario(c.json("scenario"))
        let plan = try TrainingPlan(json: fixture.plan)
        let progress = try PlanProgress(json: fixture.progress)
        let options = try JSONDecoder().decode(ReplanOptions.self, from: Data(fixture.options.utf8))
        do {
            let r = try engine.replan(plan: plan, progress: progress, options: options)
            return [
                "plan": planView(r.plan),
                "progress": r.progress.map { p in p.entries.map { "\($0.key) \($0.status.rawValue)" } } ?? NSNull(),
                "validation": [
                    "valid": r.validation.valid,
                    "repaired": r.validation.repaired,
                    "violations": r.validation.violations.map(violationRow),
                ] as [String: Any],
                "inputs": [
                    "vdot": r.inputs.vdot,
                    "vdotSource": r.inputs.vdotSource,
                    "recentWeeklyKm": r.inputs.recentWeeklyKm,
                    "measuredWeeklyKm": r.inputs.measuredWeeklyKm,
                    "recentRuns": r.inputs.recentRunCount,
                ] as [String: Any],
                "replannedFrom": r.replannedFrom,
                "fromWeek": r.fromWeek,
                "savedPlanEased": r.savedPlanEased,
                "extraLongRuns": r.extraLongRuns.map(longRunsView) ?? NSNull(),
                "keptDays": r.keptDays,
                "regeneratedDays": r.regeneratedDays,
                "repairs": r.repairs.map { "\($0.rule)@\($0.weekNumber.map(String.init) ?? "-")" },
            ] as [String: Any]
        } catch let error as ReplanError {
            return ["error": error.code.rawValue, "violations": error.violations.map(violationRow)] as [String: Any]
        }
    }

    private func violationRow(_ v: GuardrailViolation) -> String {
        "\(v.severity) \(v.rule)@\(v.weekNumber.map(String.init) ?? "-"): \(v.message)"
    }

    private func longRunsView(_ r: ExtraLongRuns) -> Any {
        ["on": r.on, "refusal": r.refusal ?? NSNull(), "reason": r.reason ?? NSNull()] as [String: Any]
    }

    private func planView(_ p: TrainingPlan) -> [String: Any] {
        func value(_ x: Any?) -> Any { x ?? NSNull() }
        return [
            "revision": value(p.revision),
            "replannedFrom": value(p.replannedFrom),
            "replanReason": value(p.replanReason),
            "methodology": value(p.methodology),
            "kind": value(p.kind?.rawValue),
            "startDate": p.startDate,
            "endDate": value(p.endDate),
            "summary": value(p.summary),
            "weeks": p.weeks.map { w -> [String: Any] in
                [
                    "weekNumber": w.weekNumber,
                    "phase": w.phase,
                    "danielsPhase": value(w.danielsPhase),
                    "targetDistanceKm": value(w.targetDistanceKm),
                    "targetTss": value(w.targetTss),
                    "extraLongRun": value(w.extraLongRun),
                    "sessions": w.days.flatMap { d in
                        d.sessions.map { s -> [Any] in
                            [
                                d.day, s.type, value(s.libraryId), value(s.targetDistanceM), value(s.targetDurationSec),
                                value(s.targetTss),
                            ]
                        }
                    },
                ]
            },
        ]
    }
}
