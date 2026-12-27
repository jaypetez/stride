import Foundation
import StrideEngine
import Testing

/// The kept check-in (#1134, #1135) through the facade: the rules are core:shared's `KeptCheckIn`, tested there; these
/// check that the answers cross the bridge, and replay check-in-hold.json, the rules' golden, through it.
@Suite struct CheckInBridgeTests {
    let engine = StrideEngine.shared
    let today = "2026-12-10"

    @Test func checkInHoldGoldenMatches() throws {
        func parsed(_ json: String?) throws -> Any { try json.map(Golden.parse) ?? NSNull() }
        let checked = try Golden.replay(
            "check-in-hold.json",
            [
                "checkInHold": { c in
                    let cleared = try #require(c.input["cleared"] as? Bool)
                    let today = try #require(c.string("today"))
                    return try parsed(engine.checkInHold(answerJSON: c.json("answer"), today: today, cleared: cleared))
                },
                "recordCheckIn": { c in
                    let previous = c.input["previous"] is NSNull ? nil : try c.json("previous")
                    let name = try #require(c.string("symptom"))
                    let symptom = try #require(CheckInSymptom(rawValue: name.uppercased()))
                    let today = try #require(c.string("today"))
                    return try parsed(engine.checkInAnswered(previous, symptom: symptom, today: today))
                },
                "suggestionInHold": { c in
                    try parsed(engine.suggestionInHold(nextJSON: c.json("next"), holdJSON: c.json("hold")))
                },
                "planInHold": { c in
                    let plan = try TrainingPlan(json: try c.json("plan"))
                    let ran = try #require(c.input["ran"] as? [String])
                    let today = try #require(c.string("today"))
                    return try Golden.parse(
                        engine.planInHold(plan, holdJSON: c.json("hold"), today: today, ran: ran).json)
                },
            ])
        #expect(checked > 200)
    }

    @Test func aCardiacAnswerStopsUntilCleared() throws {
        let kept = try engine.checkInAnswered(nil, symptom: .cardiac, today: today)
        let state = engine.checkInState(kept, today: "2027-06-01")
        #expect(state.symptom == .cardiac && state.phase == .stopped && state.stopped)
        #expect(state.since == today && state.until == nil && state.restUntil == nil)
        #expect(state.needsClearance && !state.canDelete && !state.unreadable)
        #expect(try engine.checkInAnswered(kept, symptom: .none, today: "2027-06-01") == kept)
        #expect(engine.checkInWithoutPlan(kept, today: today).halted)
    }

    @Test func aFeverRestsThenEases() throws {
        let kept = try engine.checkInAnswered(nil, symptom: .systemic, today: today)
        let rest = engine.checkInState(kept, today: today)
        #expect(rest.symptom == .systemic && rest.phase == .rest && rest.canDelete)
        #expect(rest.restUntil == "2026-12-11" && rest.easyMaxMin > 0)
        let until = try #require(rest.until)
        #expect(engine.checkInState(kept, today: until).phase == .easy)
        #expect(engine.checkInState(kept, today: "2027-01-10").phase == nil)
    }

    @Test func noAnswerAndABrokenOne() throws {
        #expect(engine.checkInState(nil, today: today).phase == nil)
        #expect(try engine.checkInAnswered(nil, symptom: .none, today: today) == nil)
        let broken = engine.checkInState("", today: today)
        #expect(broken.unreadable && broken.stopped && broken.symptom == nil)
        #expect(engine.canTakeBackCheckIn(answered: 1_000, now: 1_599))
        #expect(!engine.canTakeBackCheckIn(answered: 1_000, now: 1_600))
    }
}
