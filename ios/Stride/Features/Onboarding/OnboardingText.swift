import Foundation
import StrideEngine

/// The first start's words (Android feature:onboarding's strings), in `Onboarding.xcstrings`. The names of the sexes,
/// units, races and profile errors are shared with You (`ProfileLabels.swift`).
enum OnboardingText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Onboarding")
    }

    /// A long sentence: its key is split into parts only to keep the lines short.
    private static func text(joining parts: String...) -> String {
        String(localized: String.LocalizationValue(stringLiteral: parts.joined()), table: "Onboarding")
    }

    // MARK: Every step

    static var getStarted: String { text("Get started") }
    static var next: String { text("Continue") }
    static func stepOf(_ step: Int, _ count: Int) -> String { text("Step \(step) of \(count)") }

    // MARK: Welcome

    static var welcomeTitle: String { text("What to run today, and why") }
    static var welcomeSubtitle: String {
        text("Stride reads your own runs and works out your fitness, your paces and your plan.")
    }
    static var noAccount: String { text("No Stride account and no server.") }

    // MARK: About you

    static var aboutTitle: String { text("About you") }
    static var aboutSubtitle: String {
        text("Stride uses this to set your heart-rate zones and training load. It stays on this device.")
    }
    static var addHeartRates: String { text("I know my heart rates") }

    // MARK: Health check

    static var parqTitle: String { text("Health check") }
    static var parqSubtitle: String {
        text("Answer each question honestly (PAR-Q). Your answers stay on this device.")
    }
    static var answerYes: String { text("Yes") }
    static var answerNo: String { text("No") }
    /// VoiceOver's label of an answer: the answer, then its question.
    static func parqAnswer(_ answer: String, question: String) -> String { text("\(answer): \(question)") }
    static func questionsLeft(_ count: Int) -> String { text("\(count) questions left to answer") }
    static var flagTitle: String { text("See a professional first") }
    static var guidance: String {
        text(
            joining: "You answered yes to at least one question. Please talk to a doctor or another qualified ",
            "health professional before you start training or make it harder. You can still use Stride to look at ",
            "your data.")
    }
    static func flagged(_ flags: String) -> String { text("You flagged: \(flags).") }

    // MARK: Before you start

    static var disclaimerTitle: String { text("Before you start") }
    static var accept: String { text("I have read and accept this") }

    // MARK: Source

    static var sourceTitle: String { text("Where do your runs come from?") }
    static var sourceSubtitle: String {
        text("Pick one now. You connect it at the end, and can change it later in You.")
    }

    static func title(_ source: OnboardingSource) -> String {
        switch source {
        case .garmin: text("Garmin")
        case .appleHealth: text("Apple Health")
        case .files: text("FIT files")
        case .demo: text("Look around first")
        case .later: text("Not now")
        }
    }

    /// What the source brings.
    static func gives(_ source: OnboardingSource) -> String {
        switch source {
        case .garmin: text("Runs with splits and route maps, plus sleep, HRV and resting heart rate.")
        case .appleHealth:
            text(
                joining: "Runs with route maps and heart rate, plus resting heart rate, that your Apple Watch and ",
                "other apps save on this device.")
        case .files: text("Runs with splits, heart rate and route maps, from files your watch or Garmin exports.")
        case .demo: text("A demo with six months of made-up runs, to try everything.")
        case .later: text("Start empty and connect later in You.")
        }
    }

    /// What it doesn't.
    static func lacks(_ source: OnboardingSource) -> String {
        switch source {
        case .garmin: text("You create a key on Garmin's website, and a new one when it expires.")
        case .appleHealth: text("No sleep or HRV. Your device asks you first what Stride may read.")
        case .files: text("No sleep, HRV or resting heart rate, and you add each new run yourself.")
        case .demo: text("Nothing in it is about you. It goes away when you leave the demo.")
        case .later:
            text("Until then Stride knows nothing about your running, so its advice stays general.")
        }
    }

    // MARK: Goal

    static var goalTitle: String { text("What are you running for?") }
    static var goalSubtitle: String {
        text(
            joining: "A race fills in your plan for you. No race is fine too, and you can change this any time ",
            "in You.")
    }

    // MARK: The last step

    static func ready(_ name: String) -> String {
        name.isEmpty ? text("You're all set") : text("You're all set, \(name)")
    }
    static var finishDemo: String {
        text("The demo opens with a made-up runner's training. Leave it any time in You.")
    }
    /// Someone who should see a professional first is not told to make a plan.
    static func finishEmpty(_ screening: ReadinessScreening) -> String {
        guard screening.cleared else {
            return text("Stride starts empty. Connect a source in You when you're ready.")
        }
        return text(
            joining: "Stride starts empty. Connect a source in You when you're ready, or make a plan that starts ",
            "gently.")
    }
    static var connectTitle: String { text("One last thing: your runs") }

    /// What connecting `source` takes; empty for one with nothing to connect.
    static func connectHint(_ source: OnboardingSource) -> String {
        switch source {
        case .garmin:
            text(
                joining: "Connect your Garmin account with a key. The next page shows you how. Your runs then come ",
                "in on their own.")
        case .appleHealth:
            text("Choose what Stride may read from Apple Health. Your runs then come in on their own.")
        case .files: text("Choose FIT files, or a ZIP of them. You can add more any time in Progress, under Runs.")
        case .demo, .later: ""
        }
    }

    static func connect(_ source: OnboardingSource) -> String {
        switch source {
        case .garmin: text("Connect Garmin")
        case .appleHealth: text("Connect Apple Health")
        case .files: text("Choose files")
        case .demo, .later: ""
        }
    }
    static var doLater: String { text("Do this later") }
    static var openDemo: String { text("Open the demo") }
    static var tryDemo: String { text("Try the demo instead") }
    static var goToToday: String { text("Go to Today") }
    static var createPlan: String { text("Create your plan") }
    static var finishFailed: String { text("Couldn't finish setting up. Please try again.") }

    // MARK: The import

    static var importTitle: String { text("Bringing in your runs") }
    static var importTag: String { text("Importing") }
    static var starting: String { text("Waiting to start") }
    static var startingHint: String {
        text("This needs a connection. You can go on: it carries on by itself.")
    }
    static var canLeave: String { text("You can go on: this carries on by itself.") }
    static var readingHealth: String { text("Reading Apple Health") }
    static var readingFiles: String { text("Reading your files") }
    static var importFailed: String { text("The import stopped") }
    static var healthFailed: String { text("Stride couldn't read Apple Health. Please try again.") }
    static var tryAgain: String { text("Try again") }
    /// The word after the number of runs.
    static func runs(_ count: Int) -> String { count == 1 ? text("run") : text("runs") }
    static var foundTitle: String { text("Here's what we found") }
    static var foundTag: String { text("Imported") }
    static func since(_ day: String) -> String { text("Since \(day)") }
    static func foundNext(_ source: OnboardingSource?) -> String {
        source == .files ? text("Add new runs in Progress, under Runs.") : text("New runs come in by themselves.")
    }
    static var longest: String { text("Longest run") }
    static var races: String { text("Look like races") }
    static var racesHint: String { text("Check them in Progress, Records") }
    static var nothingTitle: String { text("You're connected") }
    static func nothing(_ source: OnboardingSource?) -> String {
        // HealthKit never tells whether reading was allowed.
        source == .appleHealth
            ? text(
                joining: "There are no runs yet. The next one shows up here by itself. If you expected some, check ",
                "in the Health app what Stride may read.")
            : text("There are no runs yet. The next one shows up here by itself.")
    }
}
