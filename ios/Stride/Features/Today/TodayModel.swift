import Foundation
import Observation
import StrideEngine

/// What Today shows: loading, the day, or an error with "Try again" (Android `TodayUiState`).
enum TodayState: Equatable, Sendable {
    case loading
    case loaded(TodayPage)
    case failed
}

/// Today's state (IOS-120; Android `TodayViewModel`): loads the day off the main thread and again after a sync, a
/// check-in, a mark and at midnight.
@MainActor
@Observable
final class TodayModel {
    /// Loads the page; blocking, so it runs off the main thread.
    typealias Source = @Sendable () throws -> TodayPage

    private(set) var state: TodayState = .loading
    private let source: Source
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0

    init(source: @escaping Source) {
        self.source = source
    }

    /// The app's Today: the open database (demo or real) through ``TodayLoader``, in the display units. Without a
    /// database (the unit-test host) it shows the empty state.
    static func app() -> TodayModel {
        TodayModel {
            let clock = AppServices.clock
            guard let holder = AppServices.holder else {
                return TodayLoader.empty(clock: clock)
            }
            return try TodayLoader(
                store: holder.current, preferences: SyncPreferences(), clock: clock,
                imperial: UnitsSetting().units == .imperial, checkIns: .app
            ).load()
        }
    }

    /// Reads the data again. A failure shows the error state; the next load replaces it.
    func load() async {
        latest += 1
        let ours = latest
        let source = source
        let result = await Task.detached(priority: .userInitiated) { () -> TodayState in
            do {
                return .loaded(try source())
            } catch {
                return .failed
            }
        }.value
        if ours == latest {
            state = result
        }
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }

    /// The runner said that `run` did not replace today's session.
    func stillToDo(after run: Int64, preferences: SyncPreferences = SyncPreferences()) async {
        preferences.stillToDoFor = run
        await load()
    }
}
