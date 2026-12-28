import Foundation
import StrideEngine

/// The first start's steps (Android `OnboardingStep`; here the source comes after the health questions, #1250).
enum OnboardingStep: String, CaseIterable, Codable, Sendable {
    case welcome
    case profile
    case parq
    case disclaimer
    case source
    case goal
    case finish

    /// The step's place, counted from 1; 0 for the welcome page, which is not a step.
    var number: Int { Self.allCases.firstIndex(of: self) ?? 0 }

    /// How many steps there are.
    static var count: Int { allCases.count - 1 }

    /// The step after this one; nil after the last.
    var next: OnboardingStep? { Self.allCases.dropFirst(number + 1).first }
}

/// Where the runs come from (Android `OnboardingSource`, with FIT files as a source of their own).
enum OnboardingSource: String, CaseIterable, Codable, Sendable {
    case garmin
    case appleHealth
    case files
    case demo
    /// "Not now".
    case later = "none"

    /// Something to connect, or files to choose, on the last step.
    var imports: Bool { self == .garmin || self == .appleHealth || self == .files }
}

/// What a first start that is not finished has so far. The health answers are among it: it stays on this device, and
/// goes when the first start is done.
struct OnboardingDraft: Codable, Equatable, Sendable {
    var step = OnboardingStep.welcome
    /// Nil until one is chosen.
    var source: OnboardingSource?
    /// The profile and the goal race as typed.
    var profile = ProfileEntry()
    /// One answer per question: true = yes, false = no, nil = unanswered.
    var parqAnswers: [Bool?] = []
    var disclaimerAccepted = false
    /// "Connect Garmin" was tapped on the last step: from then on Stride may sync by itself.
    var askedForGarmin = false

    /// The draft to go on with. Answers to other questions than today's `questions` count for nothing, and nobody
    /// comes back to a step behind a health question or a disclaimer that is still open.
    func resumed(questions: Int) -> OnboardingDraft {
        var draft = self
        if draft.parqAnswers.count != questions {
            draft.parqAnswers = Array(repeating: nil, count: questions)
        }
        let open: OnboardingStep =
            if draft.parqAnswers.contains(nil) {
                .parq
            } else if !draft.disclaimerAccepted {
                .disclaimer
            } else if draft.source == nil {
                .source
            } else {
                .finish
            }
        if draft.step.number > open.number { draft.step = open }
        return draft
    }
}

/// Where the draft is kept, so that a first start that was cut off goes on where it was: a file next to the database,
/// protected by iOS Data Protection and kept out of iCloud and device backups (``StoreFiles``). "Delete all data"
/// deletes it, and so does the end of the first start.
struct OnboardingDraftStore: Sendable {
    /// The app's. `-StrideFreshStart` (UI tests) drops what an earlier launch left. The unit-test host keeps nothing.
    static let app: OnboardingDraftStore = {
        let store = OnboardingDraftStore(
            directory: AppServices.isTestHost ? nil : try? StoreFiles.defaultDirectory())
        if LaunchOptions().freshStart { try? store.remove() }
        return store
    }()

    static let fileName = "onboarding.json"

    private let file: URL?

    /// Without a `directory` nothing is kept (previews and snapshots).
    init(directory: URL? = nil) {
        file = directory?.appending(component: Self.fileName, directoryHint: .notDirectory)
    }

    /// The draft; nil without one, or when it cannot be read.
    func load() -> OnboardingDraft? {
        guard let file, let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(OnboardingDraft.self, from: data)
    }

    /// Best effort: a draft that cannot be saved only means starting again after a restart.
    func save(_ draft: OnboardingDraft) {
        guard let file, let data = try? JSONEncoder().encode(draft) else { return }
        do {
            try StoreFiles.prepareDirectory(file.deletingLastPathComponent())
            try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            try StoreFiles.protect(file)
        } catch {
            // A file that is not kept out of backups must not stay.
            try? remove()
        }
    }

    func remove() throws {
        guard let file, FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) else { return }
        try FileManager.default.removeItem(at: file)
    }
}
