import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// The first start on a scratch directory and preferences of its own (``YouHarness``), with a clock pinned to
/// 10 December 2026, a fake HealthKit and a demo that only counts.
@MainActor
final class OnboardingHarness {
    /// Counts the calls to the demo switch.
    final class DemoCalls: Sendable {
        private let count = Mutex(0)
        func record() { count.withLock { $0 += 1 } }
        var value: Int { count.withLock { $0 } }
    }

    let you: YouHarness
    let services: OnboardingServices
    let demoCalls = DemoCalls()
    let health: FakeHealthStore
    let notifier = FakeMorningNotifier(authorized: false)
    private(set) var model: OnboardingModel

    init(
        health: FakeHealthStore = FakeHealthStore(), secrets: any SecretStore = InMemorySecretStore(),
        demoFails: Bool = false
    ) throws {
        you = try YouHarness(secrets: secrets)
        self.health = health
        var services = you.services
        services.health = health
        services.notifier = notifier
        services.checkIns = CheckInStore(directory: you.directory)
        let calls = demoCalls
        self.services = OnboardingServices(you: services) {
            calls.record()
            if demoFails { throw CocoaError(.fileWriteUnknown) }
        }
        model = OnboardingModel(services: self.services)
    }

    var store: OnboardingStore { services.store }
    var draft: OnboardingDraft? { services.you.drafts.load() }

    func remove() { you.remove() }

    /// Stride is closed and opened again: only files and preferences are left.
    func relaunch() { model = OnboardingModel(services: services) }

    /// Fills in each step with a valid answer up to `step`. `answers` are the PAR-Q's, all no by default.
    func walk(to step: OnboardingStep, source: OnboardingSource = .later, answers: [Bool]? = nil) {
        for current in OnboardingStep.allCases where current.number < step.number && model.step == current {
            switch current {
            case .profile:
                model.profile.form.name = " Ada "
                model.profile.form.birthYear = "1990"
                model.profile.form.sex = .female
                model.profileChanged()
            case .parq:
                for (index, yes) in (answers ?? model.questions.map { _ in false }).enumerated() {
                    model.answer(index, yes: yes)
                }
            case .disclaimer: model.disclaimerAccepted = true
            case .source: model.source = source
            case .welcome, .goal, .finish: break
            }
            model.next(from: current)
        }
    }

    /// What the last step shows without a sync controller.
    func importState(_ sync: SyncProgress = .idle) -> OnboardingImport {
        OnboardingImport.of(model.source, facts: model.facts, sync: sync, health: model.health)
    }
}
