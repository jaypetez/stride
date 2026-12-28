import Foundation
import Observation
import StrideEngine
import SwiftUI

/// Where the app opens once the first start is done.
enum OnboardingDestination: Equatable, Sendable {
    /// Plan, to create one.
    case plan
    case today
    /// Today, in demo mode.
    case demo

    var target: NavigationTarget {
        switch self {
        case .plan: NavigationTarget(destination: .plan)
        case .today, .demo: .home
        }
    }
}

/// A page on top of the welcome page.
enum OnboardingPage: Hashable, Sendable {
    case step(OnboardingStep)
    /// Connect Garmin, which comes back to the last step.
    case connectGarmin

    /// The pages up to and including `step`.
    static func path(to step: OnboardingStep) -> [OnboardingPage] {
        OnboardingStep.allCases.prefix(step.number + 1).dropFirst().map(OnboardingPage.step)
    }
}

/// What the first start needs from the app: You's services, and the demo.
struct OnboardingServices: Sendable {
    var you: YouServices
    /// Loads the demo season and turns demo mode on (`DemoMode.enter()`).
    var enterDemo: @Sendable () throws -> Void

    var store: OnboardingStore { OnboardingStore(defaults: you.defaults) }

    /// The app's own: the launch clock (`-StrideNow`), and demo mode on the app's one database holder, so every screen
    /// sees the demo season it loads.
    static var live: OnboardingServices {
        let services = YouServices.live
        return OnboardingServices(you: services) {
            guard let holder = services.holder else { throw YouError.noDatabase }
            try DemoMode(holder: holder, preferences: services.demoPreferences, clock: services.clock).enter()
        }
    }
}

/// The first start's state and rules (IOS-040, IOS-135; Android `OnboardingViewModel`): welcome, profile, health
/// questions, disclaimer, source, goal, and the last step, which connects the source and shows what it brought in. The
/// profile check, the PAR-Q screening and the disclaimer's text come from the shared engine.
///
/// Every change is kept (``OnboardingDraftStore``), so a first start that was cut off goes on where it was. Nothing is
/// asked of iOS (Apple Health, files) or sent to Garmin before the runner chose a source and tapped its button.
@MainActor
@Observable
final class OnboardingModel {
    /// The pages on top of the welcome page. The system's back button and swipe take the last one off.
    var path: [OnboardingPage] {
        didSet {
            guard path != oldValue else { return }
            failure = nil
            save()
        }
    }
    var source: OnboardingSource? { didSet { save() } }
    /// One answer per question: true = yes, false = no, nil = unanswered.
    private(set) var parqAnswers: [Bool?]
    var disclaimerAccepted: Bool { didSet { save() } }
    /// The profile and the goal race: the form You edits them with.
    let profile: YouProfileModel

    /// What is connected and stored, read by ``refresh()``.
    private(set) var facts = OnboardingImportFacts()
    private(set) var health = OnboardingImport.HealthRead.idle
    /// Something is being saved, asked for or loaded: the buttons wait.
    private(set) var working = false
    /// Why the last step could not do what was asked.
    private(set) var failure: String?

    let questions: [String]
    let disclaimer: String

    private let services: OnboardingServices
    /// "Connect Garmin" was tapped (``OnboardingDraft/askedForGarmin``).
    private var askedForGarmin: Bool
    /// The first start is over: nothing is kept any more.
    private var isDone = false

    init(services: OnboardingServices) {
        let engine = services.you.engine
        let questions = engine.parqQuestions
        let draft = (services.you.drafts.load() ?? OnboardingDraft()).resumed(questions: questions.count)
        self.services = services
        self.questions = questions
        disclaimer = engine.healthDisclaimer
        path = OnboardingPage.path(to: draft.step)
        source = draft.source
        parqAnswers = draft.parqAnswers
        disclaimerAccepted = draft.disclaimerAccepted
        askedForGarmin = draft.askedForGarmin
        profile = YouProfileModel(services: services.you, form: draft.profile)
    }

    // MARK: - Where it is

    var step: OnboardingStep {
        for page in path.reversed() {
            if case .step(let step) = page { return step }
        }
        return .welcome
    }

    /// The PAR-Q screening of the answers so far (unanswered counts as no).
    var screening: ReadinessScreening {
        services.you.engine.screenReadiness(parqAnswers.map { $0 == true })
    }

    /// The questions still to answer.
    var questionsLeft: Int { parqAnswers.count(where: { $0 == nil }) }

    /// The sources to offer: Apple Health only where this device has it.
    var sources: [OnboardingSource] {
        OnboardingSource.allCases.filter { $0 != .appleHealth || services.you.health.isAvailable }
    }

    /// Whether Continue works on `step`.
    func canContinue(_ step: OnboardingStep) -> Bool {
        switch step {
        case .parq: questionsLeft == 0
        case .disclaimer: disclaimerAccepted
        case .source: source != nil
        default: true
        }
    }

    // MARK: - Moving and answering

    func answer(_ index: Int, yes: Bool) {
        guard parqAnswers.indices.contains(index) else { return }
        parqAnswers[index] = yes
        save()
    }

    /// The form changed: keeps number fields to digits, re-checks shown errors and keeps the draft.
    func profileChanged() {
        profile.changed()
        save()
    }

    /// Goes on from `step`. A second tap on a page that is already leaving does nothing.
    func next(from step: OnboardingStep) {
        guard self.step == step, canContinue(step), let next = step.next else { return }
        // A race day may have passed since it was picked, but that is the goal step's to say.
        if step == .profile, invalidStep() == .profile { return }
        if step == .goal, let invalid = invalidStep() {
            show(invalid)
            return
        }
        profile.clearErrors()
        path.append(.step(next))
    }

    /// The step with something to correct; nil when the profile checks out.
    private func invalidStep() -> OnboardingStep? {
        let errors = profile.validate()
        if errors.isEmpty { return nil }
        return errors.contains { $0.field != .raceDate } ? .profile : .goal
    }

    private func show(_ step: OnboardingStep) {
        path = OnboardingPage.path(to: step)
    }

    // MARK: - The import

    /// Reads what is connected and stored. A key an earlier install left in the Keychain is not connected before its
    /// button was tapped: nothing would sync it.
    func refresh() async {
        let services = services.you
        let units: Units = profile.form.unitSystem == .imperial ? .imperial : .metric
        var read = await Task.detached { OnboardingImportFacts.read(services, units: units) }.value
        read.garminConnected = read.garminConnected && askedForGarmin
        facts = read
    }

    /// Connects the chosen source. The profile is saved first: the import starts as soon as the source is connected,
    /// and it reads the heart rates and the race from the profile. `pickFiles` opens the file picker.
    func connect(pickFiles: () -> Void = {}) async {
        guard canLeave() else { return }
        guard profile.save() else {
            fail(OnboardingText.finishFailed)
            return
        }
        switch source {
        case .garmin:
            askedForGarmin = true
            path.append(.connectGarmin)
        case .appleHealth: await turnOnHealth()
        case .files: pickFiles()
        case .demo, .later, nil: break
        }
    }

    /// Shows HealthKit's permission sheet, then reads.
    private func turnOnHealth() async {
        working = true
        do {
            _ = try await services.you.turnOnHealth()
        } catch {
            working = false
            fail(YouText.healthNotAllowed)
            return
        }
        working = false
        facts.healthOn = true
        await readHealth()
    }

    /// Reads Apple Health when it is on. HealthKit's own report of new workouts reads too and holds the lock meanwhile:
    /// then this waits for its turn, so that the last step says how a read ended.
    func readHealth() async {
        guard health != .reading, let syncer = services.you.healthSyncer(), syncer.setting.isOn else { return }
        failure = nil
        health = .reading
        var outcome = await syncer.sync()
        while outcome == .busy, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(200))
            outcome = await syncer.sync()
        }
        await refresh()
        health = .ended(outcome)
    }

    // MARK: - The end

    /// Whether the last step may be left: the health questions are answered, the disclaimer is accepted and the profile
    /// checks out. Otherwise it goes back to the step that is open.
    private func canLeave() -> Bool {
        guard !working else { return false }
        if questionsLeft > 0 || !disclaimerAccepted {
            show(questionsLeft > 0 ? .parq : .disclaimer)
            return false
        }
        if let invalid = invalidStep() {
            show(invalid)
            return false
        }
        failure = nil
        return true
    }

    /// Saves the profile and the screening and returns where the app should open, loading the demo first for `.demo` so
    /// Today is never empty. Nil when it cannot finish.
    func finish(_ destination: OnboardingDestination) async -> OnboardingDestination? {
        guard canLeave() else { return nil }
        working = true
        defer { working = false }
        if destination == .demo {
            let enterDemo = services.enterDemo
            do {
                try await Task.detached { try enterDemo() }.value
            } catch {
                fail(OnboardingText.finishFailed)
                return nil
            }
        }
        await scoreWithProfile()
        // Checked with the profile as it is now: an import may have added to it meanwhile.
        guard let profileJSON = try? profile.check().profileJSON else {
            fail(OnboardingText.finishFailed)
            return nil
        }
        isDone = true
        services.store.complete(profileJSON: profileJSON, parqFlagged: !screening.cleared)
        try? services.you.drafts.remove()
        return destination
    }

    /// Runs stored before the profile was (the demo, a file opened during the first start) or before its last change
    /// have zones and loads from other heart rates. Saves the profile and scores them again before the app opens.
    private func scoreWithProfile() async {
        let you = services.you
        let before = you.syncPreferences.profile
        guard let profileJSON = try? profile.check().profileJSON else { return }
        services.store.save(profileJSON: profileJSON)
        guard before != you.syncPreferences.profile else { return }
        await Task.detached { YouProfileRecompute.run(you) }.value
    }

    private func save() {
        // Another window may have finished it.
        guard !isDone, !services.store.onboardingComplete else { return }
        services.you.drafts.save(
            OnboardingDraft(
                step: step, source: source, profile: profile.form, parqAnswers: parqAnswers,
                disclaimerAccepted: disclaimerAccepted, askedForGarmin: askedForGarmin))
    }

    /// Says why something did not work, on the page and to VoiceOver.
    private func fail(_ message: String) {
        failure = message
        AccessibilityNotification.Announcement(message).post()
    }
}
