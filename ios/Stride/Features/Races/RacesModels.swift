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

/// The Records page (Android `RacesUiState`, IOS-131): the runs that may have been races, the record set last and the
/// others, then every race and the runs the user said were none. Every value is engine text.
struct RacesModel: Sendable, Equatable {
    /// Nobody has decided on these yet, newest first: the page asks about one at a time.
    var toConfirm: [RacesRunModel] = []
    /// The page's hero.
    var latest: RacesRecordModel?
    /// The other records, shortest distance first.
    var records: [RacesRecordModel] = []
    /// "Still to run: 400 m, Marathon", or nil when every distance has a record.
    var missing: String?
    /// Every race, after the user's verdicts, newest first.
    var history: [RacesRunModel] = []
    /// Runs the user said were no race, kept so that the answer can be undone.
    var rejected: [RacesRunModel] = []
    /// The data's source line.
    var attribution: String

    /// Nothing scored and no record yet: the screen shows its empty state.
    var isEmpty: Bool { toConfirm.isEmpty && latest == nil && history.isEmpty && rejected.isEmpty }
}

/// The best time over one distance.
struct RacesRecordModel: Sendable, Equatable, Identifiable {
    /// The engine's distance key ("5k").
    let id: String
    /// "5 km".
    let distance: String
    /// "20:35".
    let time: String
    /// "1 Nov", or "1 Nov 2025" when it was another year.
    let date: String
    /// "race time" or "fastest stretch".
    let how: String
    /// "Parkrun · 1 Nov · race time".
    let source: String
    /// "0:12 faster than your previous best", when the record beat an earlier one.
    let improvement: String?
    /// Set within the last week: the "New PR" tag.
    let isNew: Bool
    /// The run that holds the record.
    let activityId: Int64

    /// What VoiceOver reads for it: the hero's words, which say more than a tile shows.
    var spoken: String {
        [isNew ? RacesText.newRecord : nil, distance, time, source, improvement].compactMap { $0 }
            .joined(separator: ", ")
    }
}

/// One scored run: a race, a run that may have been one, or one the user said was none.
struct RacesRunModel: Sendable, Equatable, Identifiable {
    let id: Int64
    let name: String
    /// "Sun, 1 Nov 2026".
    let day: String
    /// Distance, race time and (when pace is trusted) VDOT.
    let stats: [StatItem]
    /// At most three of the scorer's reasons.
    let reasons: [String]
    /// "Detected as a race · 82% confidence", "You marked this as a race"...
    let verdict: String
    /// The user has judged it, so the button takes that back.
    let isDecided: Bool

    /// What VoiceOver reads for its summary.
    var spoken: String {
        let figures = stats.map { [$0.label, $0.value, $0.unit].compactMap { $0 }.joined(separator: " ") }
        return ([name, day] + figures).joined(separator: ", ")
    }
}

/// A user's verdict on a scored run, as stored in `race_override`.
enum RacesVerdict: String, Sendable {
    case confirmed
    case rejected
}
