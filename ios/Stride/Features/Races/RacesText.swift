import Foundation
import StrideEngine

/// The Records page's words around the engine's numbers, from the `Races` String Catalog: the copy of Android's
/// `RacesScreen` (`feature/activities/src/main/res/values/strings.xml`). Nothing here is maths.
enum RacesText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Races")
    }

    // MARK: - Screen

    static var loading: String { text("Loading your records") }
    static var loadErrorTitle: String { text("Couldn't load this screen") }
    static var loadErrorMessage: String {
        text("Stride couldn't read your data. It is still on this device; try again.")
    }
    static var emptyTitle: String { text("No races or records yet") }
    static var emptyMessage: String {
        text(
            "Runs your watch marks as races, and runs that look like one, appear here with your personal records.")
    }
    static var saveErrorTitle: String { text("Couldn't save your answer") }
    static var saveErrorMessage: String { text("Please try again.") }
    static var okay: String { text("OK") }
    static var opensRun: String { text("Opens the run") }

    static var confirmTitle: String { text("Was this a race?") }
    static func toCheck(_ count: Int) -> String { text("\(count) runs to check") }
    static var recordsTitle: String { text("Personal records") }
    static var recordsEmpty: String { text("Personal records appear once a run with GPS covers 400 m or more.") }
    static var racesTitle: String { text("Races") }
    static var racesEmpty: String { text("No races found yet. Runs your watch marks as races appear here.") }
    static func showRejected(_ count: Int) -> String { text("Show \(count) runs you marked as not a race") }
    static var hideRejected: String { text("Hide runs that were not a race") }

    static var newRecord: String { text("New PR") }
    static var latestRecord: String { text("Latest record") }

    static var isRace: String { text("It was a race") }
    static var notRace: String { text("Not a race") }
    static var undo: String { text("Undo my choice") }

    /// What VoiceOver reads for a button about `name`: there are many of them on the page.
    static func about(_ name: String, _ action: String) -> String { "\(action), \(name)" }

    /// The source line under the screen (Garmin brand guidelines), as the activity detail words it.
    static func attribution(demo: Bool) -> String {
        RunsText.attribution(source: demo ? "DEMO" : "GARMIN")
    }

    // MARK: - Records

    /// A PR distance's name for an engine key ("5k" -> "5 km").
    static func distance(_ key: String) -> String {
        switch key {
        case "400m": text("400 m")
        case "1k": text("1 km")
        case "1mi": text("1 mile")
        case "5k": text("5 km")
        case "10k": text("10 km")
        case "half": text("Half marathon")
        case "marathon": text("Marathon")
        default: key
        }
    }

    /// "Still to run: 400 m, Marathon", or nil when every distance has a record.
    static func missing(_ keys: [String]) -> String? {
        keys.isEmpty ? nil : text("Still to run: \(keys.map(distance).joined(separator: ", "))")
    }

    static func record(_ record: RecordsBest, locale: Locale) -> RacesRecordModel {
        let how = record.ofRace ? text("race time") : text("fastest stretch")
        let date = recordDay(record, locale: locale)
        return RacesRecordModel(
            id: record.distance, distance: distance(record.distance), time: record.time, date: date, how: how,
            source: [record.activityName, date, how].joined(separator: " · "),
            improvement: record.gain.map { text("\($0) faster than your previous best") }, isNew: record.isNew,
            activityId: record.activityId)
    }

    // MARK: - Races

    static func run(_ run: RecordsRun, locale: Locale) -> RacesRunModel {
        var stats = [
            StatItem(label: text("Distance"), value: run.distance, unit: run.distanceUnit),
            StatItem(label: text("Time"), value: run.time),
        ]
        if let vdot = run.vdot {
            stats.append(StatItem(label: text("VDOT (fitness)"), value: vdot))
        }
        return RacesRunModel(
            id: run.activityId, name: run.name, day: day(run.date, locale: locale), stats: stats,
            reasons: run.reasons, verdict: verdict(run), isDecided: run.verdict != nil)
    }

    /// "Detected as a race · 82% confidence", or the user's own verdict.
    private static func verdict(_ run: RecordsRun) -> String {
        switch run.verdict.flatMap(RacesVerdict.init(rawValue:)) {
        case .confirmed: text("You marked this as a race")
        case .rejected: text("You marked this as not a race")
        case nil: text("Detected as a race · \(run.confidence) confidence")
        }
    }

    // MARK: - Dates (presentation: the phone's locale)

    /// "Sun, 1 Nov 2026" (en-GB) or "Sun, Nov 1, 2026" (en-US) for a `YYYY-MM-DD` day.
    static func day(_ key: String, locale: Locale) -> String {
        guard let date = date(key) else { return key }
        return style(locale).weekday(.abbreviated).day().month(.abbreviated).year().format(date)
    }

    /// "1 Nov" (en-GB) or "Nov 1" (en-US) for a `YYYY-MM-DD` day.
    static func shortDate(_ key: String, locale: Locale) -> String {
        guard let date = date(key) else { return key }
        return style(locale).day().month(.abbreviated).format(date)
    }

    /// "1 Nov", or "1 Nov 2025" for a record of another year (the engine's rule).
    static func recordDay(_ record: RecordsBest, locale: Locale) -> String {
        guard record.otherYear, let date = date(record.date) else { return shortDate(record.date, locale: locale) }
        return style(locale).day().month(.abbreviated).year().format(date)
    }

    private static func date(_ key: String) -> Date? {
        try? Date(key, strategy: Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day())
    }

    private static func style(_ locale: Locale) -> Date.FormatStyle {
        Date.FormatStyle(locale: locale, calendar: Calendar(identifier: .gregorian), timeZone: .gmt)
    }
}
