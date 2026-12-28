import Foundation
import StrideEngine
import Testing

/// The "Change your plan" form (IOS-126) through the facade, against the file core:shared writes.
@Suite struct PlanEditFormBridgeTests {
    let engine = StrideEngine.shared

    private func plans() throws -> [String: TrainingPlan] {
        let data = try Data(contentsOf: Golden.directory.appendingPathComponent("plan-edit-form.json"))
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let fixture = try #require(root["fixture"] as? [String: Any])
        return try fixture.mapValues { try TrainingPlan(json: try Golden.text($0)) }
    }

    @Test func planEditFormGoldenMatches() throws {
        let plans = try plans()
        func plan(_ c: GoldenCase) throws -> TrainingPlan {
            let name = try #require(c.string("plan"))
            return try #require(plans[name])
        }
        func form(_ c: GoldenCase) throws -> PlanEditForm { try c.decode(PlanEditForm.self, "form") }
        func text(_ c: GoldenCase, _ key: String) throws -> String { try #require(c.string(key)) }
        func units(_ c: GoldenCase) throws -> Units {
            try #require(c.input["imperial"] as? Bool) ? .imperial : .metric
        }
        let checked = try Golden.replay(
            "plan-edit-form.json",
            [
                "empty": { c in try Golden.tree(try engine.planEditForm(today: try text(c, "today"))) },
                "tidy": { c in try Golden.tree(try engine.planEditTidied(try form(c))) },
                "startingOn": { c in
                    try Golden.tree(try engine.planEditForm(try form(c), startingOn: try text(c, "date")))
                },
                "page": { c in
                    try Golden.tree(
                        try engine.planEditPage(
                            try plan(c), form: try form(c), today: try text(c, "today"), units: try units(c)))
                },
                "ask": { c in
                    let part = try #require(PlanEditPart(rawValue: try text(c, "part")))
                    return try Golden.tree(
                        try engine.planEditAsk(part, form: try form(c), plan: try plan(c), units: try units(c)))
                },
                "moveRequest": { c in
                    try Golden.tree(
                        try engine.planMove(try plan(c), from: try text(c, "from"), to: try text(c, "to")))
                },
                "movedNote": { c in
                    let request = try c.decode(PlanEditRequest.self, "request")
                    let canApply = try #require(c.input["canApply"] as? Bool)
                    let hasMoved = try #require(c.input["hasMoved"] as? Bool)
                    let note = try engine.movedNote(request, canApply: canApply, hasMoved: hasMoved)
                    return note.map { $0.rawValue as Any } ?? NSNull()
                },
            ])
        #expect(checked == 30)
    }
}
