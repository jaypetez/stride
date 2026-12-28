import Foundation

/// Today's dates for the phone's locale (Android `Format.day`, `Format.dayTime` and the plan card's weekday): calendar
/// presentation only, never a training number.
enum TodayDates {
    private static let utc = TimeZone(identifier: "UTC") ?? .gmt

    /// A `YYYY-MM-DD` day as midnight UTC, or nil when it does not parse.
    static func date(_ day: String) -> Date? {
        let parts = day.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = utc
        return calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    }

    /// "Thu 10 Dec" (en-GB) / "Thu, Dec 10" (en-US); the text itself when it is not a day.
    static func day(_ day: String, locale: Locale = .current) -> String {
        guard let date = date(day) else { return day }
        var style = Date.FormatStyle(locale: locale, timeZone: utc).weekday(.abbreviated).day().month(.abbreviated)
        style.calendar = Calendar(identifier: .gregorian)
        return date.formatted(style)
    }

    /// The weekday's full name: "Thursday".
    static func weekday(_ day: String, locale: Locale = .current) -> String {
        guard let date = date(day) else { return day }
        return date.formatted(Date.FormatStyle(locale: locale, timeZone: utc).weekday(.wide))
    }

    /// The weekday's letter: "T".
    static func letter(_ day: String, locale: Locale = .current) -> String {
        guard let date = date(day) else { return "" }
        return date.formatted(Date.FormatStyle(locale: locale, timeZone: utc).weekday(.narrow))
    }

    /// "Thu 10 Dec · 07:05" in the run's own zone (the phone's when it has none), following the phone's clock setting.
    static func dayTime(epochSec: Int64, zone: String?, locale: Locale = .current) -> String {
        let timeZone = zone.flatMap(StoreDates.zone) ?? .current
        let date = Date(timeIntervalSince1970: TimeInterval(epochSec))
        let day = date.formatted(
            Date.FormatStyle(locale: locale, timeZone: timeZone).weekday(.abbreviated).day().month(.abbreviated))
        let time = date.formatted(Date.FormatStyle(locale: locale, timeZone: timeZone).hour().minute())
        return "\(day) · \(time)"
    }
}
