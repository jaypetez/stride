import Foundation

/// Calendar text for the engine's `YYYY-MM-DD` and `YYYY-MM` keys, in the reader's locale (Android formats them
/// in the UI too). Dates only: every number on the screen is the engine's.
enum FitnessDates {
    /// The day a key names, at midnight UTC.
    static func date(_ key: String) -> Date? {
        try? Date(key, strategy: Date.ISO8601FormatStyle(timeZone: .gmt).year().month().day())
    }

    /// "10 Dec" / "Dec 10".
    static func shortDate(_ key: String) -> String {
        guard let date = date(key) else { return key }
        var style = Date.FormatStyle.dateTime.day().month(.abbreviated)
        style.timeZone = .gmt
        return date.formatted(style)
    }

    /// "Jul" for `2026-07`.
    static func month(_ yearMonth: String) -> String {
        guard let date = date("\(yearMonth)-01") else { return yearMonth }
        var style = Date.FormatStyle.dateTime.month(.abbreviated)
        style.timeZone = .gmt
        return date.formatted(style)
    }

    /// The narrow weekday name of a heatmap row (row 0 is Monday).
    static func weekday(row: Int) -> String {
        let symbols = Calendar.current.veryShortWeekdaySymbols
        // The symbols start on Sunday.
        let sundayFirst = row + 1
        return symbols.indices.contains(sundayFirst) ? symbols[sundayFirst] : ""
    }
}
