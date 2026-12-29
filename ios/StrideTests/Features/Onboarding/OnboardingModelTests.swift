import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The first start's model (IOS-040, IOS-135), as Android's `OnboardingViewModelTest`: the steps and the way back, the
/// profile check from the engine, the health questions and the disclaimer nobody can skip, and what finishing saves.
@MainActor
@Suite("Onboarding model", .appCheckInsStayEmpty)
struct OnboardingModelTests {
    @Test("The steps run in order, and the system's back takes them off one by one")
    func stepsAndBack() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let model = harness.model
        #expect(model.step == .welcome && model.path.isEmpty)
        harness.walk(to: .finish)
        #expect(model.step == .finish)
        #expect(model.path == OnboardingPage.path(to: .finish) && model.path.count == OnboardingStep.count)
        for expected in [OnboardingStep.goal, .source, .disclaimer, .parq, .profile, .welcome] {
            model.path.removeLast()
            #expect(model.step == expected)
        }
        #expect(OnboardingStep.allCases.map(\.number) == Array(0...6))
        #expect(OnboardingStep.finish.next == nil)
    }

    @Test("A second tap on a page that is already leaving does nothing")
    func doubleTap() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .goal)
        harness.model.next(from: .goal)
        harness.model.next(from: .goal)
        #expect(harness.model.path == OnboardingPage.path(to: .finish))
    }

    @Test("An invalid profile stays on its step with the engine's errors, which clear as they are fixed")
    func profileErrors() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let model = harness.model
        model.next(from: .welcome)
        model.next(from: .profile)
        #expect(model.step == .profile)
        #expect(model.profile.error(.name) == "Enter your name")
        #expect(model.profile.error(.birthYear) == "Enter your birth year")

        model.profile.form.name = "Ada"
        model.profile.form.birthYear = "20a20"
        model.profileChanged()
        #expect(model.profile.form.birthYear == "2020", "digits only")
        #expect(model.profile.error(.name) == nil, "re-checked as the user types")
        #expect(model.profile.error(.birthYear) == "Enter a year between 1926 and 2013")

        model.profile.form.birthYear = "1990"
        model.next(from: .profile)
        #expect(model.step == .parq && model.profile.errors.isEmpty)
    }

    @Test("The health questions cannot be skipped, not even with one left; a yes flags the screening")
    func parq() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let model = harness.model
        harness.walk(to: .parq)
        #expect(model.questions == StrideEngine.shared.parqQuestions && model.questions.count == 7)
        for index in model.questions.indices {
            #expect(!model.canContinue(.parq) && model.questionsLeft == 7 - index)
            model.next(from: .parq)
            #expect(model.step == .parq)
            model.answer(index, yes: false)
        }
        #expect(model.canContinue(.parq) && model.screening.cleared)
        model.answer(1, yes: true)
        model.answer(99, yes: true)
        #expect(!model.screening.cleared)
        #expect(model.screening.healthFlags == ["chest pain on exertion"])
        #expect(OnboardingText.questionsLeft(1) == "1 question left to answer")
        #expect(OnboardingText.questionsLeft(3) == "3 questions left to answer")
    }

    @Test("The disclaimer is the engine's and must be accepted")
    func disclaimer() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let model = harness.model
        harness.walk(to: .disclaimer)
        #expect(model.disclaimer == StrideEngine.shared.healthDisclaimer)
        #expect(!model.canContinue(.disclaimer))
        model.next(from: .disclaimer)
        #expect(model.step == .disclaimer)
        model.disclaimerAccepted = true
        model.next(from: .disclaimer)
        #expect(model.step == .source && !model.canContinue(.source), "and a source must be picked")
    }

    @Test("Whatever page is on top, nothing is saved or connected while a health question or the disclaimer is open")
    func cannotLeaveEarly() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let model = harness.model
        model.source = .appleHealth
        model.path = OnboardingPage.path(to: .finish)
        #expect(await model.finish(.today) == nil)
        #expect(model.step == .parq)
        for index in model.questions.indices { model.answer(index, yes: false) }
        model.path = OnboardingPage.path(to: .finish)
        await model.connect()
        #expect(model.step == .disclaimer)
        #expect(!harness.store.onboardingComplete && harness.health.requested.isEmpty)
        #expect(!harness.services.you.syncPreferences.hasProfile)
    }

    @Test("A race day that passes while the first start is open goes back to the goal")
    func passedRaceDay() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish)
        harness.model.profile.selectRace("half")
        harness.model.profile.form.raceDate = "2026-12-09"
        #expect(await harness.model.finish(.today) == nil)
        #expect(harness.model.step == .goal)
        #expect(harness.model.profile.error(.raceDate) == "The race date must be today or later")
        #expect(!harness.store.onboardingComplete)
        // The profile step does not stop on it.
        harness.model.path = OnboardingPage.path(to: .profile)
        harness.model.next(from: .profile)
        #expect(harness.model.step == .parq)
    }

    @Test("A race has no day until the runner picks one: Continue asks for it, and no race is fine too")
    func raceDayIsPicked() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .goal)
        let model = harness.model
        model.profile.selectRace("half")
        model.profileChanged()
        #expect(model.profile.form.raceDate == nil && model.canContinue(.goal))
        model.next(from: .goal)
        #expect(model.step == .goal && model.profile.error(.raceDate) == "Pick the race date")
        // Closed here, it still has no day.
        harness.relaunch()
        #expect(harness.model.step == .goal && harness.model.profile.form.raceDistance == "half")
        #expect(harness.model.profile.form.raceDate == nil)
        harness.model.profile.raceDay = harness.model.profile.today
        harness.model.next(from: .goal)
        #expect(harness.model.step == .finish)

        model.profile.selectRace(nil)
        model.next(from: .goal)
        #expect(model.step == .finish && model.profile.errors.isEmpty)
    }

    @Test("Create your plan saves the profile, the goal race and a cleared screening")
    func finishWithPlan() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .goal)
        harness.model.profile.selectRace("half")
        harness.model.profile.form.raceDate = "2027-03-14"
        harness.model.next(from: .goal)
        let destination = await harness.model.finish(.plan)
        #expect(destination?.target == NavigationTarget(destination: .plan))
        #expect(harness.store.onboardingComplete && harness.store.disclaimerAccepted && !harness.store.parqFlagged)
        let saved = harness.services.you.syncPreferences.profile
        #expect(saved.name == "Ada" && saved.birthYear == 1990 && saved.sex == "FEMALE")
        #expect(saved.raceGoal?.date == "2027-03-14")
        #expect(harness.demoCalls.value == 0 && !harness.model.working)
        #expect(!harness.services.you.coach.isOn, "the coach stays off")
    }

    @Test("A yes to a health question is kept as a flag, and only that")
    func finishFlagged() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, answers: [false, false, true, false, false, false, false])
        #expect(await harness.model.finish(.today) == .today)
        #expect(harness.store.parqFlagged)
        #expect(harness.draft == nil, "the answers themselves are gone")
    }

    @Test("With a yes the end says to connect a source, not to make a plan")
    func flaggedEnd() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish)
        #expect(OnboardingText.finishEmpty(harness.model.screening).contains("make a plan"))
        harness.model.answer(0, yes: true)
        #expect(
            OnboardingText.finishEmpty(harness.model.screening)
                == "Stride starts empty. Connect a source in You when you're ready.")
    }

    @Test("The demo is loaded first and opens Today; one that fails leaves the first start open and says so")
    func finishDemo() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: .demo)
        let destination = await harness.model.finish(.demo)
        #expect(destination?.target == .home)
        #expect(harness.demoCalls.value == 1 && harness.store.onboardingComplete)

        let failing = try OnboardingHarness(demoFails: true)
        defer { failing.remove() }
        failing.walk(to: .finish, source: .demo)
        #expect(await failing.model.finish(.demo) == nil)
        #expect(failing.model.failure == OnboardingText.finishFailed)
        #expect(!failing.store.onboardingComplete && failing.store.profileJSON == nil)
        failing.model.path.removeLast()
        #expect(failing.model.failure == nil)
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
