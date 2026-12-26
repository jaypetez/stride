import Foundation
import Observation
import StrideEngine

/// What Today shows: loading, the engine's report, or an error with "Try again" (Android `TodayUiState`).
enum TodayState: Equatable, Sendable {
    case loading
    case loaded(TodayReport)
    case failed
}

/// Today's state (IOS-041; Android `TodayViewModel`): loads the report off the main thread and reloads it after a sync.
@MainActor
@Observable
final class TodayModel {
    /// Loads the report; blocking, so it runs off the main thread.
    typealias Source = @Sendable () throws -> TodayReport

    private(set) var state: TodayState = .loading
    private let source: Source

    init(source: @escaping Source) {
        self.source = source
    }

    /// The app's Today: the open database (demo or real) through ``TodayLoader``, in the display units. Without a
    /// database (the unit-test host) it shows the empty state.
    static func app() -> TodayModel {
        TodayModel {
            let clock = AppServices.clock
            guard let holder = AppServices.holder else {
                return try TodayLoader.empty(clock: clock)
            }
            return try TodayLoader(
                store: holder.current, preferences: SyncPreferences(), clock: clock,
                imperial: UnitsSetting().units == .imperial, checkIns: .app
            ).load()
        }
    }

    /// Reads the data again. A failure shows the error state; the next load replaces it.
    func load() async {
        let source = source
        let result = await Task.detached(priority: .userInitiated) { () -> TodayState in
            do {
                return .loaded(try source())
            } catch {
                return .failed
            }
        }.value
        state = result
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }
}

extension TodayLoader {
    /// The report with no data at all: the empty state.
    static func empty(clock: StrideClock, engine: StrideEngine = .shared) throws -> TodayReport {
        let inputs = TodayInputs(today: clock.today, now: clock.nowLocalISO, zone: clock.zone.identifier)
        return try engine.todaySession(inputs, plan: nil).report(imperial: false)
    }
}
