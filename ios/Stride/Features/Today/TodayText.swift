import Foundation
import StrideEngine

/// Today's words (IOS-120), from the `Today` String Catalog (`Today.xcstrings`): the copy of Android's
/// `feature/today` strings, in plain words and sentence case. Every number in them is engine text; dates are printed
/// for the phone's locale by ``TodayDates``.
enum TodayText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Today")
    }

    // MARK: Screen

    static var title: String { text("Today") }
    static var loading: String { text("Loading your training…") }
    static var emptyTitle: String { text("No runs yet") }
    static var emptyMessage: String { text("Pull down to sync from Garmin, or try the demo from You.") }
    static var syncNow: String { text("Sync now") }
    static var loadErrorTitle: String { text("Couldn't load this screen") }
    static var loadErrorMessage: String {
        text("Stride couldn't read your data. It is still on this device; try again.")
    }
    static var tryAgain: String { text("Try again") }
    static func syncing(_ phase: String) -> String { text("Syncing · \(phase)…") }
    static func syncing(_ phase: String, step: Int, of total: Int) -> String {
        text("Syncing · \(phase) · \(step)/\(total)")
    }
    static var checkConnection: String { text("Check the Garmin connection") }

    static func week(_ number: Int, of count: Int) -> String { text("Week \(number) of \(count)") }
    static func daysToRace(_ days: Int) -> String { text("\(days) days to race") }
    static var raceDay: String { text("Race day") }
    static var noRacing: String { text("No racing today") }

    // MARK: Hero

    static var tagChanged: String { text("Changed") }
    static var tagDone: String { text("Done") }
    static var tagSkipped: String { text("Skipped") }
    static var tagNext: String { text("Next run") }
    static var tagSuggested: String { text("Suggested") }
    static var tagStop: String { text("Stop") }
    static func done(_ title: String) -> String { text("\(title), done") }
    static var skippedMessage: String { text("You skipped this one. Your plan carries on, no catching up.") }
    static func about(_ time: String) -> String { text("About \(time)") }
    static func about(_ time: String, at pace: String) -> String { text("About \(time) at \(pace)") }
    static func about(_ time: String, with work: String, at pace: String) -> String {
        text("About \(time), with \(work) at \(pace)")
    }
    static func at(_ pace: String) -> String { text("At \(pace)") }
    static func also(_ session: String) -> String { text("Also today: \(session)") }
    static func planned(_ session: String) -> String { text("Planned: \(session)") }
    static func why(_ rationale: String) -> String { text("Why: \(rationale)") }
    static var openSession: String { text("See the session") }
    static var openRun: String { text("See the run") }
    static var openPlan: String { text("See the plan") }
    static var waitingTitle: String { text("Working out today's session") }
    static var waitingMessage: String { text("One moment. Your plan is safe.") }
    static var rest: String { text("Rest") }
    static var restTitle: String { text("No running today") }
    static var restMessage: String {
        text("Rest is when training turns into fitness. Sleep, eat, and enjoy it.")
    }
    static var noneTitle: String { text("Nothing to suggest yet") }
    static var noneMessage: String {
        text("Record or import a few runs and Stride suggests the next one here.")
    }

    // MARK: Did a run replace the session?

    static var replacedTitle: String { text("Did this replace today's session?") }
    static func replaced(_ distance: String, planned: String) -> String {
        text("You ran \(distance) today. Planned: \(planned).")
    }
    static func replaced(planned: String) -> String { text("You ran today. Planned: \(planned).") }
    static var replacedYes: String { text("Yes, mark it done") }
    static var replacedNo: String { text("No, still to do") }

    // MARK: Stops

    static var notWorkedOutTitle: String { text("No training shown today") }
    static var planUnreadableTitle: String { text("Your plan can't be read") }
    static var planUnreadableMessage: String {
        text("It is kept safe on this device. Stride shows no training until it can read the plan again.")
    }

    // MARK: Adjust

    static var adjust: String { text("Adjust") }
    static var adjustTitle: String { text("Adjust today") }
    static var adjustSession: String { text("Open the session") }
    static var adjustSessionHint: String { text("Mark it done, skip it or send it to your watch") }
    static var adjustCheckIn: String { text("Something feels off") }
    static var adjustPlan: String { text("Change the plan") }
    static var adjustPlanHint: String { text("Days, goal and race") }
    static var adjustOpenPlan: String { text("Open the plan") }
    static var adjustOpenPlanHint: String { text("Mark it done or skip it, re-plan, or send it to your watch") }
    static var close: String { text("Close") }

    // MARK: Readiness

    static func readiness(_ verdict: ReadinessScreenModel.Verdict) -> String {
        switch verdict {
        case .ready: text("Ready to go")
        case .watch: text("Take care today")
        case .ease: text("Go easy today")
        case .unknown: text("Getting to know you")
        }
    }
    /// The card's title on a day a check-in leaves no running.
    static var readinessRest: String { text("Rest today") }
    static var readinessNormal: String { text("Your signals look normal.") }
    static var readinessWaiting: String { text("Waiting for today's reading") }
    static func learning(_ progress: String) -> String { text("Learning, \(progress)") }
    static func status(_ word: String, normal: String) -> String { text("\(word), normal \(normal)") }
    static var noReading: String { text("No reading") }
    static var openReadiness: String { text("See what this means") }

    static func signal(_ signal: ReadinessSignalModel.Signal) -> String {
        switch signal {
        case .restingHr: restingHr
        case .hrv: text("HRV, 7 days")
        case .sleep: sleep
        case .load: text("Recent load")
        case .selfReport: text("How you feel")
        }
    }

    // MARK: Help

    static var checkIn: String { text("Something off?") }
    /// Until the check-in asks about pain and energy too (IOS-121).
    static var checkInHint: String { text("Illness, pain or no energy") }
    static var askCoach: String { text("Ask the coach") }
    static var askCoachHint: String { text("About your training") }

    // MARK: Week

    static var thisWeek: String { text("This week") }
    static func lastWeek(_ distance: String) -> String { text("Last week: \(distance)") }
    static func progress(_ done: String, of planned: String) -> String { text("\(done) of \(planned)") }
    static func mark(_ day: String, _ word: String) -> String { text("\(day): \(word)") }
    static func mark(_ day: TodayWeekDay) -> String {
        switch day.mark {
        case .done: text("done")
        case .partial: text("partly done")
        case .missed: text("missed")
        case .skipped: text("skipped")
        case .planned where day.isHard: text("hard session planned")
        case .planned: text("planned")
        case .rest: text("rest")
        }
    }

    // MARK: Last run

    static var lastRun: String { text("Last run") }
    static var time: String { text("Time") }
    static var distance: String { text("Distance") }
    static var pace: String { text("Pace") }
    static var openRunHint: String { text("Opens the run") }

    // MARK: Body

    static func body(_ day: String) -> String { text("Your body · \(day)") }
    static var restingHr: String { text("Resting HR") }
    static var bpm: String { text("bpm") }
    static var hrv: String { text("HRV") }
    static var milliseconds: String { text("ms") }
    static var sleep: String { text("Sleep") }
    static func sleepScore(_ value: String) -> String { text("Score \(value)") }
    static var bodyBattery: String { text("Body Battery") }
    static func bodyBatteryLow(_ low: String) -> String { text("Low \(low)") }
    static var stress: String { text("Stress") }
    static var average: String { text("avg") }
    static var notIn: String { text("Not in yet") }
    static func notIn(last: String, day: String) -> String { text("Not in yet. Last: \(last), \(day)") }
    static var openTrendHint: String { text("Opens the trend") }
}
