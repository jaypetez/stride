import Foundation
import Observation
import StrideEngine
import SwiftUI

/// Where the Runs screens read from (IOS-042): the open database and the user's settings. Previews and tests pass
/// their own; the app reads ``AppServices`` and `UserDefaults`.
struct RunsContext: Sendable {
    var store: @Sendable () -> StrideStore?
    var units: @Sendable () -> Units
    var trimMetres: @Sendable () -> Int
    /// The phone's zone: an activity recorded without one is shown in it.
    var zone: TimeZone
    var locale: Locale = .autoupdatingCurrent
    /// Today, for a run's page: a stop, a rest, and the fitness its pace colours are judged by.
    var preferences = SyncPreferences()
    var clock = AppServices.clock
    var checkIns = CheckInStore()
    /// The days no run is held against the runner; nil without check-ins.
    var past: @Sendable (StoreMode) -> PlanPast? = { _ in nil }

    static let live = RunsContext(
        store: { AppServices.holder?.current },
        units: { UnitsSetting().units },
        trimMetres: { RouteTrimSetting().metres },
        zone: AppServices.clock.zone, checkIns: .app,
        past: { CheckInStore.app.past($0, clock: AppServices.clock) })
}

extension EnvironmentValues {
    @Entry var runsContext: RunsContext = .live
}

/// A screen's data: loading, loaded, or not readable (Android's `ErrorState` with "Try again", AUD-032).
enum RunsLoad<Model: Sendable & Equatable>: Sendable, Equatable {
    case loading
    case loaded(Model)
    case failed
}

/// A screen's rows, read off the main thread. The newest load wins: a slow one never replaces what a later one read.
@MainActor
@Observable
final class NewestLoad<Model: Sendable & Equatable> {
    private(set) var state = RunsLoad<Model>.loading
    /// Counts the loads.
    @ObservationIgnored private var started = 0

    var hasStarted: Bool { started > 0 }

    func load(_ read: @escaping @Sendable () async throws -> Model) async {
        started += 1
        let mine = started
        let model = await Task.detached(priority: .userInitiated) { try? await read() }.value
        guard mine == started else { return }
        state = model.map { RunsLoad.loaded($0) } ?? .failed
    }
}

// MARK: - Runs list

/// The runs list (Android `ActivitiesUiState`): the filters worth showing, each with the months it leaves. Without an
/// activity there is none.
struct RunsListModel: Sendable, Equatable {
    var filters: [RunsFilterModel] = []

    /// The filter with `key`; the first one, which shows everything, once `key` has no run left.
    func filter(_ key: String) -> RunsFilterModel? {
        filters.first { $0.id == key } ?? filters.first
    }

    /// Every activity's row, newest first.
    var rows: [RunRowModel] { filters.first?.months.flatMap(\.rows) ?? [] }
}

/// One filter: "All", "Runs", "Races" or a sport other than running.
struct RunsFilterModel: Sendable, Equatable, Identifiable {
    /// "all", until the runner picks another.
    static let everything = "all"

    /// The engine's key ("races"), which ends the chip's identifier.
    let id: String
    let label: String
    let months: [RunsMonthSection]
}

/// One month of runs, under its "November 2026" header.
struct RunsMonthSection: Sendable, Equatable, Identifiable {
    /// `yyyy-MM`.
    let id: String
    let title: String
    /// "14 runs · 128.4 km · 11h 20m".
    let totals: String
    let rows: [RunRowModel]
}

/// One row of the runs list. Every value is text the engine formatted.
struct RunRowModel: Sendable, Equatable, Identifiable {
    let id: Int64
    let name: String
    /// The engine's sport name, for the icon of a run without a route.
    let sport: String
    /// "Sun 1 Nov · 07:05", in the activity's own zone; with the sport unless it is a plain run.
    let when: String
    /// The big number: the distance, or the time of an activity without one.
    let lead: String
    let leadUnit: String?
    /// Time and measured pace: "48:12 · 5:01 /km"; nil when there is neither.
    let rest: String?
    /// A race after the user's verdicts (RACE-016).
    let isRace: Bool
    /// "Plan: Done", for a run that was a planned session.
    let session: String?
    /// The route thumbnail (MAP-022), drawn offline in a ``RunThumbnailBox/size`` box; nil without a route.
    var thumbnail: RouteDrawing?

    /// What VoiceOver reads for the row.
    var spoken: String {
        let number = [lead, leadUnit].compactMap { $0 }.joined(separator: " ")
        return [name, isRace ? RunsListText.race : nil, session, number, rest, when].compactMap { $0 }
            .joined(separator: ", ")
    }
}
