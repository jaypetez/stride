import Foundation
import Synchronization

/// The Morning report setting (IOS-105, Android MVP-028): whether Stride syncs from a chosen morning time and posts
/// "your morning report is ready", the time (minutes after local midnight, 06:30 until changed), and the last day it
/// notified, so a day never gets two notifications. Plain preferences in `UserDefaults`, like the units and the route
/// trim; "Delete all data" empties them, which turns it off. Tests pass their own suite.
struct MorningReportSetting: @unchecked Sendable {
    // UserDefaults is thread-safe; the struct only forwards to it.
    static let onKey = "morning_report_on"
    static let minuteKey = "morning_report_minute"
    static let notifiedDayKey = "morning_report_notified_day"

    /// 06:30, in minutes after midnight.
    static let defaultMinuteOfDay = 6 * 60 + 30
    static let minutesPerDay = 24 * 60

    var defaults: UserDefaults = .standard

    /// Off until the user turns it on (and allows notifications).
    var isOn: Bool {
        get { defaults.bool(forKey: Self.onKey) }
        nonmutating set { defaults.set(newValue, forKey: Self.onKey) }
    }

    /// The chosen time, in minutes after local midnight; anything out of range reads as 06:30.
    var minuteOfDay: Int {
        get {
            guard let minute = defaults.object(forKey: Self.minuteKey) as? Int, Self.isValid(minute) else {
                return Self.defaultMinuteOfDay
            }
            return minute
        }
        nonmutating set {
            defaults.set(Self.isValid(newValue) ? newValue : Self.defaultMinuteOfDay, forKey: Self.minuteKey)
        }
    }

    /// The local day (`YYYY-MM-DD`) that last had a notification.
    var notifiedDay: String? {
        get { defaults.string(forKey: Self.notifiedDayKey) }
        nonmutating set { defaults.set(newValue, forKey: Self.notifiedDayKey) }
    }

    /// The process's one lock on ``notifiedDay``: the launch check and a background refresh may run at once.
    private static let claimLock = Mutex(())

    /// Records `day` as notified; false when it already was, so only one caller posts for a day.
    func claim(_ day: String) -> Bool {
        Self.claimLock.withLock { _ in
            guard notifiedDay != day else { return false }
            notifiedDay = day
            return true
        }
    }

    /// Gives `day` back after its notification could not be posted, unless another day was claimed since.
    func unclaim(_ day: String, restoring previous: String?) {
        Self.claimLock.withLock { _ in
            if notifiedDay == day {
                notifiedDay = previous
            }
        }
    }

    private static func isValid(_ minute: Int) -> Bool {
        (0..<minutesPerDay).contains(minute)
    }
}

extension MorningReportSetting {
    /// The chosen time while the setting is on.
    var chosenMinute: Int? { isOn ? minuteOfDay : nil }

    /// On, within 3 hours after the chosen time, and today not yet notified: worth asking for the report again soon.
    func isDue(clock: StrideClock) -> Bool {
        guard let minute = chosenMinute, notifiedDay != clock.today else { return false }
        return MorningReportSchedule.window(containing: clock.now, minute: minute, zone: clock.zone) != nil
    }

    /// The next background refresh's earliest start: the daily one while off; while on, 30 minutes later when
    /// `waiting` (nil: while today is still due), else the next morning.
    func earliestBegin(clock: StrideClock, waiting: Bool? = nil) -> Date {
        MorningReportSchedule.earliestBegin(
            now: clock.now, minute: chosenMinute, zone: clock.zone, waiting: waiting ?? isDue(clock: clock))
    }
}

/// When the morning refreshes are asked for (IOS-105): pure date arithmetic on the local calendar, so a time stays
/// the same wall-clock time across midnight and daylight-saving changes. iOS still decides when a refresh runs; these
/// are only the earliest starts the app asks for.
enum MorningReportSchedule {
    /// A refresh before last night's sleep is in asks again this much later.
    static let retryInterval: TimeInterval = 30 * 60
    /// For this long after the chosen time.
    static let window: TimeInterval = 3 * 60 * 60

    private static func calendar(_ zone: TimeZone) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        return calendar
    }

    /// The chosen time on the local day of `date`. A time a daylight-saving jump skips is the first one after it; a
    /// time that happens twice is the first.
    static func occurrence(onDayOf date: Date, minute: Int, zone: TimeZone) -> Date? {
        calendar(zone).date(
            bySettingHour: minute / 60, minute: minute % 60, second: 0, of: date, matchingPolicy: .nextTime,
            repeatedTimePolicy: .first, direction: .forward)
    }

    /// The chosen time on the local day `days` after the day of `date`.
    private static func occurrence(daysAfter days: Int, of date: Date, minute: Int, zone: TimeZone) -> Date? {
        let calendar = calendar(zone)
        let noon = calendar.date(bySettingHour: 12, minute: 0, second: 0, of: date) ?? date
        guard let day = calendar.date(byAdding: .day, value: days, to: noon) else { return nil }
        return occurrence(onDayOf: day, minute: minute, zone: zone)
    }

    /// The first time after `now` that the clock shows the chosen time: today's when it is still ahead, else
    /// tomorrow's.
    static func nextOccurrence(after now: Date, minute: Int, zone: TimeZone) -> Date {
        if let today = occurrence(onDayOf: now, minute: minute, zone: zone), today > now {
            return today
        }
        return occurrence(daysAfter: 1, of: now, minute: minute, zone: zone)
            ?? now.addingTimeInterval(BackgroundSync.interval)
    }

    /// The latest chosen time at or before `now`: today's once it has passed, else yesterday's.
    static func lastOccurrence(atOrBefore now: Date, minute: Int, zone: TimeZone) -> Date? {
        if let today = occurrence(onDayOf: now, minute: minute, zone: zone), today <= now {
            return today
        }
        return occurrence(daysAfter: -1, of: now, minute: minute, zone: zone)
    }

    /// The morning window `now` is in: from the chosen time to 3 hours after it. Nil outside it.
    static func window(containing now: Date, minute: Int, zone: TimeZone) -> ClosedRange<Date>? {
        guard let start = lastOccurrence(atOrBefore: now, minute: minute, zone: zone) else { return nil }
        let end = start.addingTimeInterval(window)
        return now <= end ? start...end : nil
    }

    /// Whether a report may be posted at `now`: any time from the chosen time to the end of that day, however late iOS
    /// runs the refresh, and in the window that a late evening time carries past midnight.
    static func canPost(at now: Date, minute: Int, zone: TimeZone) -> Bool {
        if let today = occurrence(onDayOf: now, minute: minute, zone: zone), today <= now {
            return true
        }
        return window(containing: now, minute: minute, zone: zone) != nil
    }

    /// The next refresh's earliest start. Off (`minute` nil): a day after `now`, the normal daily sync. On: 30 minutes
    /// later while the report is `waiting` for last night's sleep and that retry is still in the window, else the
    /// next morning.
    static func earliestBegin(now: Date, minute: Int?, zone: TimeZone, waiting: Bool) -> Date {
        guard let minute else { return now.addingTimeInterval(BackgroundSync.interval) }
        let retry = now.addingTimeInterval(retryInterval)
        if waiting, let window = window(containing: now, minute: minute, zone: zone), retry <= window.upperBound {
            return retry
        }
        return nextOccurrence(after: now, minute: minute, zone: zone)
    }
}
