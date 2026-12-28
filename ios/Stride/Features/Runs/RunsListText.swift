import Foundation
import StrideEngine

/// The runs list's words (IOS-131), from the `Runs` String Catalog: the copy of Android's `ActivitiesScreen`
/// (`feature/activities/src/main/res/values/strings.xml`). Every number in them is engine text.
enum RunsListText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Runs")
    }

    static var emptyTitle: String { text("No runs yet") }
    static var emptyMessage: String { text("Your runs appear here after the first sync.") }
    static var loadErrorTitle: String { text("Couldn't load this screen") }
    static var loadErrorMessage: String {
        text("Stride couldn't read your data. It is still on this device; try again.")
    }
    static var loading: String { text("Loading your runs") }
    static var opensRun: String { text("Opens the run") }
    static var race: String { text("Race") }
    /// What VoiceOver calls the filters.
    static var filters: String { text("Show") }

    /// "Plan: Done".
    static func session(_ status: String) -> String { text("Plan: \(status)") }

    static func filter(_ filter: RunsListFilter) -> String {
        switch filter.key {
        case RunsFilterModel.everything: text("All")
        case "runs": text("Runs")
        case "races": text("Races")
        default: filter.sport ?? filter.key
        }
    }

    /// "14 runs · 128.4 km · 11h 20m".
    static func totals(_ month: RunsListMonth) -> String {
        let count = month.ofRuns ? text("\(month.count) runs") : text("\(month.count) activities")
        return [count, month.distance, month.time].compactMap { $0 }.joined(separator: " · ")
    }
}
