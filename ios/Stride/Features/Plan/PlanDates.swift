import Foundation

/// The plan's dates for the phone's locale (Android `Format.day`, `weekday`, `shortDate`). The engine works in
/// YYYY-MM-DD day keys; these only print them (and turn the date picker's choice back into a key), in UTC so a key
/// is always the same calendar day. Presentation only: no date maths.
enum PlanDates {
    private static let keyStyle = Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day()

    private static var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }

    /// The start of a day key in UTC, for the date picker; nil when it is not a day key.
    static func date(fromKey key: String) -> Date? {
        try? Date(String(key.prefix(10)), strategy: keyStyle)
    }

    /// The day key of a date picked in UTC.
    static func key(from date: Date) -> String {
        date.formatted(keyStyle)
    }

    private static func style(_ locale: Locale) -> Date.FormatStyle {
        Date.FormatStyle(locale: locale, calendar: Self.calendar, timeZone: .gmt)
    }

    /// "Sun 1 Nov" (en-GB) or "Sun, Nov 1" (en-US).
    static func day(_ key: String, locale: Locale = .autoupdatingCurrent) -> String {
        guard let parsed = Self.date(fromKey: key) else { return key }
        return style(locale).weekday(.abbreviated).day().month(.abbreviated).format(parsed)
    }

    /// "Sun 1 Nov 2026" (en-GB) or "Sun, Nov 1, 2026" (en-US).
    static func dayWithYear(_ key: String, locale: Locale = .autoupdatingCurrent) -> String {
        guard let parsed = Self.date(fromKey: key) else { return key }
        return style(locale).weekday(.abbreviated).day().month(.abbreviated).year().format(parsed)
    }

    /// "Sun".
    static func weekday(_ key: String, locale: Locale = .autoupdatingCurrent) -> String {
        guard let parsed = Self.date(fromKey: key) else { return key }
        return style(locale).weekday(.abbreviated).format(parsed)
    }

    /// "1 Nov" (en-GB) or "Nov 1" (en-US).
    static func shortDate(_ key: String, locale: Locale = .autoupdatingCurrent) -> String {
        guard let parsed = Self.date(fromKey: key) else { return key }
        return style(locale).day().month(.abbreviated).format(parsed)
    }

    /// The short name of an ISO weekday (1 Monday ... 7 Sunday), "Mon".
    static func weekdayName(isoDay: Int, locale: Locale = .autoupdatingCurrent) -> String {
        var localized = Self.calendar
        localized.locale = locale
        let symbols = localized.shortWeekdaySymbols
        return symbols[isoDay % symbols.count]
    }

    /// The full name of an ISO weekday, "Monday", for VoiceOver.
    static func fullWeekdayName(isoDay: Int, locale: Locale = .autoupdatingCurrent) -> String {
        var localized = Self.calendar
        localized.locale = locale
        let symbols = localized.weekdaySymbols
        return symbols[isoDay % symbols.count]
    }
}
