import Foundation
import Observation
import StrideEngine

/// The five onboarding steps, in Android's order (`OnboardingStep`).
enum OnboardingStep: Int, CaseIterable, Sendable {
    case welcome
    case profile
    case parq
    case disclaimer
    case finish

    /// The step's place in the flow, counted from 1, for the progress bar.
    var number: Int { rawValue + 1 }
}

/// Where the app opens once onboarding is done.
enum OnboardingDestination: Equatable, Sendable {
    /// You → Connect Garmin.
    case connectGarmin
    /// Today, in demo mode.
    case demo
}

extension OnboardingDestination {
    /// Where the shell opens: You → Connect Garmin, or Today.
    var target: NavigationTarget {
        switch self {
        case .connectGarmin: NavigationTarget(destination: .you, path: [.connectGarmin])
        case .demo: .home
        }
    }
}

/// What onboarding needs from the app: where to save, the clock "today" comes from, and demo mode.
struct OnboardingServices: Sendable {
    var store: OnboardingStore
    var clock: StrideClock
    /// Loads the demo season and turns demo mode on (`DemoMode.enter()`).
    var enterDemo: @Sendable () throws -> Void
    var engine: StrideEngine = .shared
}

/// Onboarding's state and rules (IOS-040), as Android's `OnboardingViewModel`: Welcome → Profile → PAR-Q →
/// Disclaimer → Finish, with Back on every step after the first. The profile check, the PAR-Q screening and the
/// disclaimer text all come from the shared engine; this model only keeps what the user entered.
@MainActor
@Observable
final class OnboardingModel {
    private(set) var step = OnboardingStep.welcome
    /// The profile as typed. Once errors are showing, every change re-checks it, so they clear as the user fixes them.
    var profile = ProfileEntry() {
        didSet {
            if !profileErrors.isEmpty {
                profileErrors = check().errors
            }
        }
    }
    /// Shown once Continue was pressed on an invalid profile, then re-checked as the user types.
    private(set) var profileErrors: [ProfileError] = []
    /// One answer per question: true = yes, false = no, nil = unanswered.
    private(set) var parqAnswers: [Bool?]
    var disclaimerAccepted = false
    /// True while finishing (loading the demo).
    private(set) var working = false
    /// True when finishing failed; the finish step says so.
    private(set) var finishFailed = false

    let questions: [String]
    let disclaimer: String
    let raceDistances: [ProfileRaceDistance]

    private let services: OnboardingServices
    /// Race days as the engine writes them (`YYYY-MM-DD`), in the app's zone.
    private let days: ISO8601DateFormatter

    init(services: OnboardingServices) {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withFullDate]
        formatter.timeZone = services.clock.zone
        let parq = services.engine.parqQuestions
        self.services = services
        days = formatter
        questions = parq
        disclaimer = services.engine.healthDisclaimer
        raceDistances = services.engine.profileRaceDistances
        parqAnswers = Array(repeating: nil, count: parq.count)
    }

    /// Today, `YYYY-MM-DD`, in the app's clock.
    var today: String { services.clock.today }

    /// The zone the race date is picked in.
    var zone: TimeZone { services.clock.zone }

    /// The PAR-Q screening of the answers so far (unanswered counts as no).
    var screening: ReadinessScreening {
        services.engine.screenReadiness(parqAnswers.map { $0 == true })
    }

    var parqComplete: Bool { !parqAnswers.contains(nil) }

    /// Whether Continue is enabled on this step.
    var canContinue: Bool {
        switch step {
        case .parq: parqComplete
        case .disclaimer: disclaimerAccepted
        default: true
        }
    }

    /// The error shown under `field`, if any.
    func error(for field: ProfileField) -> ProfileError? {
        profileErrors.first { $0.field == field }
    }

    /// The race goal's distance (a ``ProfileRaceDistance/key``), or nil for none, which also clears the date.
    func setRaceDistance(_ key: String?) {
        profile.raceDistance = key
        if key == nil {
            profile.raceDate = nil
        }
    }

    /// The race day as the date picker shows it; today until one is picked.
    var raceDay: Date {
        get { profile.raceDate.flatMap(days.date(from:)) ?? earliestRaceDay }
        set { profile.raceDate = days.string(from: newValue) }
    }

    /// The first day the date picker offers: today.
    var earliestRaceDay: Date { days.date(from: today) ?? services.clock.now }

    /// What a number field keeps of what was typed (the engine's rule).
    func digits(_ text: String, for field: ProfileField) -> String {
        services.engine.profileDigits(text, field: field)
    }

    func answer(_ index: Int, yes: Bool) {
        guard parqAnswers.indices.contains(index) else { return }
        parqAnswers[index] = yes
    }

    /// Goes to the next step; on the profile step only when the profile checks out.
    func next() {
        guard canContinue, let following = OnboardingStep(rawValue: step.number) else { return }
        if step == .profile {
            let result = check()
            guard result.isValid else {
                profileErrors = result.errors
                return
            }
        }
        profileErrors = []
        step = following
    }

    /// Goes back a step; false on the first step or while finishing.
    @discardableResult
    func back() -> Bool {
        guard !working, step != .welcome, let previous = OnboardingStep(rawValue: step.rawValue - 1) else {
            return false
        }
        finishFailed = false
        step = previous
        return true
    }

    /// Saves the profile and the screening and returns where the app should open, loading the demo first for
    /// `.demo` so Today is never empty. Nil when it cannot finish (then ``finishFailed`` is set).
    func finish(_ destination: OnboardingDestination) async -> OnboardingDestination? {
        guard !working, disclaimerAccepted, let profileJSON = check().profileJSON else { return nil }
        working = true
        finishFailed = false
        defer { working = false }
        if destination == .demo {
            let enterDemo = services.enterDemo
            do {
                try await Task.detached { try enterDemo() }.value
            } catch {
                finishFailed = true
                return nil
            }
        }
        services.store.complete(profileJSON: profileJSON, parqFlagged: !screening.cleared)
        return destination
    }

    private func check() -> ProfileCheck {
        do {
            return try services.engine.checkProfile(profile, today: today)
        } catch {
            // The engine only throws on input it cannot read: flag the name so the form stays on screen.
            return ProfileCheck(errors: [ProfileError(field: .name, problem: .nameEmpty)], profileJSON: nil)
        }
    }
}
