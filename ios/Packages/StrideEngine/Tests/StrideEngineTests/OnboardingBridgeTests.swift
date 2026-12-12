import Foundation
import StrideEngine
import Testing

/// Onboarding through the facade (IOS-040): `profile-rules.json` (the profile form's rules, Android's form) and the
/// PAR-Q and disclaimer cases of `safety.json`.
@Suite struct OnboardingBridgeTests {
    let engine = StrideEngine.shared

    private struct CheckOutput: Encodable {
        let errors: [ProfileError]
        let profile: String?
    }

    @Test func profileRulesGoldenMatches() throws {
        try Golden.replay(
            "profile-rules.json",
            [
                "ProfileRules.check": { c in
                    let entry = try c.decode(ProfileEntry.self, "entry")
                    let check = try engine.checkProfile(
                        entry, today: try #require(c.string("today")), base: c.string("base"))
                    return try Golden.tree(CheckOutput(errors: check.errors, profile: check.profileJSON))
                },
                "ProfileRules.digits": { c in
                    let name = try #require(c.string("field"))
                    let field = try #require(ProfileField(rawValue: name))
                    return engine.profileDigits(try #require(c.string("text")), field: field)
                },
                "ProfileRaceDistance": { _ in try Golden.tree(engine.profileRaceDistances) },
            ])
    }

    @Test func parqAndDisclaimerGoldenMatches() throws {
        try Golden.replay(
            "safety.json",
            [
                "PARQ_QUESTIONS": { _ in engine.parqQuestions },
                "DISCLAIMER": { _ in engine.healthDisclaimer },
                "screenReadiness": { c in
                    try Golden.tree(engine.screenReadiness(try c.decode([Bool].self, "answers")))
                },
            ],
            only: ["PARQ_QUESTIONS", "DISCLAIMER", "screenReadiness"])
    }

    @Test func storedProfileReadsBackIntoTheForm() throws {
        var entry = ProfileEntry()
        entry.name = "Ada"
        entry.birthYear = "1990"
        entry.sex = .female
        entry.maxHr = "190"
        entry.raceDistance = "10k"
        entry.raceDate = "2027-03-01"
        let check = try engine.checkProfile(entry, today: "2026-12-10")
        let stored = try #require(check.profileJSON)
        #expect(try engine.profileEntry(stored: stored) == entry)
        #expect(check.error(for: .name) == nil)
    }

    @Test func errorsCarryTheirBounds() throws {
        var entry = ProfileEntry()
        entry.birthYear = "2020"
        entry.restingHr = "5"
        let check = try engine.checkProfile(entry, today: "2026-12-10")
        #expect(!check.isValid)
        #expect(check.profileJSON == nil)
        #expect(check.error(for: .name) == ProfileError(field: .name, problem: .nameEmpty))
        #expect(
            check.error(for: .birthYear)
                == ProfileError(field: .birthYear, problem: .birthYearRange, min: 1926, max: 2013))
        #expect(
            check.error(for: .restingHr) == ProfileError(field: .restingHr, problem: .bpmRange, min: 30, max: 110))
    }

    @Test func aBrokenStoredProfileThrows() {
        #expect(throws: EngineError.self) { try engine.profileEntry(stored: "not json") }
    }
}
