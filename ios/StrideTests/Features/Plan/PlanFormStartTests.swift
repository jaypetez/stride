import StrideEngine
import Testing

@testable import Stride

/// The plan form opens with the runner's own race (IOS-135), as Android's `PlanBuilderViewModel.prefill`.
@Suite("Plan form: how it opens")
struct PlanFormStartTests {
    /// Thursday 10 December 2026: the earliest race is on the 20th, the form's own day is 4 March.
    private static func defaults() throws -> PlanFormDefaults {
        try StrideEngine.shared.planFormDefaults(today: PlanFixture.today)
    }

    /// A half marathon on `date`.
    private static func half(on date: String) throws -> ProfileRaceGoal {
        let race = try #require(StrideEngine.shared.profileRaceDistances.first { $0.key == "half" })
        return ProfileRaceGoal(distanceM: race.metres, date: date)
    }

    private static func form(_ goal: ProfileRaceGoal?) throws -> PlanFormState {
        var profile = RunnerProfile()
        profile.raceGoal = goal
        var form = PlanFormState(raceDate: "", buildWeeks: 0)
        form.start(with: try defaults(), profile: profile, engine: .shared)
        return form
    }

    @Test("Without a goal race: the engine's defaults")
    func withoutGoal() throws {
        let weeks = try Self.defaults().defaultBuildWeeks
        #expect(try Self.form(nil) == PlanFormState(raceDate: "2027-03-04", buildWeeks: weeks))
    }

    @Test("A goal race fills in its distance and its day")
    func goalRace() throws {
        let form = try Self.form(Self.half(on: "2027-04-11"))
        #expect(form.distance == .half && form.raceDate == "2027-04-11")
        #expect(form.goalTime.isEmpty)
    }

    @Test("A race too soon for a plan keeps the default day")
    func tooSoon() throws {
        let form = try Self.form(Self.half(on: "2026-12-19"))
        #expect(form.distance == .half && form.raceDate == "2027-03-04")
        let first = try Self.form(Self.half(on: "2026-12-20"))
        #expect(first.raceDate == "2026-12-20")
    }
}
