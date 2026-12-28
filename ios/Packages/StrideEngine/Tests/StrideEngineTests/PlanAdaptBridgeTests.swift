import Foundation
import StrideEngine
import Testing

/// The adaptive plan (IOS-047): plan-adapt.json, every case, through the facade. The file is Kotlin-generated from
/// core:shared's `PlanAdapt`, the loop Android's `PlanAdaptation` runs, so a match here means iOS adapts the plan,
/// re-plans, checks in and undoes as Android does.
@Suite struct PlanAdaptBridgeTests {
    let engine = StrideEngine.shared

    private func plan(_ c: GoldenCase) throws -> TrainingPlan {
        try TrainingPlan(json: try c.json("plan"))
    }

    private func request(_ c: GoldenCase) throws -> PlanAdaptRequest {
        try c.decode(PlanAdaptRequest.self, "request")
    }

    private func tree(_ value: (some Encodable)?) throws -> Any {
        guard let value else { return NSNull() }
        return try Golden.tree(value)
    }

    @Test func planAdaptGoldenMatches() throws {
        try Golden.replay(
            "plan-adapt.json",
            [
                "decide": { c in
                    let d = try engine.adaptPlan(try plan(c), request: try request(c))
                    return [
                        "plan": try d.plan.map { try Golden.parse($0.json) } ?? NSNull(),
                        "state": try Golden.parse(d.stateJson), "logChanged": d.logChanged,
                        "applied": try tree(d.applied), "pending": d.pending, "halted": d.halted,
                    ] as [String: Any]
                },
                "replanNow": { c in
                    let reason = c.string("reason")
                    switch try engine.replanNow(try plan(c), request: try request(c), reason: reason) {
                    case .replanned(let next, let state, let change):
                        return [
                            "outcome": "replanned", "plan": try Golden.parse(next.json),
                            "state": try Golden.parse(state), "change": try Golden.tree(change),
                        ] as [String: Any]
                    case .refused(let code):
                        return ["outcome": "refused", "code": code?.rawValue ?? NSNull()] as [String: Any]
                    case .legacy:
                        return ["outcome": "legacy"]
                    case .paused:
                        return ["outcome": "paused"]
                    }
                },
                "checkIn": { c in
                    let name = try #require(c.string("symptom"))
                    let symptom = try #require(CheckInSymptom(rawValue: name))
                    return try Golden.tree(try engine.checkIn(try plan(c), request: try request(c), symptom: symptom))
                },
                "undo": { c in
                    let previous = try TrainingPlan(json: try c.json("previous"))
                    let (plan, request) = (try plan(c), try request(c))
                    let progress = try engine.planProgress(
                        planId: plan.id,
                        rows: ProgressRows(entries: request.rows.entries, overrides: request.rows.overrides))
                    let offered = engine.mayUndo(
                        plan, state: request.stateJson, previous: previous, progress: progress)
                    let undo = try engine.undo(
                        plan, request: request, previous: previous,
                        previousState: c.string("previousState"))
                    switch undo {
                    case .stays(let reasons):
                        return ["plan": NSNull(), "reasons": reasons, "offered": offered] as [String: Any]
                    case .restored(let plan, let state, let reasons, let daysHeld):
                        return [
                            "plan": try Golden.parse(plan.json), "state": try Golden.parse(state), "reasons": reasons,
                            "daysHeld": daysHeld, "offered": offered,
                        ] as [String: Any]
                    }
                },
            ])
    }

    @Test func bannerReadsTheStoredLog() throws {
        let state = """
            {"adaptation":{"checkedOn":"2027-01-13",\
            "lastChange":{"key":"manual:2027-01-13:2","kind":"manual","date":"2027-01-13",\
            "revision":2,"reasons":["Back from a cold"]},"pending":["Tomorrow: wait"]}}
            """
        let banner = try engine.adaptBanner(stateJson: state)
        #expect(banner.lastChange?.kind == .manual)
        #expect(banner.lastChange?.revision == 2)
        #expect(banner.lastChange?.reasons == ["Back from a cold"])
        #expect(banner.pending == ["Tomorrow: wait"])
        #expect(banner.checkedOn == "2027-01-13")
        let empty = try engine.adaptBanner(stateJson: nil)
        #expect(empty.lastChange == nil)
        #expect(empty.pending.isEmpty)
    }
}
