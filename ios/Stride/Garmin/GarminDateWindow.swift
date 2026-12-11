import Foundation

/// A calendar day (`YYYY-MM-DD`) as Garmin's ranged endpoints take it, with no time or zone of its own.
struct GarminDay: Sendable, Hashable, Comparable, CustomStringConvertible {
    private static let style = Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day().dateSeparator(.dash)
    private static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()

    /// Midnight UTC of the day.
    private let midnight: Date

    /// Parses `YYYY-MM-DD`; nil for anything else.
    init?(_ text: String) {
        guard let date = try? Date(text, strategy: Self.style), date.formatted(Self.style) == text else { return nil }
        midnight = date
    }

    private init(midnight: Date) {
        self.midnight = midnight
    }

    /// The day `count` days later (earlier when negative).
    func adding(days count: Int) -> GarminDay {
        // A UTC calendar has no daylight saving gaps, so adding days never fails.
        GarminDay(midnight: Self.calendar.date(byAdding: .day, value: count, to: midnight) ?? midnight)
    }

    var description: String { midnight.formatted(Self.style) }

    static func < (lhs: GarminDay, rhs: GarminDay) -> Bool { lhs.midnight < rhs.midnight }
}

/// An inclusive range of days, one request's worth.
struct GarminDateWindow: Sendable, Equatable {
    let start: GarminDay
    let end: GarminDay

    /// Splits `start...end` (inclusive) into windows of at most `maxDays` days, newest first, so a backfill fetches
    /// recent data before old data (Android's `dateWindows`, MVP-008). Empty when `end` is before `start`.
    static func split(from start: GarminDay, to end: GarminDay, maxDays: Int) -> [GarminDateWindow] {
        precondition(maxDays >= 1, "maxDays must be >= 1")
        var windows: [GarminDateWindow] = []
        var windowEnd = end
        while windowEnd >= start {
            let windowStart = max(start, windowEnd.adding(days: 1 - maxDays))
            windows.append(GarminDateWindow(start: windowStart, end: windowEnd))
            windowEnd = windowStart.adding(days: -1)
        }
        return windows
    }
}
