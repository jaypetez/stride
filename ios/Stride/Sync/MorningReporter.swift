import Foundation
import StrideEngine
import UserNotifications

/// Local notifications for the morning report; ``SystemMorningNotifier`` is `UNUserNotificationCenter` (fakes in
/// tests).
protocol MorningNotifying: Sendable {
    /// Asks for permission to show alerts with sound; true when allowed.
    func requestAuthorization() async -> Bool
    /// Whether notifications may be shown now.
    func isAuthorized() async -> Bool
    /// Shows a notification now that opens Today when tapped.
    func post(title: String, body: String) async throws
    /// Removes the pending and delivered morning notification.
    func cancel()
}

/// The system notification centre.
struct SystemMorningNotifier: MorningNotifying {
    /// One identifier for every day's notification: a new one replaces yesterday's in Notification Centre.
    static let identifier = "org.stride.app.morningReport"
    /// The link a tap opens, through the app's deep links (`DeepLink`).
    static let link = "stride://today"
    /// The key of ``link`` in the notification's user info.
    static let linkKey = "link"

    func requestAuthorization() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    func isAuthorized() async -> Bool {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        return [.authorized, .provisional, .ephemeral].contains(status)
    }

    func post(title: String, body: String) async throws {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.userInfo = [Self.linkKey: Self.link]
        // No trigger: shown at once.
        try await UNUserNotificationCenter.current().add(
            UNNotificationRequest(identifier: Self.identifier, content: content, trigger: nil))
    }

    func cancel() {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [Self.identifier])
        center.removeDeliveredNotifications(withIdentifiers: [Self.identifier])
    }
}

/// Reads today's morning report; ``StoreMorningReportReader`` builds it from the database (fakes in tests).
protocol MorningReportReading: Sendable {
    func morningReport() throws -> MorningReport
}

/// The morning report from the stored rows, through the same Today session the Today screen builds (MVP-027): whether
/// last night's sleep is in, and every word of the notification, are the engine's (ADR 0012).
struct StoreMorningReportReader: MorningReportReading, @unchecked Sendable {
    // UnitsSetting only forwards to UserDefaults, which is thread-safe; every other member is Sendable.
    let holder: StoreHolder
    let preferences: SyncPreferences
    let units: UnitsSetting
    let clock: StrideClock

    func morningReport() throws -> MorningReport {
        try TodayLoader(
            store: holder.current, preferences: preferences, clock: clock, imperial: units.units == .imperial
        )
        .morningReport()
    }
}

/// What a morning check found (IOS-105).
enum MorningReportCheck: Equatable, Sendable {
    /// The setting is off.
    case off
    /// It is not within 3 hours after the chosen time.
    case outsideWindow
    /// Today already had its notification.
    case alreadyNotified
    /// Notifications are not allowed; nothing is posted.
    case denied
    /// Last night's sleep is not in yet (or the report could not be read): ask again later.
    case waiting
    /// The notification was posted.
    case notified
}

/// The morning check, after a sync (a background refresh, the launch or a return to the foreground): within 3 hours
/// after the chosen time, once last night's sleep is in, it posts the engine's title and body once for the day.
struct MorningReporter: Sendable {
    let setting: MorningReportSetting
    let notifier: any MorningNotifying
    let reports: any MorningReportReading
    let clock: StrideClock

    /// On, within the window and today not yet notified: a check now could post, so it is worth a sync first.
    var isDue: Bool { setting.isDue(clock: clock) }

    /// Checks the report and posts it when it is due and last night's sleep is in.
    func check() async -> MorningReportCheck {
        guard let minute = setting.chosenMinute else { return .off }
        guard MorningReportSchedule.window(containing: clock.now, minute: minute, zone: clock.zone) != nil else {
            return .outsideWindow
        }
        let previous = setting.notifiedDay
        guard previous != clock.today else { return .alreadyNotified }
        guard await notifier.isAuthorized() else { return .denied }
        guard let report = try? reports.morningReport(), report.sleepArrived else { return .waiting }
        guard setting.claim(report.date) else { return .alreadyNotified }
        do {
            try await notifier.post(title: report.title, body: report.body)
            return .notified
        } catch {
            setting.unclaim(report.date, restoring: previous)
            return .waiting
        }
    }

    /// The next refresh's earliest start after a check that found `result`.
    func earliestBegin(after result: MorningReportCheck) -> Date {
        setting.earliestBegin(clock: clock, waiting: result == .waiting)
    }

    /// The next refresh's earliest start before checking: as if still waiting while today is due.
    func earliestBegin() -> Date {
        setting.earliestBegin(clock: clock)
    }
}
