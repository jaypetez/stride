import Observation

/// Counts the changes to the kept answers. A view that reads ``revision`` runs again after each one, in every window.
@MainActor
@Observable
final class CheckInChanges {
    private(set) var revision = 0

    /// Runs after each change that can be of an answer (``CheckInFollower``), not after one of the plan alone.
    @ObservationIgnored var onAnswer: (@MainActor () -> Void)?

    nonisolated init() {}

    fileprivate func add(onlyPlan: Bool) {
        revision += 1
        if !onlyPlan { onAnswer?() }
    }
}

/// An answer could not be saved.
struct CheckInNotSaved: Error, Equatable {
    /// It holds all the same until the app closes. Otherwise it would end or ease a hold, which stays.
    let counts: Bool
}
