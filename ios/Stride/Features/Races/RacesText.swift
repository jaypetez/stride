import Foundation
import StrideEngine

/// Races & records' wording around the engine's numbers, the same as Android's `RacesScreen` strings
/// (`feature/activities/src/main/res/values/strings.xml`). Every value is engine text; nothing here is maths.
enum RacesText {
    static let title = "Races & records"
    static let recordsTitle = "Personal records"
    static let recordsEmpty = "Personal records appear once a run with GPS covers 400 m or more."
    static let racesTitle = "Races"
    static let racesEmpty = "No races found yet. Runs your watch marks as races appear here."
    static let emptyTitle = "No races or records yet"
    static let emptyMessage =
        "Runs your watch marks as races, and runs that look like one, appear here with your personal records."
    static let newRecord = "New PR"
    static let hidePossible = "Hide possible races"

    /// "Show 1 possible race", "Show 3 possible races".
    static func showPossible(_ count: Int) -> String {
        count == 1 ? "Show 1 possible race" : "Show \(count) possible races"
    }

    /// The button of a card.
    static func label(_ action: RacesRaceModel.Action) -> String {
        switch action {
        case .confirm: "It was a race"
        case .reject: "Not a race"
        case .undo: "Undo my choice"
        }
    }

    /// The source line under the screen (Garmin brand guidelines), as the activity detail words it.
    static func attribution(demo: Bool) -> String {
        RunsText.attribution(source: demo ? "DEMO" : "GARMIN")
    }

    /// A PR distance's name for an engine key ("5k" -> "5 km").
    static func distance(_ key: String) -> String {
        switch key {
        case "400m": "400 m"
        case "1k": "1 km"
        case "1mi": "1 mile"
        case "5k": "5 km"
        case "10k": "10 km"
        case "half": "Half marathon"
        case "marathon": "Marathon"
        default: key
        }
    }

    /// "Still to run: 400 m, Marathon", or nil when every distance has a record.
    static func missing(_ keys: [String]) -> String? {
        keys.isEmpty ? nil : "Still to run: " + keys.map(distance).joined(separator: ", ")
    }

    /// One personal record and its progression.
    static func record(_ record: PersonalRecord, locale: Locale, engine: StrideEngine) -> RacesRecordRowModel {
        let best = record.best
        let how = best.isRace ? "race time" : "fastest stretch"
        let earlier = record.history.dropLast().reversed().map { effort in
            "\(engine.effortTime(effort.timeSec)) · \(shortDate(effort.date, locale: locale))"
        }
        return RacesRecordRowModel(
            id: record.distance,
            distance: distance(record.distance),
            time: engine.effortTime(best.timeSec),
            source: "\(best.activityName) · \(shortDate(best.date, locale: locale)) · \(how)",
            improvement: record.gainSec.map { "\(engine.effortTime($0)) faster than your previous best" },
            isNew: record.isNew,
            activityId: best.activityId,
            history: Array(earlier))
    }

    /// One scored run: its numbers, the verdict line, the scorer's reasons and the button.
    static func race(_ race: ScoredRace, units: Units, locale: Locale, engine: StrideEngine) -> RacesRaceModel {
        var metrics = [engine.distanceWithUnit(race.distanceM, units: units), engine.effortTime(race.raceTimeSec)]
        if race.vdot > 0 {
            metrics.append("VDOT \(engine.number(race.vdot, decimals: 1))")
        }
        return RacesRaceModel(
            id: race.activityId, name: race.name, day: day(race.date, locale: locale), metrics: metrics,
            isRace: race.isRace, verdict: verdict(race, engine: engine), tone: tone(race),
            reasons: Array(race.reasons.prefix(RacesLoader.maxReasons)), action: action(race),
            isPossible: !race.isRace && !race.decidedByUser)
    }

    /// "Detected as a race · 82% confidence", "Possibly a race · 35% confidence", or the user's own verdict.
    static func verdict(_ race: ScoredRace, engine: StrideEngine) -> String {
        switch race.verdict {
        case RacesVerdict.confirmed.rawValue:
            return "You marked this as a race"
        case RacesVerdict.rejected.rawValue:
            return "You marked this as not a race"
        default:
            let confidence = engine.percent(race.score)
            if race.isRace {
                return "Detected as a race · \(confidence) confidence"
            }
            return "Possibly a race · \(confidence) confidence"
        }
    }

    private static func tone(_ race: ScoredRace) -> RacesRaceModel.Tone {
        if race.decidedByUser {
            return .user
        }
        return race.isRace ? .detected : .possible
    }

    /// Undo a choice; otherwise reject a race or confirm a near-miss.
    private static func action(_ race: ScoredRace) -> RacesRaceModel.Action {
        if race.decidedByUser {
            return .undo
        }
        return race.isRace ? .reject : .confirm
    }

    // MARK: - Dates (presentation: the phone's locale)

    /// "Sun 1 Nov" (en-GB) or "Sun, Nov 1" (en-US) for a `YYYY-MM-DD` day.
    static func day(_ key: String, locale: Locale) -> String {
        guard let date = date(key) else { return key }
        return style(locale).weekday(.abbreviated).day().month(.abbreviated).format(date)
    }

    /// "1 Nov" (en-GB) or "Nov 1" (en-US) for a `YYYY-MM-DD` day.
    static func shortDate(_ key: String, locale: Locale) -> String {
        guard let date = date(key) else { return key }
        return style(locale).day().month(.abbreviated).format(date)
    }

    private static func date(_ key: String) -> Date? {
        try? Date(key, strategy: Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day())
    }

    private static func style(_ locale: Locale) -> Date.FormatStyle {
        Date.FormatStyle(locale: locale, calendar: Calendar(identifier: .gregorian), timeZone: .gmt)
    }
}
