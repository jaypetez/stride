import Observation

/// Counts the changes to the kept answers. A view that reads ``revision`` runs again after each one, in every window.
@MainActor
@Observable
final class CheckInChanges {
    private(set) var revision = 0

    /// Runs after each change of an answer or by the runner to the plan (``CheckInFollower``).
    @ObservationIgnored var onAnswer: (@MainActor () -> Void)?

    nonisolated init() {}

    /// Only the store calls this.
    func add(onlyPlan: Bool) {
        revision += 1
        if !onlyPlan { onAnswer?() }
    }
}
