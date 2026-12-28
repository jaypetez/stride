import Foundation

/// The calendar export's words (IOS-049), from the `PlanExport` String Catalog: Android's `plan_add_to_calendar`
/// strings plus the EventKit flow's. The menu holds more than the export, so it has Android's `plan_more` as its name.
/// Session text inside the events is engine text, never these.
enum PlanExportText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "PlanExport")
    }

    static var menu: String { text("More plan actions") }
    static var share: String { text("Share calendar file") }
    static var addToCalendar: String { text("Add to a calendar…") }
    static var preview: String { text("Stride training plan") }
    static var chooseTitle: String { text("Add the plan to which calendar?") }
    static var chooseMessage: String {
        text("Each session becomes an all-day event. Adding the plan again replaces the sessions Stride added before.")
    }
    static var cancel: String { text("Cancel") }
    static var noCalendars: String { text("There is no calendar Stride can add events to.") }
    static var deniedTitle: String { text("Calendar access is off") }
    static var deniedMessage: String {
        text(
            """
            Stride can only add the sessions with access to your calendars. Turn it on in Settings, or share the \
            calendar file instead.
            """)
    }
    static var openSettings: String { text("Open Settings") }
    static var addedTitle: String { text("Added to your calendar") }
    static func added(_ count: Int, calendar: String) -> String {
        text("Added \(count) sessions to \(calendar).")
    }
    static var failedTitle: String { text("Couldn't add the plan") }
    static var failedMessage: String { text("Couldn't export the plan to your calendar.") }
    static var okay: String { text("OK") }
}
