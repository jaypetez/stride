import Foundation
import Observation
import StrideEngine

/// The Fitness screen's state (Android `FitnessViewModel`): it loads the rows off the main thread, asks the engine
/// for the screen at the selected range, and re-asks when the range changes. It holds no numbers of its own.
@MainActor
@Observable
final class FitnessModel {
    /// What the screen shows.
    enum Phase: Equatable {
        case loading
        /// The rows could not be read: an error with "Try again".
        case failed
        /// No fitness data and no runs.
        case empty
        /// Runs are stored but their daily loads are not computed yet (a sync in flight).
        case calculating
        case ready
    }

    private(set) var phase: Phase = .loading
    private(set) var screen: FitnessScreenModel?
    /// The Garmin history backfill is still running: older runs are yet to arrive.
    private(set) var importingHistory = false
    private var snapshot: FitnessSnapshot?
    private let source: FitnessSource

    init(source: FitnessSource) {
        self.source = source
    }

    /// The selected range's key (the engine's default before the first load).
    var range: String? { screen?.range }

    /// Loads (or reloads) the rows off the main thread, keeping the selected range.
    func load() async {
        let source = source
        let result = await Task.detached(priority: .userInitiated) {
            Result { try source.snapshot() }
        }.value
        apply(result)
    }

    /// Loads on the calling thread: previews and snapshot tests.
    func loadNow() {
        apply(Result { try source.snapshot() })
    }

    /// Shows `range` (a ``FitnessRangeOption/key``).
    func select(range key: String) {
        guard let snapshot else { return }
        show(snapshot, range: key)
    }

    /// After a failure: back to loading, then load again.
    func retry() async {
        phase = .loading
        await load()
    }

    private func apply(_ result: Result<FitnessSnapshot?, any Error>) {
        switch result {
        case .failure:
            phase = .failed
        case .success(nil):
            phase = .empty
        case .success(let loaded?):
            snapshot = loaded
            importingHistory = loaded.importingHistory
            show(loaded, range: range)
        }
    }

    private func show(_ loaded: FitnessSnapshot, range key: String?) {
        do {
            let next = try loaded.session.screen(range: key, imperial: loaded.imperial)
            screen = next
            if next.noPmc {
                phase = loaded.session.hasActivities ? .calculating : .empty
            } else {
                phase = .ready
            }
        } catch {
            phase = .failed
        }
    }
}
