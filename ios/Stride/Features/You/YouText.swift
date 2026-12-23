import Foundation
import StrideEngine

/// You's wording, the same as Android's (`feature/settings/src/main/res/values/strings.xml` and core:ui's profile
/// strings). Every number shown is the user's own entry (a year, a heart rate) or comes from the engine; nothing here
/// is maths.
enum YouText {
    static let title = String(localized: "You")
    static let yourProfile = String(localized: "Your profile")
    static let editProfile = String(localized: "Edit profile")
    static let display = String(localized: "Display")
    static let units = String(localized: "Units")
    static let kilometres = String(localized: "Kilometres")
    static let miles = String(localized: "Miles")
    static let routeTrimSubtitle = String(
        localized: """
            Leaves this much off each end of every route map, so home stays private. \
            Stored runs and distances do not change.
            """)
    static let garminAndSync = String(localized: "Garmin and sync")
    static let garminConnect = String(localized: "Garmin Connect")
    static let garminRejected = String(localized: "Garmin rejected your key. Tap to reconnect.")
    static let garminConnected = String(localized: "Connected")
    static let garminNotConnected = String(localized: "Not connected")
    static let statusOn = String(localized: "On")
    static let statusOff = String(localized: "Off")
    static let syncHistory = String(localized: "Sync history")
    static let appleHealth = String(localized: "Apple Health")
    static let healthOffSubtitle = String(
        localized: "Off. Turn on to read runs, heart rate, resting heart rate and VO2max from Apple Health.")
    static let healthOnSubtitle = String(
        localized: "On. Reads runs with their route and heart rate, and resting heart rate. Stride never writes to it.")
    static let healthDemo = String(localized: "Not in demo mode: Apple Health is read only into your own data.")
    static let healthUnavailable = String(localized: "Apple Health is not available on this device.")
    static let healthTurnedOn = String(localized: "Apple Health is on. Reading your runs…")
    static let healthTurnedOff = String(localized: "Apple Health is off. Runs already read stay.")
    static let healthNotAllowed = String(localized: "Apple Health could not ask for access. Please try again.")
    static let morningReport = String(localized: "Morning report")
    static let morningReportTime = String(localized: "Sync from")
    static let morningReportSubtitle = String(
        localized: """
            Syncs last night's sleep from this time and tells you when your morning report is ready, with your \
            readiness and today's session. iOS decides exactly when, so it may come a little later.
            """)
    static let notificationsDenied = String(
        localized: "Notifications are off for Stride. Turn them on in Settings to get your morning report.")
    static let openSettings = String(localized: "Open Settings")
    static let demoMode = String(localized: "Demo mode")
    static let demoOn = String(
        localized: """
            You're looking at synthetic runs. Exiting deletes them; \
            your own data is untouched.
            """)
    static let demoOff = String(localized: "Explore Stride with synthetic runs. Your own data is kept separately.")
    static let exitDemo = String(localized: "Exit demo")
    static let tryDemo = String(localized: "Try demo")
    static let demoLoaded = String(localized: "Demo data loaded.")
    static let demoRemoved = String(localized: "Demo data removed.")
    static let aiCoach = String(localized: "AI coach")
    static let coachOn = String(localized: "On. Uses your own Anthropic key and sends only computed facts.")
    static let coachOff = String(
        localized: """
            Off. Optional: explains your runs and fitness \
            with your own Anthropic key.
            """)
    static let askCoach = String(localized: "Ask the coach")
    static let turnOffCoach = String(localized: "Turn off coach")
    static let yourData = String(localized: "Your data")
    static let export = String(localized: "Export all data")
    static let exportSubtitle = String(localized: "Save your runs, health data and metrics as JSON")
    static let exportSaved = String(localized: "Export saved.")
    static let delete = String(localized: "Delete all data")
    static let deleteSubtitle = String(localized: "Remove everything Stride stores on this device")
    static let deleteTitle = String(localized: "Delete all data?")
    static let deleteText = String(
        localized: """
            This deletes your runs, health data, metrics, profile, settings, Garmin key and Anthropic key from this \
            device. It can't be undone. Your data in Garmin Connect is not affected.
            """)
    static let deleteConfirm = String(localized: "Delete everything")
    static let cancel = String(localized: "Cancel")
    static let failed = String(localized: "Something went wrong. Please try again.")
    static let syncRunning = String(localized: "A sync is running. Try again when it finishes.")
    static let about = String(localized: "About")
    static let licences = String(localized: "Open-source licences")
    /// The Methods row (NAV-032): the methods page, also behind Plan's and the metric pages' "why" links.
    static let methods = String(localized: "Methods")
    static let methodsSubtitle = String(localized: "How Stride works out your paces, plan and metrics")
    static let licenceLinkHint = String(localized: "Opens its website")
    static let privacyNote = String(
        localized: """
            Your data never leaves this device except to Garmin, and to Anthropic only if you \
            enable the coach.
            """)
    static let garminAttribution = String(
        localized: """
            Activity and health data provided by Garmin Connect. Garmin and Garmin Connect are trademarks \
            of Garmin Ltd. or its subsidiaries.
            """)

    static func version(_ version: String) -> String { String(localized: "Stride \(version)") }

    static func unitsLabel(_ units: Units) -> String { units == .imperial ? miles : kilometres }

    /// "90 days", "180 days", "1 year".
    static func syncWindow(_ days: Int) -> String {
        days == YouSyncWindow.oneYear ? String(localized: "1 year") : String(localized: "\(days) days")
    }

    /// The profile card's title: the runner's name, or "Your profile" before one is set.
    static func profileTitle(_ profile: RunnerProfile) -> String {
        let name = profile.name.trimmingCharacters(in: .whitespaces)
        return name.isEmpty ? yourProfile : name
    }

    /// "Born 1990 · Kilometres · Max HR 190 · Race 14 Mar 2027", as Android's profile summary.
    static func profileSummary(_ profile: RunnerProfile, units: Units, locale: Locale) -> String {
        var parts: [String] = []
        if let year = profile.birthYear { parts.append(String(localized: "Born \(String(year))")) }
        parts.append(unitsLabel(units))
        if let maxHr = profile.maxHr { parts.append(String(localized: "Max HR \(maxHr)")) }
        if let goal = profile.raceGoal { parts.append(String(localized: "Race \(day(goal.date, locale: locale))")) }
        return parts.joined(separator: " · ")
    }

    /// A `yyyy-MM-dd` day as "14 Mar 2027" in the phone's locale; the key itself when it does not parse.
    static func day(_ key: String, locale: Locale) -> String {
        guard let date = try? Date(key, strategy: Date.ISO8601FormatStyle().year().month().day()) else { return key }
        return Date.FormatStyle(locale: locale, timeZone: .gmt).day().month(.abbreviated).year().format(date)
    }
}

/// The sync windows You offers (Android `SYNC_WINDOWS`); ``SyncPreferences`` accepts 28–730 days.
enum YouSyncWindow {
    static let oneYear = 365
    static let choices = [90, 180, oneYear]
}
