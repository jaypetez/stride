import Foundation

/// The Today widget's and the Siri answer's own words (IOS-092), from the `Widgets` String Catalog. Every number in
/// them is engine text.
enum WidgetText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Widgets")
    }

    static var today: String { text("Today") }
    static func todayInWeek(_ week: Int) -> String { text("Today · Week \(week)") }
    static var suggested: String { text("Suggested") }
    static var restDay: String { text("Rest day") }
    static var restMessage: String { text("Nothing to run today. Recovery is training too.") }
    static var done: String { text("Already run today") }
    static var paused: String { text("Coaching paused") }
    static var pausedMessage: String { text("Open Stride to see why.") }
    static var nothingPlanned: String { text("Nothing planned yet") }
    static var nothingPlannedMessage: String { text("Open Stride to sync your runs or make a plan.") }
    static var stale: String { text("Open Stride for today's run") }
    static var staleMessage: String { text("This was yesterday's plan.") }
    static func changed(_ planned: String) -> String { text("Changed from \(planned)") }
    static func weekProgress(_ done: String, of planned: String) -> String { text("\(done) of \(planned)") }
    static func weekDone(_ done: String) -> String { text("\(done) this week") }
    static func inlineRun(_ title: String) -> String { text("Run: \(title)") }

    // MARK: Widget gallery

    static var widgetName: String { text("Today's run") }
    static var widgetDescription: String {
        text("Today's planned session, its pace and your week so far.")
    }

    // MARK: Siri and Shortcuts

    static var noAnswer: String { text("Open Stride once so it can tell you today's run.") }
}
