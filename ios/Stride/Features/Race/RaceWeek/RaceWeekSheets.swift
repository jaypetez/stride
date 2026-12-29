import Observation
import StrideEngine
import SwiftUI

/// The forms of race week and race day in one window: which is open, and what is typed in it. `AppNavigation` holds it,
/// so a turned phone or a resized window, which swap the tab bar for the sidebar, keep it.
@MainActor
@Observable
final class RaceWeekSheets {
    enum Form: Identifiable, Equatable {
        /// `item` nil: a new one of the runner's own.
        case item(RaceChecklistItem?)
        case startTime
        /// The warning signs to stop for.
        case signs([String])

        var id: String {
            switch self {
            case .item(let item): "item.\(item?.id ?? "")"
            case .startTime: "startTime"
            case .signs: "signs"
            }
        }
    }

    /// Nil closes it; the sheet's swipe does so too.
    var form: Form?
    var text = ""
    var daysBefore = 1
    /// The first day of race week, counted back from the race.
    private(set) var firstDay = 1
    /// The start time as the picker has it: its hour and minute in UTC (``RaceTimes``).
    var time = RaceTimes.usual
    /// Race day keeps the screen on until the runner says no.
    var keepsScreenOn = true
    private(set) var isSaving = false
    private(set) var failed = false
    /// Goes up with each form that was saved.
    private(set) var saves = 0
    private var raceDate = ""
    @ObservationIgnored private var mode: StoreMode?
    @ObservationIgnored private let context: PlanContext

    init(context: PlanContext = .live) {
        self.context = context
    }

    /// Opens the words and the day of `item`, or of a new one.
    func edit(_ item: RaceChecklistItem?, of week: RaceWeekModel.Week) {
        text = item.map(RaceWeekText.wording) ?? ""
        daysBefore = item?.daysBefore ?? 1
        firstDay = week.days.map(\.daysBefore).max() ?? daysBefore
        open(.item(item), raceDate: week.raceDate)
    }

    /// Opens the start time at the one there is.
    func pickTime(_ current: String?, raceDate: String) {
        time = current.flatMap(RaceTimes.date) ?? RaceTimes.usual
        open(.startTime, raceDate: raceDate)
    }

    func showSigns(_ signs: [String]) { form = .signs(signs) }

    private func open(_ form: Form, raceDate: String) {
        self.raceDate = raceDate
        mode = context.store()?.mode
        failed = false
        self.form = form
    }

    /// Nothing typed stays: after a stop, and after "Delete all data".
    func close() {
        form = nil
        text = ""
    }

    /// The same once the demo is entered or left: its race is another one.
    func forgetOtherSide() {
        guard form != nil, let mode, context.store()?.mode != mode else { return }
        close()
    }

    /// What Save would do; nil while there is nothing to save.
    var edit: RaceWeekEdit? {
        switch form {
        case .item(let item):
            guard !text.allSatisfy(\.isWhitespace) else { return nil }
            guard let item else { return .add(text: text, daysBefore: daysBefore) }
            // Unchanged words of the app stay its own, so that they follow the phone's language.
            let unchanged = item.text == nil && text == RaceWeekText.wording(item)
            return .reword(item: item.id, text: unchanged ? nil : text, daysBefore: daysBefore)
        case .startTime: return .startTime(RaceTimes.key(time))
        case .signs, nil: return nil
        }
    }

    /// Saves and closes; the form stays open with what was typed when that fails.
    func save(_ edit: RaceWeekEdit?) async {
        guard let edit, !isSaving, let form else { return }
        let (context, raceDate) = (context, raceDate)
        isSaving = true
        failed = false
        let saved = await Task.detached { (try? edit.save(raceDate: raceDate, context: context)) != nil }.value
        isSaving = false
        failed = !saved
        guard saved else { return }
        saves += 1
        if self.form == form {
            close()
        }
    }
}

/// A start time, "09:30", as the engine keeps it (HH:mm), as the picker needs it and as the phone writes it.
/// Presentation only.
enum RaceTimes {
    /// Where the picker opens before there is a start time.
    static let usual = date("09:00") ?? .distantPast

    private static let strategy = Date.ISO8601FormatStyle(timeZone: .gmt)

    /// The time on 1 January 2026 in UTC, any day does; nil when it cannot be read.
    static func date(_ key: String) -> Date? {
        // "25:99" is read as a time of the next day.
        let date = try? Date("2026-01-01T\(key):00Z", strategy: strategy)
        return date.flatMap { self.key($0) == key ? $0 : nil }
    }

    static func key(_ date: Date) -> String {
        date.formatted(Date.VerbatimFormatStyle.hourAndMinute)
    }

    /// "9:30" or "9:30 AM", as the phone shows times; nil without one, or when it cannot be read.
    static func text(_ key: String?, locale: Locale = .autoupdatingCurrent) -> String? {
        guard let key, let date = date(key) else { return nil }
        return Date.FormatStyle(date: .omitted, time: .shortened, locale: locale, timeZone: .gmt).format(date)
    }
}

extension Date.VerbatimFormatStyle {
    /// HH:mm in UTC, with the digits the engine reads whatever the phone's language.
    fileprivate static var hourAndMinute: Date.VerbatimFormatStyle {
        Date.VerbatimFormatStyle(
            format: """
                \(hour: .twoDigits(clock: .twentyFourHour, hourCycle: .zeroBased)):\(minute: .twoDigits)
                """,
            locale: Locale(identifier: "en_US_POSIX"), timeZone: .gmt, calendar: Calendar(identifier: .gregorian))
    }
}

extension View {
    /// The forms of race week for the whole window: put it above everything that changes with the size.
    func raceWeekSheets(_ sheets: RaceWeekSheets) -> some View { modifier(RaceWeekSheetHost(sheets: sheets)) }
}

private struct RaceWeekSheetHost: ViewModifier {
    @Bindable var sheets: RaceWeekSheets

    func body(content: Content) -> some View {
        content.sheet(item: $sheets.form) { form in
            switch form {
            case .item(let item): RaceItemSheet(item: item, sheets: sheets)
            case .startTime: RaceStartTimeSheet(sheets: sheets)
            case .signs(let signs): RaceSignsSheet(signs: signs, onClose: sheets.close)
            }
        }
        .onChange(of: sheets.failed) { _, failed in
            if failed { AccessibilityNotification.Announcement(RaceWeekText.notSaved).post() }
        }
    }
}
