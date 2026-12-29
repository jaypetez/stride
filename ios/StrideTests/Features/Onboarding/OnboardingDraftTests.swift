import Foundation
import StrideEngine
import Testing

@testable import Stride

/// A first start that was cut off goes on where it was (IOS-135), its health answers never leave the device, and
/// nobody who has finished sees it again.
@MainActor
@Suite("Onboarding: cut off and opened again", .appCheckInsStayEmpty)
struct OnboardingDraftTests {
    @Test("Closing Stride at any step comes back to it with everything entered", arguments: OnboardingStep.allCases)
    func comesBack(to step: OnboardingStep) throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: step, source: .garmin, answers: [true, false, false, false, false, false, false])
        let before = harness.model
        harness.relaunch()
        let after = harness.model
        #expect(after.step == step && after.path == before.path)
        #expect(after.profile.form == before.profile.form && after.parqAnswers == before.parqAnswers)
        #expect(after.disclaimerAccepted == before.disclaimerAccepted && after.source == before.source)
        #expect(after.profile.errors.isEmpty)
    }

    @Test("Every single change is kept: a letter, an answer, the disclaimer, the source")
    func keepsEveryChange() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let model = harness.model
        #expect(harness.draft == nil, "nothing is kept before anything is entered")
        model.next(from: .welcome)
        model.profile.form.name = "A"
        model.profileChanged()
        #expect(harness.draft?.step == .profile && harness.draft?.profile.name == "A")
        model.answer(2, yes: true)
        #expect(harness.draft?.parqAnswers == [nil, nil, true, nil, nil, nil, nil])
        model.disclaimerAccepted = true
        model.source = .files
        #expect(harness.draft?.disclaimerAccepted == true && harness.draft?.source == .files)
    }

    @Test("A draft never leads past an open health question, disclaimer or source")
    func neverPastAnOpenStep() {
        var draft = OnboardingDraft(
            step: .finish, source: .garmin, parqAnswers: [false, nil], disclaimerAccepted: true)
        #expect(draft.resumed(questions: 2).step == .parq)
        draft.parqAnswers = [false, false]
        #expect(draft.resumed(questions: 2).step == .finish)
        // The questions have changed since: the answers were to others.
        let changed = draft.resumed(questions: 3)
        #expect(changed.step == .parq && changed.parqAnswers == [nil, nil, nil])
        draft.disclaimerAccepted = false
        #expect(draft.resumed(questions: 2).step == .disclaimer)
        draft.disclaimerAccepted = true
        draft.source = nil
        #expect(draft.resumed(questions: 2).step == .source)
        draft.step = .profile
        #expect(draft.resumed(questions: 2).step == .profile, "it never moves forward")
    }

    @Test("The health answers are in a protected file out of backups, never in the preferences")
    func whereItIsKept() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish)
        let file = harness.you.directory.appending(component: OnboardingDraftStore.fileName)
        #expect(try file.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
        let stored = harness.you.defaults.persistentDomain(forName: harness.you.suiteName) ?? [:]
        #expect(stored.isEmpty, "\(stored.keys)")
        // A file nobody can read starts again.
        try Data("not a draft".utf8).write(to: file)
        harness.relaunch()
        #expect(harness.model.step == .welcome)
    }

    @Test("Finishing deletes the draft, and nothing writes it again")
    func finishingDeletesIt() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish)
        // Another window with the same first start.
        let other = OnboardingModel(services: harness.services)
        #expect(await harness.model.finish(.today) == .today)
        #expect(harness.draft == nil)
        harness.model.path = []
        other.source = .demo
        #expect(harness.draft == nil)
    }

    @Test("After Delete all data the first start begins at its first page, without anything of before")
    func afterDeletingEverything() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, answers: Array(repeating: true, count: 7))
        #expect(harness.draft != nil)
        try await YouDataEraser.wipeEverything(services: harness.services.you)
        #expect(harness.draft == nil)
        harness.relaunch()
        #expect(harness.model.step == .welcome && harness.model.questionsLeft == 7)
        #expect(harness.model.profile.form == ProfileEntry() && !harness.model.disclaimerAccepted)
        // One that is cut off after that goes on where it was, like any other.
        harness.walk(to: .disclaimer)
        #expect(YouDataEraser.finishAtLaunch(services: harness.services.you))
        harness.relaunch()
        #expect(harness.model.step == .disclaimer)
    }

    @Test("A wipe that only has the Apple Watch left leaves the new first start alone")
    func watchLeftKeepsIt() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .parq)
        try WipeMarker(directory: harness.you.directory).set(.watch)
        #expect(YouDataEraser.finishAtLaunch(services: harness.services.you))
        #expect(harness.draft?.step == .parq)
        try WipeMarker(directory: harness.you.directory).set(.everything)
        #expect(YouDataEraser.finishAtLaunch(services: harness.services.you))
        #expect(harness.draft == nil)
    }

    @Test("The launch argument for UI tests")
    func freshStart() {
        #expect(LaunchOptions(arguments: ["Stride", "-StrideFreshStart"]).freshStart)
        #expect(!LaunchOptions(arguments: ["Stride"]).freshStart)
    }
}
