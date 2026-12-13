import Foundation
import StrideEngine
import SwiftUI

/// Where Races & records reads and writes (IOS-043): the open database, the user's units, the clock (today's PR table
/// and the time a verdict is set) and the locale dates are shown in. Previews and tests pass their own; the app reads
/// ``AppServices`` and `UserDefaults`.
struct RacesContext: Sendable {
    var store: @Sendable () -> StrideStore?
    var units: @Sendable () -> Units
    var clock: StrideClock
    var locale: Locale = .autoupdatingCurrent

    static let live = RacesContext(
        store: { AppServices.holder?.current },
        units: { UnitsSetting().units },
        clock: AppServices.clock)
}

extension EnvironmentValues {
    @Entry var racesContext: RacesContext = .live
}

/// The screen (Android `RacesUiState`): personal records first, then the scored runs.
struct RacesModel: Sendable, Equatable {
    var records: [RacesRecordRowModel]
    /// "Still to run: 400 m, Marathon", or nil when every distance has a record.
    var missing: String?
    /// Every scored run, newest first: races, runs the user decided on, and the scorer's near-misses.
    var races: [RacesRaceModel]
    /// The data's source line.
    var attribution: String

    /// Nothing scored and no record yet: the screen shows its empty state.
    var isEmpty: Bool { records.isEmpty && races.isEmpty }

    /// How many near-misses are hidden until the user asks for them.
    var possibleCount: Int { races.filter(\.isPossible).count }
}

/// One personal record: the distance, the time, where it came from and the progression. Every value is engine text.
struct RacesRecordRowModel: Sendable, Equatable, Identifiable {
    /// The engine's distance key ("5k").
    let id: String
    /// "5 km".
    let distance: String
    /// "20:35".
    let time: String
    /// "Parkrun · 1 Nov · race time".
    let source: String
    /// "0:12 faster than your previous best", when the record beat an earlier one.
    let improvement: String?
    /// Set within the last week: the trophy and the "New PR" pill.
    let isNew: Bool
    /// The run that holds the record.
    let activityId: Int64
    /// The earlier records at this distance, newest first ("21:10 · 4 Oct"); empty for a first effort.
    let history: [String]
}

/// One scored run: a race or a near-miss, with the user's choice.
struct RacesRaceModel: Sendable, Equatable, Identifiable {
    /// What the card's button does.
    enum Action: Sendable, Equatable {
        /// "It was a race".
        case confirm
        /// "Not a race".
        case reject
        /// "Undo my choice": the scorer decides again.
        case undo

        /// The verdict the action stores; nil forgets the user's choice.
        var verdict: RacesVerdict? {
            switch self {
            case .confirm: .confirmed
            case .reject: .rejected
            case .undo: nil
            }
        }
    }

    /// How the verdict line is drawn.
    enum Tone: Sendable, Equatable {
        case user
        case detected
        case possible
    }

    let id: Int64
    let name: String
    /// "Sun 1 Nov".
    let day: String
    /// Distance, race time and (when pace is trusted) VDOT.
    let metrics: [String]
    let isRace: Bool
    /// "Detected as a race · 82% confidence", "You marked this as a race"...
    let verdict: String
    let tone: Tone
    /// At most three of the scorer's reasons.
    let reasons: [String]
    let action: Action
    /// A near-miss the scorer was unsure of and the user has not decided on: shown only on request.
    let isPossible: Bool
}

/// A user's verdict on a scored run, as stored in `race_override`.
enum RacesVerdict: String, Sendable {
    case confirmed
    case rejected
}
