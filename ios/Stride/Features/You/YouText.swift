import Foundation
import StrideEngine
import UIKit

/// The words of You and its pages (IOS-050, IOS-134), from the `You` String Catalog (`You.xcstrings`): Android's
/// (`feature/settings/src/main/res/values/strings.xml`), except where iOS itself differs. Every number shown is the
/// runner's own entry (a year, a heart rate) or comes from the engine; nothing here is maths.
enum YouText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "You")
    }

    /// A long sentence: its key is split into parts only to keep the lines short.
    private static func text(joining parts: String...) -> String {
        String(localized: String.LocalizationValue(stringLiteral: parts.joined()), table: "You")
    }

    // MARK: The first page

    static var title: String { text("You") }
    static var yourProfile: String { text("Your profile") }
    static var editProfile: String { text("Edit profile") }
    static var goal: String { text("Goal race") }
    static var goalNone: String { text("Set a goal race") }
    static var goalNoneText: String { text("Stride counts down to it and fills in your plan") }
    static var goalOpen: String { text("Race page") }
    static var goalChange: String { text("Change") }
    static var goalNote: String {
        text("This fills in the form for your next plan. A plan you already have stays as it is.")
    }
    static var goalPlanNote: String {
        text(
            joining: "You have a plan for a race. To change that race, make a new plan. ",
            "What you set here is used once the plan is gone.")
    }
    static var goalNeedsProfile: String { text("Add your name and birth year to your profile first.") }
    static var connections: String { text("Connections") }
    static var connectionsDemo: String { text("Not used in demo mode") }
    static var connectionsNone: String { text("Connect Garmin or Apple Health") }
    static var connectionsFirst: String { text("First sync on its way") }
    static var aiCoach: String { text("AI coach") }
    static var coachOn: String { text("On. Uses your own Anthropic key.") }
    static var coachOff: String { text("Off. Works without it.") }
    static var notifications: String { text("Notifications") }
    static var morningOff: String { text("Morning report off") }
    static var data: String { text("Data and privacy") }
    static var dataText: String { text("What is stored, export and delete") }
    static var methods: String { text("Methods") }
    static var methodsSubtitle: String { text("How Stride works out your paces, plan and metrics") }
    static var about: String { text("About and licences") }
    static var statusOn: String { text("On") }
    static var statusOff: String { text("Off") }
    static var statusAttention: String { text("Needs you") }
    static var statusExpiring: String { text("Expires soon") }
    static var addKey: String { text("Add a new key") }

    // MARK: Units and appearance

    static var appearance: String { text("Units and appearance") }
    static var units: String { text("Units") }
    static var kilometres: String { text("Kilometres") }
    static var miles: String { text("Miles") }
    static var unitsHint: String { text("Used everywhere, for distances and paces.") }
    static var theme: String { text("Theme") }

    // MARK: Connections

    static var garmin: String { text("Garmin") }
    static var garminText: String { text("Runs, sleep and HRV from your account") }
    static var appleHealth: String { text("Apple Health") }
    static var healthText: String { text("Runs and health data other apps saved on this device") }
    static var healthOffSubtitle: String {
        text("Off. Turn on to read runs, heart rate, resting heart rate and VO2max from Apple Health.")
    }
    static var healthOnSubtitle: String {
        text(
            joining: "On. Reads runs with their route and heart rate, and resting heart rate. ",
            "Stride never writes to it.")
    }
    static var healthDemo: String { text("Not in demo mode: Apple Health is read only into your own data.") }
    static var healthUnavailable: String { text("Apple Health is not available on this device.") }
    static var healthTurnedOn: String { text("Apple Health is on. Reading your runs…") }
    static var healthTurnedOff: String { text("Apple Health is off. Runs already read stay.") }
    static var healthNotAllowed: String { text("Apple Health could not ask for access. Please try again.") }
    static var healthRead: String { text("Apple Health has been read.") }
    static var sync: String { text("Sync") }
    static var syncHistory: String { text("How far back") }
    static var syncNow: String { text("Sync now") }
    static var syncDemo: String { text("Nothing syncs in demo mode.") }
    static var syncNoSource: String { text("Connect a source above first.") }
    static var demoMode: String { text("Demo mode") }
    static var demoOn: String {
        text("You're looking at synthetic runs. Exiting deletes them; your own data is untouched.")
    }
    static var demoOff: String { text("Explore Stride with synthetic runs. Your own data is kept separately.") }
    static var exitDemo: String { text("Exit demo") }
    static var tryDemo: String { text("Try demo") }
    static var demoLoaded: String { text("Demo data loaded.") }
    static var demoRemoved: String { text("Demo data removed.") }

    // MARK: Notifications

    static var morningReport: String { text("Morning report") }
    static var morningReportTime: String { text("Time") }
    static var morningReportSubtitle: String {
        text(
            joining: "Syncs last night's sleep from this time and tells you when your morning report is ready, ",
            "with your readiness and today's session.")
    }
    static var morningReportHint: String { text("iOS decides exactly when, so it may come a little later.") }
    static var notificationsDeniedTitle: String { text("Notifications are off") }
    static var notificationsDenied: String {
        text("Notifications are off for Stride. Turn them on in Settings to get your morning report.")
    }
    static var openSettings: String { text("Open Settings") }
    static var notificationSettings: String { text("Notification settings") }
    static var notificationSettingsText: String { text("Sound, lock screen and more") }

    // MARK: Data and privacy

    static var stored: String { text("Kept on this device") }
    static var storedRuns: String { text("Your runs and other workouts") }
    static var storedRunsText: String {
        text("Distance, pace, heart rate and route of each, and the fitness Stride works out from them.")
    }
    static var storedHealth: String { text("Your health data") }
    static var storedHealthText: String {
        text(
            joining: "Sleep, HRV, resting heart rate and your check-ins. ",
            "What you say about pain or illness stays on this device only and is not in the export.")
    }
    static var storedPlan: String { text("Your training") }
    static var storedPlanText: String { text("Your plan and your progress in it.") }
    static var storedYouText: String {
        text("Your profile and settings. Your Garmin and Anthropic keys are encrypted and never exported.")
    }
    static var routeMaps: String { text("Route maps") }
    static var routeTrimSubtitle: String {
        text(
            joining: "Leaves this much off each end of every route map, so home stays private. ",
            "Stored runs and distances do not change.")
    }
    static var coachAllowed: String {
        text(
            joining: "You allowed Stride to send your computed training facts to Anthropic. ",
            "They can include your resting heart rate, HRV and sleep.")
    }
    static var coachNotAllowed: String {
        text(
            joining: "Stride sends nothing to Anthropic. The coach asks before it sends anything, ",
            "your resting heart rate, HRV and sleep included.")
    }
    static var coachDemo: String { text("Exit the demo to turn off the coach.") }
    static var coachWithdraw: String { text("Withdraw permission") }
    static var turnOffCoach: String { text("Turn off coach") }
    static var yourData: String { text("A copy, or a clean slate") }
    static var export: String { text("Export all data") }
    static var exportSubtitle: String { text("Save your runs, health data and metrics as JSON") }
    static var exportSaved: String { text("Export saved.") }
    static var delete: String { text("Delete all data") }
    static var deleteSubtitle: String { text("Remove everything Stride stores on this device") }
    static var deleteTitle: String { text("Delete all data?") }
    static var deleteText: String {
        text(
            joining: "This deletes your runs, health data, metrics, profile, settings, Garmin key and Anthropic key ",
            "from this device. It can't be undone. Your data in Garmin Connect is not affected.")
    }
    static var deleteDemo: String { text("You are in demo mode. Exit the demo to delete your own data.") }
    static var deleteCalendar: String {
        text("Events you added to your own calendar stay there. You can delete them in your calendar app.")
    }
    static var demoLocked: String { text("You are in demo mode. Exit the demo first.") }
    static var deleteConfirm: String { text("Delete everything") }
    static var cancel: String { text("Cancel") }
    static var failed: String { text("Something went wrong. Please try again.") }
    static var syncRunning: String { text("A sync is running. Try again when it finishes.") }
    static var notDeleted: String {
        text("Stride could not delete your runs, so it deleted nothing. Please try again.")
    }

    static var restartTitle: String { text("Everything is deleted") }
    static var restartText: String {
        text("To start again, swipe Stride away in the app switcher and open it once more.")
    }
    static var unfinishedTitle: String { text("Not everything is deleted yet") }
    static var unfinishedText: String {
        text(
            joining: "Swipe Stride away in the app switcher and open it once more. It then deletes the rest. ",
            "If this page comes back, you can revoke your keys in your Garmin and Anthropic accounts.")
    }
    static var watchLeftTitle: String { text("Check your Apple Watch") }
    static var watchLeft: String {
        text("Workouts that Stride sent to your Apple Watch may still be there.")
    }
    static var okay: String { text("OK") }

    // MARK: About and licences

    static var privacy: String { text("Privacy") }
    static var privacyNote: String {
        text(
            joining: "Your data never leaves this device except to Garmin, and to Anthropic only if you ",
            "enable the coach.")
    }
    static var notMedical: String { text("Before you train") }
    static var licences: String { text("Open-source licences") }
    static var licenceLinkHint: String { text("Opens its website") }
    static var garminAttribution: String {
        text(
            joining: "Activity and health data provided by Garmin Connect. ",
            "Garmin and Garmin Connect are trademarks of Garmin Ltd. or its subsidiaries.")
    }
}

// MARK: - Words with a value in them

extension YouText {
    static func version(_ version: String) -> String { text("Stride \(version)") }

    static func unitsLabel(_ units: Units) -> String { units == .imperial ? miles : kilometres }

    @MainActor
    static func themeLabel(_ theme: ThemeChoice) -> String {
        switch theme {
        case .system:
            if UIDevice.current.userInterfaceIdiom == .pad { text("As iPad") } else { text("As phone") }
        case .light: text("Light")
        case .dark: text("Dark")
        }
    }

    /// "90 days", "180 days", "1 year".
    static func syncWindow(_ days: Int) -> String {
        days == YouSyncWindow.oneYear ? text("1 year") : text("\(days) days")
    }

    /// The profile row's title: the runner's name, or "Your profile" before one is set.
    static func profileTitle(_ profile: RunnerProfile) -> String {
        let name = profile.name.trimmingCharacters(in: .whitespaces)
        return name.isEmpty ? yourProfile : name
    }

    /// "Edit profile · Max HR 190", or the birth year without a max HR.
    static func profileSummary(_ profile: RunnerProfile) -> String {
        let fact =
            profile.maxHr.map { text("Max HR \($0)") } ?? profile.birthYear.map { text("Born \(String($0))") }
        return [editProfile, fact].compactMap { $0 }.joined(separator: " · ")
    }

    /// The unit under the hero's number.
    static func daysToGo(_ days: Int) -> String { days == 1 ? text("day to go") : text("days to go") }

    /// The race's own name, else its distance.
    static func raceTitle(_ race: GoalRace) -> String { race.name ?? raceDistance(race) }

    /// "Half marathon · Sun, 14 Mar 2027": the distance only when the title is a name.
    static func raceDetail(_ race: GoalRace, locale: Locale) -> String {
        [race.name == nil ? nil : raceDistance(race), day(race.raceDate, locale: locale)].compactMap { $0 }
            .joined(separator: " · ")
    }

    private static func raceDistance(_ race: GoalRace) -> String {
        race.customDistanceText ?? RaceLabel.text(for: race.distance)
    }

    /// A `yyyy-MM-dd` day as "Sun, 14 Mar 2027" in the phone's locale; the key itself when it does not parse.
    static func day(_ key: String, locale: Locale) -> String {
        guard let date = try? Date(key, strategy: Date.ISO8601FormatStyle().year().month().day()) else { return key }
        return Date.FormatStyle(locale: locale, timeZone: .gmt).weekday(.abbreviated).day().month(.abbreviated).year()
            .format(date)
    }

    /// "Last sync: 10 Dec at 06:31", in the phone's locale.
    static func lastSync(_ date: Date, locale: Locale, zone: TimeZone) -> String {
        let style = Date.FormatStyle(locale: locale, timeZone: zone).day().month(.abbreviated).hour().minute()
        return text("Last sync: \(style.format(date))")
    }

    /// "Morning report at 06:30".
    static func morningOn(_ minute: Int, locale: Locale) -> String {
        let style = Date.FormatStyle(locale: locale).hour().minute()
        return text("Morning report at \(style.format(YouMorningTime.date(minute)))")
    }

    static func attentionTitle(_ attention: YouAttention) -> String {
        switch attention {
        case .keyLost: text("Your Garmin key is needed again")
        case .keyRejected: text("Garmin rejected your key")
        case .keyExpired: text("Your Garmin key has expired")
        case .keyExpiring: text("Your Garmin key expires soon")
        }
    }

    static func attentionText(_ attention: YouAttention) -> String {
        switch attention {
        case .keyLost:
            text("Stride could not unlock the saved key on this device. Paste it again to go on syncing.")
        case .keyRejected, .keyExpired: text("New runs don't come in until you add a new key.")
        case .keyExpiring: text("Add a new key before it does, so your runs keep coming in.")
        }
    }
}

/// The sync windows You offers (Android `SYNC_WINDOWS`); ``SyncPreferences`` accepts 28–730 days.
enum YouSyncWindow {
    static let oneYear = 365
    static let choices = [90, 180, oneYear]
}

/// The time picker's date for a time of day stored as minutes after midnight, and back: the clock face only, on a
/// fixed day in the phone's calendar, which the picker shows in the same zone.
enum YouMorningTime {
    /// 1 January 2026, 12:00 UTC: any day works; the picker shows only the time.
    private static let reference = Date(timeIntervalSince1970: 1_767_268_800)

    static func date(_ minute: Int, calendar: Calendar = .current) -> Date {
        calendar.date(bySettingHour: minute / 60, minute: minute % 60, second: 0, of: reference) ?? reference
    }

    static func minute(of date: Date, calendar: Calendar = .current) -> Int {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
    }
}
