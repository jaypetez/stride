import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// Onboarding's model (IOS-040), as Android's `OnboardingViewModelTest`: the five steps with back navigation, the
/// profile check from the engine, the PAR-Q flag and disclaimer gates, and what finishing saves.
@MainActor
@Suite("Onboarding model")
struct OnboardingModelTests {
    /// The day every test runs on.
    static let today = "2026-12-10"

    /// Counts the calls to the demo switch.
    final class DemoCalls: Sendable {
        private let count = Mutex(0)

        func record() {
            count.withLock { $0 += 1 }
        }

        var value: Int { count.withLock { $0 } }
    }

    /// A model on a pinned clock and its own preferences, with a demo switch that records each call.
    @MainActor
    final class Harness {
        let suiteName: String
        let defaults: UserDefaults
        let store: OnboardingStore
        let demoCalls: DemoCalls
        let model: OnboardingModel

        init(demoFails: Bool = false) throws {
            let name = "OnboardingModelTests-\(UUID().uuidString)"
            suiteName = name
            let suite = try #require(UserDefaults(suiteName: name))
            defaults = suite
            let saved = OnboardingStore(defaults: suite)
            store = saved
            let instant = try #require(ISO8601DateFormatter().date(from: "\(OnboardingModelTests.today)T12:00:00Z"))
            let calls = DemoCalls()
            demoCalls = calls
            let services = OnboardingServices(store: saved, clock: .pinned(at: instant, zone: .gmt)) {
                calls.record()
                if demoFails {
                    throw CocoaError(.fileWriteUnknown)
                }
            }
            model = OnboardingModel(services: services)
        }

        deinit {
            UserDefaults(suiteName: suiteName)?.removePersistentDomain(forName: suiteName)
        }

        /// Fills in a valid profile and walks to `step`.
        func walk(to step: OnboardingStep, answers: [Bool]? = nil) {
            var entry = ProfileEntry()
            entry.name = " Ada "
            entry.birthYear = "1990"
            entry.sex = .female
            model.profile = entry
            for _ in OnboardingStep.allCases where model.step != step {
                if model.step == .parq {
                    for (index, yes) in (answers ?? model.questions.map { _ in false }).enumerated() {
                        model.answer(index, yes: yes)
                    }
                }
                if model.step == .disclaimer {
                    model.disclaimerAccepted = true
                }
                model.next()
            }
        }
    }

    @Test("The five steps run in Android's order, and Back returns through them")
    func stepsAndBack() throws {
        let harness = try Harness()
        let model = harness.model
        #expect(model.step == .welcome)
        #expect(!model.back(), "nothing before Welcome")
        harness.walk(to: .finish)
        #expect(model.step == .finish)
        for expected in [OnboardingStep.disclaimer, .parq, .profile, .welcome] {
            #expect(model.back())
            #expect(model.step == expected)
        }
        #expect(model.step.number == 1)
        #expect(OnboardingStep.finish.number == OnboardingStep.allCases.count)
    }

    @Test("An invalid profile stays on its step with the engine's errors, which clear as they are fixed")
    func profileErrors() throws {
        let model = try Harness().model
        model.next()
        #expect(model.step == .profile)
        model.next()
        #expect(model.step == .profile)
        #expect(model.error(for: .name) == ProfileError(field: .name, problem: .nameEmpty))
        #expect(model.error(for: .birthYear) == ProfileError(field: .birthYear, problem: .birthYearEmpty))

        var entry = model.profile
        entry.name = "Ada"
        entry.birthYear = "2020"
        model.profile = entry
        #expect(model.error(for: .name) == nil, "re-checked as the user types")
        #expect(
            model.error(for: .birthYear)
                == ProfileError(field: .birthYear, problem: .birthYearRange, min: 1926, max: 2013))
        #expect(model.error(for: .birthYear)?.message == "Enter a year between 1926 and 2013")

        entry.birthYear = "1990"
        model.profile = entry
        model.next()
        #expect(model.step == .parq)
        #expect(model.profileErrors.isEmpty)
    }

    @Test("Number fields keep only the digits the engine allows")
    func digits() throws {
        let model = try Harness().model
        #expect(model.digits("19a90 7", for: .birthYear) == "1990")
        #expect(model.digits("1857", for: .maxHr) == "185")
    }

    @Test("PAR-Q needs every answer; a yes flags the screening")
    func parq() throws {
        let harness = try Harness()
        let model = harness.model
        harness.walk(to: .parq)
        #expect(model.questions.count == 7)
        #expect(!model.canContinue)
        for index in model.questions.indices {
            model.answer(index, yes: false)
        }
        #expect(model.canContinue)
        #expect(model.screening.cleared)
        model.answer(1, yes: true)
        model.answer(99, yes: true)
        #expect(!model.screening.cleared)
        #expect(model.screening.healthFlags == ["chest pain on exertion"])
    }

    @Test("The disclaimer must be accepted, and it is the engine's text")
    func disclaimer() throws {
        let harness = try Harness()
        let model = harness.model
        harness.walk(to: .disclaimer)
        #expect(model.disclaimer.hasPrefix("Stride is for informational and educational purposes only"))
        #expect(!model.canContinue)
        model.next()
        #expect(model.step == .disclaimer)
        model.disclaimerAccepted = true
        model.next()
        #expect(model.step == .finish)
    }

    @Test("Connect Garmin saves the profile and the PAR-Q flag, without the demo")
    func finishConnectGarmin() async throws {
        let harness = try Harness()
        harness.walk(to: .finish, answers: [false, false, true, false, false, false, false])
        let destination = await harness.model.finish(.connectGarmin)
        #expect(destination == .connectGarmin)
        #expect(destination?.target == NavigationTarget(destination: .you, path: [.connectGarmin]))
        #expect(harness.demoCalls.value == 0)
        #expect(harness.store.onboardingComplete)
        #expect(harness.store.parqFlagged)
        #expect(harness.store.disclaimerAccepted)
        #expect(harness.store.profileJSON == #"{"name":"Ada","birthYear":1990,"sex":"FEMALE"}"#)
        // #860: saved where every screen reads it.
        let saved = SyncPreferences(defaults: harness.defaults).profile
        #expect(saved.name == "Ada")
        #expect(saved.birthYear == 1990)
        #expect(saved.sex == "FEMALE")
        #expect(UnitsSetting(defaults: harness.defaults).units == .metric)
    }

    @Test("Imperial units and heart rates chosen in onboarding reach the app's profile and units (#860)")
    func finishSavesUnitsAndHeartRates() async throws {
        let harness = try Harness()
        harness.walk(to: .finish)
        harness.model.profile.unitSystem = .imperial
        harness.model.profile.maxHr = "190"
        harness.model.profile.restingHr = "48"
        #expect(await harness.model.finish(.connectGarmin) == .connectGarmin)
        let saved = SyncPreferences(defaults: harness.defaults).profile
        #expect(saved.name == "Ada")
        #expect(saved.unitSystem == ProfileUnits.imperial.rawValue)
        #expect(saved.maxHr == 190)
        #expect(saved.restingHr == 48)
        #expect(UnitsSetting(defaults: harness.defaults).units == .imperial)
    }

    @Test("A profile saved by onboarding before #860 moves to the app's profile once, and never over a newer one")
    func legacyProfileMoves() throws {
        let harness = try Harness()
        let defaults = harness.defaults
        defaults.set(#"{"name":"Ada","unitSystem":"IMPERIAL","maxHr":190}"#, forKey: OnboardingStore.Key.profile)
        defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        harness.store.moveLegacyProfile()
        #expect(SyncPreferences(defaults: defaults).profile.maxHr == 190)
        #expect(UnitsSetting(defaults: defaults).units == .imperial)

        // A profile edited since is never overwritten by the old one.
        let preferences = SyncPreferences(defaults: defaults)
        var edited = preferences.profile
        edited.maxHr = 185
        preferences.profile = edited
        harness.store.moveLegacyProfile()
        #expect(SyncPreferences(defaults: defaults).profile.maxHr == 185)
    }

    @Test("Try the demo loads it first and opens Today; a cleared screening is not flagged")
    func finishDemo() async throws {
        let harness = try Harness()
        harness.walk(to: .finish)
        let destination = await harness.model.finish(.demo)
        #expect(destination == .demo)
        #expect(destination?.target == .home)
        #expect(harness.demoCalls.value == 1)
        #expect(harness.store.onboardingComplete)
        #expect(!harness.store.parqFlagged)
        #expect(!harness.model.working)
    }

    @Test("A demo that fails to load leaves onboarding open and says so")
    func finishDemoFails() async throws {
        let harness = try Harness(demoFails: true)
        harness.walk(to: .finish)
        #expect(await harness.model.finish(.demo) == nil)
        #expect(harness.model.finishFailed)
        #expect(!harness.store.onboardingComplete)
        #expect(harness.store.profileJSON == nil)
        #expect(harness.model.back())
        #expect(!harness.model.finishFailed)
    }

    @Test("Finishing needs the disclaimer")
    func finishNeedsDisclaimer() async throws {
        let harness = try Harness()
        #expect(await harness.model.finish(.connectGarmin) == nil)
        #expect(!harness.store.onboardingComplete)
    }

    @Test("Every profile error has a message, with the engine's bounds")
    func errorMessages() {
        let cases: [(ProfileError, String)] = [
            (ProfileError(field: .name, problem: .nameEmpty), "Enter your name"),
            (ProfileError(field: .name, problem: .nameTooLong, max: 40), "Use at most 40 characters"),
            (ProfileError(field: .birthYear, problem: .birthYearEmpty), "Enter your birth year"),
            (ProfileError(field: .maxHr, problem: .bpmRange, min: 120, max: 230), "Enter 120–230 bpm, or leave blank"),
            (ProfileError(field: .thresholdHr, problem: .thresholdNotBelowMax), "Threshold HR must be below max HR"),
            (ProfileError(field: .restingHr, problem: .restingNotBelowMax), "Resting HR must be below max HR"),
            (ProfileError(field: .raceDate, problem: .raceDateMissing), "Pick the race date"),
            (ProfileError(field: .raceDate, problem: .raceDatePast), "The race date must be today or later"),
        ]
        for (error, message) in cases {
            #expect(error.message == message)
        }
    }

    @Test("Race, sex and unit labels match Android's")
    func labels() {
        let races = ["5k", "10k", "half", "marathon", "other"].map { RaceLabel.text(for: $0) }
        #expect(races == ["5K", "10K", "Half marathon", "Marathon", "other"])
        #expect(ProfileSex.allCases.map(\.label) == ["Female", "Male", "Prefer not to say"])
        #expect(ProfileUnits.allCases.map(\.label) == ["Kilometres", "Miles"])
    }

    @Test("A race goal takes the engine's distances and a picked day; none clears the date")
    func raceGoal() throws {
        let model = try Harness().model
        #expect(model.raceDistances.map(\.key) == ["5k", "10k", "half", "marathon"])
        model.setRaceDistance("half")
        #expect(model.profile.raceDate == nil)
        model.raceDay = model.earliestRaceDay
        #expect(model.profile.raceDate == Self.today)
        let later = try #require(ISO8601DateFormatter().date(from: "2027-03-14T00:00:00Z"))
        model.raceDay = later
        #expect(model.profile.raceDate == "2027-03-14")
        #expect(model.raceDay == later)
        model.setRaceDistance(nil)
        #expect(model.profile.raceDistance == nil)
        #expect(model.profile.raceDate == nil)
    }

    @Test("The entry's number fields read and write by field")
    func entrySubscript() {
        var entry = ProfileEntry()
        for field in ProfileField.allCases {
            entry[field] = "1"
        }
        #expect(entry.name == "1" && entry.birthYear == "1" && entry.maxHr == "1")
        #expect(entry.restingHr == "1" && entry.thresholdHr == "1" && entry.raceDate == "1")
        entry[.raceDate] = ""
        #expect(entry.raceDate == nil)
        #expect(entry[.raceDate].isEmpty)
    }
}
