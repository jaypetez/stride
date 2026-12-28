import Foundation
import StrideEngine

/// The words of the days after the race (IOS-144), from the `AfterRace` String Catalog: the copy of Android's
/// `feature/race` strings, but for `nextWait`: the iPhone offers no goal before the gentle days are over. Every number
/// in them is engine text or a count.
enum AfterRaceText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "AfterRace")
    }

    // MARK: How it went

    static func ask(_ race: String) -> String { text("How did \(race) go?") }
    static var askUnnamed: String { text("How did your race go?") }
    static var askMessage: String { text("Your next days depend on it.") }
    static var didFinish: String { text("I finished") }
    static var didNotFinish: String { text("I did not finish") }
    static var didNotStart: String { text("I did not start") }

    static var tagFinished: String { text("Finished") }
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
    static var change: String { text("Change how it went") }
    static var wasNotFinished: String { text("I did not finish this race") }

    /// The result beside a stop, as a record: what happened and nothing to do.
    static func record(_ outcome: RaceOutcome) -> String {
        switch outcome {
        case .finished: text("You finished this race")
        case .notFinished: text("You did not finish this race")
        case .notStarted: text("You did not start this race")
        }
    }

    // MARK: The gentle days

    static var recovery: String { text("Recovery") }
    static var recoveryDone: String { text("Recovery done") }
    static func day(_ day: Int, of total: Int) -> String { text("Day \(day) of \(total)") }
    static func spoken(day: Int, of total: Int, restDays: Int) -> String {
        [text("Day \(day) of \(total)."), text("\(restDays) rest days in all.")].joined(separator: " ")
    }
    static var rest: String { text("Rest today") }
    static var held: String { text("Rest today: your body asked for it") }
    static func easy(minutes: Int) -> String { text("Rest, or an easy run of up to \(minutes) minutes") }
    static var restLetter: String { text("R") }
    static var legend: String { text("R is a rest day. A number is the longest easy run, in minutes.") }
    static func extended(days: Int) -> String { text("\(days) days longer, because you logged rough days.") }
    static var basis: String {
        text(
            """
            Based on your race distance and your usual week. Easy days after a race are a running custom, not \
            proven science. Do less if you feel tired or sore.
            """)
    }
    static var professional: String {
        text("Something you logged needs a check. Please see a doctor or physio before you run again.")
    }
    static var turnOff: String { text("I will manage this myself") }
    static var offer: String { text("Take some easy days?") }
    static var offerMessage: String {
        text("Stride can lay out gentle days after your race. It only ever makes training easier.")
    }
    static var offerNotFinished: String {
        text(
            """
            If you ran a good part of it, your legs may need the same rest as after a full race. It is up to you.
            """)
    }
    static var turnOn: String { text("Plan easy days") }
    static var tomorrow: String { text("Rest today. Your easy days start tomorrow.") }

    // MARK: What is next

    static var next: String { text("What is next?") }
    static var nextReady: String { text("Pick your next goal when it feels right.") }
    static func nextWait(_ day: String) -> String {
        text("You can pick your next goal from \(day). Until then, take it easy.")
    }
    static var nextAction: String { text("Choose my next goal") }
}
