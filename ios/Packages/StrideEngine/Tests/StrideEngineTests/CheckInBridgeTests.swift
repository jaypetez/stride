import StrideEngine
import Testing

/// The kept check-in (#1134, #1135) through the facade: the rules are core:shared's `KeptCheckIn`, tested there; these
/// check that the answers cross the bridge.
@Suite struct CheckInBridgeTests {
    let engine = StrideEngine.shared
    let today = "2026-12-10"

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
