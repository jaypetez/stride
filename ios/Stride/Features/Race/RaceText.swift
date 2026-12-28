import Foundation
import StrideEngine

/// The race page's words (IOS-141), from the `Race` String Catalog: the copy of Android's `feature/race` strings. Every
/// number in them is engine text or a count.
enum RaceText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Race")
    }

    static var title: String { text("Your race") }
    static var loading: String { text("Loading your race…") }
    static var tag: String { text("Race") }
    static var tagWeek: String { text("Race week") }
    static var tagFinished: String { text("Finished") }
    static var raceDay: String { text("Race day") }
    static var noneYet: String { text("None yet") }
    static var kept: String { text("Everything you set up for your race is kept.") }

    static var noneTitle: String { text("No race yet") }
    static var noneMessage: String {
        text(
            """
            Make a plan for a race and this page shows how you are getting on, what is left to do, and how \
            to pace and fuel the day.
            """)
    }
    static var noneBuild: String {
        text("Your plan builds fitness without a race. Start a race plan when you have a date in mind.")
    }
    static var makePlan: String { text("Make a plan") }
    static var openPlan: String { text("Open my plan") }

    // MARK: A check-in holds the race

    static var holdStopTitle: String { text("Do not race while you are recovering.") }
    static func holdStopMessage(_ day: String) -> String {
        text(
            """
            Your recovery days run until the end of \(day), and your race is inside them. Racing now can \
            make things worse. Ask a professional before you race.
            """)
    }
    static func holdNoticeTitle(_ day: String) -> String { text("Recovery days until the end of \(day)") }
    static var holdNotice: String {
        text("Your race comes after these recovery days. Fuel practice waits until they are over.")
    }

    // MARK: Before the race

    static func daysUnit(_ days: Int) -> String { days == 1 ? text("day to go") : text("days to go") }
    static var openPacing: String { text("Plan my pace") }
    static var openWeek: String { text("Open race week") }
    static var openDay: String { text("Open race day") }
    static func goal(_ time: String) -> String { text("Goal \(time)") }
    static var goalNone: String { text("No goal time") }
    static func goalPace(_ pace: String) -> String { text("\(pace) on average") }
    static var predictionLabel: String { text("You could finish in") }
    static func predictionSpoken(_ range: String) -> String { text("You could finish in \(range)") }
    static var predictionNone: String { text("Too early to predict a finish time.") }
    static var predictionHelp: String {
        text("A recent race, a time trial or a few more weeks of running gives Stride something to go on.")
    }
    static var goodDay: String { text("Good day") }
    static var hardDay: String { text("Hard day") }
    static var buildTitle: String { text("Your build so far") }
    static var longest: String { text("Longest run done") }
    static var longerRuns: String { text("Longer long runs") }
    static var marathonPace: String { text("At marathon pace") }
    static var fuelPractice: String { text("Fuel practice") }
    static func practice(_ done: Int, of total: Int) -> String { text("\(done) of \(total) runs") }
    static var taper: String { text("Taper") }
    static func taperWeek(_ week: Int) -> String { text("Week \(week)") }
    static var todoTitle: String { text("What still needs doing") }
    static func todoCount(_ done: Int, of total: Int) -> String { text("\(done) of \(total) done") }
    static var worthKnowing: String { text("Worth knowing") }
    static var estimateNote: String {
        text("Finish times are estimates from your own runs. They never change your training paces by themselves.")
    }

    // MARK: After the race

    static var overTitle: String { text("Your race is over") }
    static func finished(_ race: String) -> String { text("Congratulations, you finished \(race)!") }
    static var finishedUnnamed: String { text("Congratulations, you finished!") }
    static var ownTime: String { text("From your own run. The official time may differ a little.") }
    static var finishWaiting: String { text("Your time shows here once the run is on this device.") }
    static var notFinishedTitle: String { text("Not every race goes to plan") }
    static var notFinishedMessage: String {
        text("Stopping can be the right call. Take the time you need before you decide what is next.")
    }
    static var notStartedTitle: String { text("Another day, then") }
    static var notStartedMessage: String {
        text("The training you did still counts. Pick a new date when you are ready.")
    }
    static var nextTitle: String { text("What is next?") }
    static var nextReady: String { text("Pick your next goal when it feels right.") }
    static var nextAction: String { text("Choose my next goal") }
}
