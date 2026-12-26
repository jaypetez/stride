import Foundation
import StrideEngine

/// Today's words (IOS-041), from the `Today` String Catalog (`Today.xcstrings`): the copy of Android's
/// `feature/today` strings, in plain words and sentence case. Every number in them is engine text; dates are printed
/// for the phone's locale by ``TodayDates``.
enum TodayText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Today")
    }

    // MARK: Screen

    static var title: String { text("Today") }
    static var loading: String { text("Loading your training…") }
    static var emptyTitle: String { text("No runs yet") }
    static var emptyMessage: String { text("Pull down to sync from Garmin, or try the demo from You.") }
    static var syncNow: String { text("Sync now") }
    static var loadErrorTitle: String { text("Couldn't load this screen") }
    static var loadErrorMessage: String {
        text("Stride couldn't read your data. It is still on this device; try again.")
    }
    static var tryAgain: String { text("Try again") }

    // MARK: Form

    static var form: String { text("Form") }
    static func formSubtitle(_ day: String) -> String { text("TSB · \(day)") }
    static var formNotEnough: String { text("Not enough history to compute form yet.") }
    static func formDescription(_ value: String) -> String { text("Form \(value)") }
    static func formDescription(_ value: String, band: String) -> String { text("Form \(value), \(band)") }
    static var fitnessLabel: String { text("Fitness") }
    static var fitnessUnit: String { text("CTL") }
    static var fitnessCaption: String { text("42-day load") }
    static var fatigueLabel: String { text("Fatigue") }
    static var fatigueUnit: String { text("ATL") }
    static var fatigueCaption: String { text("7-day load") }

    /// A form band's name ("FRESH"...) as a label.
    static func band(_ band: String) -> String? {
        switch band {
        case "FRESH": text("Fresh")
        case "NEUTRAL": text("Neutral")
        case "PRODUCTIVE": text("Productive")
        case "OVERREACHING": text("Overreaching")
        default: nil
        }
    }

    /// What a form band means.
    /// ``bandDescription(_:)``, which may call it a good day for a race: nothing on a day a check-in holds.
    static func bandAdvice(_ band: String?, held: Bool) -> String? {
        held ? nil : band.flatMap(bandDescription)
    }
    static func bandDescription(_ band: String) -> String? {
        switch band {
        case "FRESH": text("Well rested — a good day for a key session or a race.")
        case "NEUTRAL": text("Balanced load and recovery.")
        case "PRODUCTIVE": text("Absorbing training — fitness is building.")
        case "OVERREACHING": text("Fatigue is high — prioritise recovery.")
        default: nil
        }
    }

    // MARK: Readiness

    static var readiness: String { text("Readiness") }
    static var readinessSubtitle: String { text("Resting HR, form and workload") }
    static var readinessOutOf: String { text("/100") }
    static var readinessLowNote: String { text("Low readiness: today's suggestion avoids hard and long sessions.") }
    static func readinessDescription(_ score: Int, level: String) -> String {
        text("Readiness \(score) points out of 100, \(level)")
    }

    /// A readiness level's name ("HIGH"...) as a label.
    static func readinessLevel(_ level: String) -> String {
        switch level {
        case "HIGH": text("High")
        case "MODERATE": text("Moderate")
        case "LOW": text("Low")
        default: text("Not enough data")
        }
    }

    static func bullet(_ reason: String) -> String { text("• \(reason)") }

    // MARK: Next workout and last run

    static var nextWorkout: String { text("Next workout") }
    static var time: String { text("Time") }
    static var distance: String { text("Distance") }
    static var pace: String { text("Pace") }
    static var heartRate: String { text("HR") }
    static func zone(_ zone: String) -> String { text("Zone \(zone)") }
    static func why(_ rationale: String) -> String { text("Why: \(rationale)") }
    static var lastRun: String { text("Last run") }
    static var load: String { text("Load") }
    static var openRunHint: String { text("Opens the run") }

    /// A next-workout target's label.
    static func target(_ kind: String) -> String {
        switch kind {
        case "time": time
        case "distance": distance
        case "pace": pace
        default: heartRate
        }
    }

    // MARK: Week

    static var thisWeek: String { text("This week") }
    static var lastWeek: String { text("Last week") }
    static var change: String { text("Change") }
    static var weekSubtitle: String { text("Compared with last week") }
    static func distanceIn(_ unit: String) -> String { text("Distance (\(unit))") }
    static var runs: String { text("Runs") }
    static func weekRow(_ label: String, current: String, previous: String, change: String) -> String {
        text("\(label): this week \(current), last week \(previous), change \(change)")
    }

    // MARK: Wellness

    static func wellness(_ day: String) -> String { text("Wellness · \(day)") }
    static var restingHr: String { text("Resting HR") }
    static var bpm: String { text("bpm") }
    static var hrv: String { text("HRV") }
    static var milliseconds: String { text("ms") }
    static var sleep: String { text("Sleep") }
    static func sleepScore(_ value: String) -> String { text("Score \(value)") }
    static var bodyBattery: String { text("Body Battery") }
    static func bodyBatteryLow(_ low: String) -> String { text("Low \(low)") }
    static var stress: String { text("Stress") }
    static var average: String { text("avg") }

    // MARK: Plan

    static var planTitle: String { text("Today's plan") }
    static func planSession(_ sessions: String) -> String { text("Today: \(sessions)") }
    static func planAlreadyRun(_ sessions: String) -> String { text("Already run today: \(sessions)") }
    /// What the card says about today, most important first: that a race a check-in holds is not to be run, then the
    /// sessions. The engine says which ones were already run, so they never read as something still to do.
    static func planLines(_ plan: TodayPlanSummary) -> [String] {
        let titles = plan.sessions.joined(separator: ", ")
        let sessions = plan.alreadyRun ? planAlreadyRun(titles) : planSession(titles)
        guard let noRace = plan.noRace else { return [plan.sessions.isEmpty ? planSession(planRest) : sessions] }
        return plan.sessions.isEmpty ? [noRace] : [noRace, sessions]
    }
    static var planRest: String { text("rest") }
    static func planPlanned(_ sessions: String) -> String { text("Planned: \(sessions)") }
    static func planMoved(_ title: String, day: String, why: String) -> String {
        text("\(title) moved to \(day): \(why)")
    }
    static func planEased(_ title: String, why: String) -> String { text("\(title) is an easy run today: \(why)") }
    static var planLowReadiness: String { text("readiness is low") }
    static var checkIn: String { text("How do you feel?") }
}
