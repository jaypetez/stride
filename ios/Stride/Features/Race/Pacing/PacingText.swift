import Foundation
import StrideEngine

/// The words of the pacing page (IOS-142), from the `Pacing` String Catalog: the copy of Android's `feature/race`
/// strings. Every number in them is engine text or a count.
enum PacingText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Pacing")
    }

    static var title: String { text("Race pace") }
    static var over: String { text("Your race is over, so there are no splits to plan.") }

    // MARK: The target

    static var estimate: String { text("Estimate") }
    static func average(_ pace: String) -> String { text("\(pace) on average") }
    static func predicted(_ range: String) -> String { text("Your predicted finish is \(range).") }
    static var noPrediction: String { text("There is no prediction to compare it with yet.") }
    static var noTargetTitle: String { text("Pick a goal time first") }
    static var noTarget: String { text("Add a goal time to your plan and your splits show up here.") }
    static var tooHotTitle: String { text("Too hot to race for a time") }
    static var tooHot: String { text("Run by feel, walk when you need to and stay cool.") }
    static var minusShort: String { text("−1 min") }
    static var plusShort: String { text("+1 min") }
    static var minus: String { text("One minute faster") }
    static var plus: String { text("One minute slower") }
    static var useGoal: String { text("Use my goal") }
    static var usePrediction: String { text("Use the likely time") }
    static func confirmGoal(_ time: String) -> String { text("Race at \(time)?") }
    static func confirmGoalMessage(_ gap: String) -> String {
        text(
            """
            \(gap). If you start too fast, the last part of the race can get very hard. Your training paces stay \
            the same.
            """)
    }
    static var cancel: String { text("Cancel") }

    /// Which time the splits are for.
    static func pacedFor(_ target: RaceTarget, goal: String) -> String {
        switch (target.source, target.goalTooFast) {
        case (.goal, false): text("Paced for your goal.")
        case (.goal, true): text("Paced for your goal of \(goal), which is faster than your prediction.")
        case (.prediction, false): text("Paced for your likely time.")
        case (.prediction, true): text("Paced for your likely time. Your goal of \(goal) is too fast for now.")
        case (.chosen, _): text("Paced for the time you set.")
        }
    }

    // MARK: How to run it

    static var headsUp: String { text("Heads up") }
    static var strategy: String { text("How to run it") }
    static var even: String { text("Even effort") }
    static var negative: String { text("Finish faster") }
    static var evenHelp: String {
        text("The same effort all the way: a little slower uphill, a little faster downhill.")
    }
    static var negativeHelp: String { text("Hold back at the start and speed up in the second half.") }

    // MARK: The course

    static var course: String { text("The course") }
    static var courseHelp: String {
        text("Add the course file (GPX) from the race website and your splits follow the hills.")
    }
    static var pickCourse: String { text("Pick a course file") }
    static var replaceCourse: String { text("Pick another file") }
    static var removeCourse: String { text("Remove the course") }
    static var courseProblem: String { text("Course not used") }
    static var courseUnopened: String { text("Stride could not open that file. Try picking it again.") }
    static var coursePrivate: String { text("The file is read on this device and never uploaded.") }
    static func hills(_ low: String, _ high: String) -> String { text("Height from \(low) to \(high)") }
    static func paces(_ slowest: String, _ fastest: String) -> String {
        text("Planned pace from \(slowest) to \(fastest)")
    }

    // MARK: The weather

    static var weather: String { text("Weather on the day") }
    static var weatherHelp: String { text("Heat slows everyone. Add the forecast and the splits allow for it.") }
    static var addWeather: String { text("Add the forecast") }
    static var removeWeather: String { text("Remove the forecast") }
    static var temperature: String { text("Temperature") }
    static var cooler: String { text("One degree cooler") }
    static var warmer: String { text("One degree warmer") }
    static var dewPoint: String { text("Dew point") }
    static var drier: String { text("Dew point one degree lower") }
    static var moreHumid: String { text("Dew point one degree higher") }
    static var dewPointHelp: String {
        text("Weather apps list the dew point. The higher it is, the stickier the air feels.")
    }

    // MARK: The splits

    static var splits: String { text("Splits") }
    static var kilometres: String { text("Kilometres") }
    static var miles: String { text("Miles") }
    static var pace: String { text("Pace") }
    static var clock: String { text("Clock") }
    static func showAll(_ count: Int) -> String { text("Show all \(count)") }
    static var showFewer: String { text("Show fewer") }
    static var markReady: String { text("My splits are ready") }
    static var ready: String { text("Splits ready") }

    // MARK: The band

    static var band: String { text("Pace band") }
    static var bandHelp: String { text("To print, or to keep on your lock screen") }
    static var bandEstimate: String { text("An estimate, made with Stride") }
    static var sharePicture: String { text("Share picture") }
    static var shareText: String { text("Share text") }

    // MARK: Race morning

    static var form: String { text("How rested you should be") }
    static var formEstimate: String { text("An estimate for race morning") }
    static func formValue(_ status: String, _ form: String) -> String { text("\(status) (form \(form))") }
}
