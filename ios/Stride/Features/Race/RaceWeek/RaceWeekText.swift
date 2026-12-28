import Foundation
import StrideEngine

/// The words of race week and race day (IOS-143), from the `RaceWeek` String Catalog: the copy of Android's
/// `feature/race` strings. Every number in them is engine text or a count.
enum RaceWeekText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "RaceWeek")
    }

    static var title: String { text("Race week") }
    static func weekStarts(_ day: String) -> String {
        text("Race week starts \(day). You can tick things off early.")
    }
    static var notMedical: String {
        text("General information, not medical advice. Stop and get help if you feel unwell.")
    }
    static var cancel: String { text("Cancel") }
    static var close: String { text("Close") }
    static var save: String { text("Save") }
    static var notSaved: String { text("That was not saved") }
    static var notSavedText: String { text("Nothing changed. Try again.") }

    static var overTitle: String { text("This race is over") }
    static var overMessage: String { text("See how it went and what to do next.") }
    static var overAction: String { text("Open your race") }

    // MARK: On the day

    static var details: String { text("On the day") }
    static var startTime: String { text("Start time") }
    static var localTime: String { text("In the local time of the race.") }
    static var set: String { text("Set") }
    static var pace: String { text("Race pace") }
    static var byFeel: String { text("By feel") }
    static var tooHot: String { text("Run by feel, walk when you need to and stay cool.") }
    static var fuel: String { text("Fuel") }
    static func grams(_ grams: Int) -> String { text("\(grams) g") }

    /// "1:45:00 · 4:59 /km · Your goal".
    static func pacingLine(_ pacing: RaceDayModel, target: RaceTarget?) -> String {
        guard !pacing.byEffort else { return byFeel }
        return [pacing.targetText, pacing.averagePaceText, source(target, pacing: pacing)].joined(separator: " · ")
    }

    /// Which time is paced for: a goal that is too fast is never used without saying so.
    static func source(_ target: RaceTarget?, pacing: RaceDayModel) -> String {
        let source =
            switch (target?.source, target?.goalTooFast) {
            case (.goal, true): text("Your goal, faster than your prediction")
            case (.goal, _): text("Your goal")
            case (.prediction, _): text("Your likely time")
            case (.chosen, _), (nil, _): text("The time you set")
            }
        return pacing.targetText == pacing.goalText ? source : text("\(source), slowed for the heat")
    }

    // MARK: The days

    static func today(_ day: String) -> String { text("Today, \(day)") }
    static func raceDay(_ day: String) -> String { text("Race day, \(day)") }
    static func changed(_ planned: String) -> String { text("Changed for today. Your plan had: \(planned).") }
    static var overdue: String { text("Still open") }

    /// The steps of a session with more to it than one steady run: "Warm-up: 3.2 km easy".
    static func steps(_ session: SessionModel) -> [String] {
        guard session.steps.contains(where: { $0.repeat > 1 }) || session.steps.dropFirst().first != nil else {
            return []
        }
        return session.steps.map(step)
    }

    /// "4 times: 800 m comfortably hard, 4:12 /km, then 2 min slow jog".
    private static func step(_ step: SessionStepModel) -> String {
        let parts = step.parts.map { part in
            ["\(part.amountText) \(part.effort)", part.paceText].compactMap { $0 }.joined(separator: ", ")
        }
        let line = parts.dropFirst().reduce(parts.first ?? "") { text("\($0), then \($1)") }
        let name = step.repeat > 1 ? times(step.repeat) : step.parts.first?.name ?? ""
        return text("\(name): \(line)")
    }

    private static func times(_ count: Int) -> String { text("\(count) times") }

    // MARK: The checklist

    static var add: String { text("Add your own") }
    static var edit: String { text("Change this item") }
    static func editItem(_ item: String) -> String { text("Change: \(item)") }
    static var itemLabel: String { text("What to do") }
    static var when: String { text("When") }
    static func daysBefore(_ days: Int) -> String { days == 0 ? text("Race day") : text("\(days) days before") }
    static var remove: String { text("Remove from my list") }
    static var removeTitle: String { text("Remove this from your list?") }
    static var removeConfirm: String { text("Remove") }

    /// The runner's wording, else the app's for an item of the engine's list.
    static func wording(_ item: RaceChecklistItem) -> String { item.text ?? wording(id: item.id) ?? item.id }

    /// Nil for an item the app has no words for.
    static func wording(id: String) -> String? { words[id].map { text(String.LocalizationValue($0)) } }

    private static let words: [String: String] = [
        "race_details": "Check the start time, place and bag drop",
        "travel": "Book travel and a place to stay",
        "pace_plan": "Set your race pace",
        "kit_check": "Try on everything you will wear",
        "fuel_stock": "Buy the fuel you have practised with",
        "forecast": "Look at the weather forecast",
        "familiar_food": "Eat food you know, nothing new",
        "sleep": "Get an early night",
        "bib": "Collect your race number",
        "lay_out_kit": "Lay out your kit and pin on your number",
        "charge_watch": "Charge your watch and phone",
        "alarm": "Set two alarms",
        "breakfast": "Eat your usual breakfast",
        "pack_fuel": "Pack your fuel",
        "drink_to_thirst": "Drink when you are thirsty, not more",
        "feel_well": "Check that you feel well. If you are ill, do not race.",
        "start_easy": "Start slower than feels right",
    ]

    // MARK: Race day

    static var signsButton: String { text("When to stop") }
    static var signsTitle: String { text("When to stop") }
    static var signsLead: String { text("Stop and get help if you have any of these.") }
    static var signsMore: String {
        text("If something feels seriously wrong, stop and get help, even if it is not listed.")
    }
    static var notSet: String { text("Not set") }
    static var setTime: String { text("Set the start time") }
    static var changeTime: String { text("Change the start time") }
    static func startsIn(_ time: String) -> String { text("Starts in \(time), at") }
    static var target: String { text("Aim for") }
    static func passAt(_ split: RaceDaySplit) -> String { text("Pass \(split.label) \(unit(split)) at") }
    static var startCalm: String { text("Start calm. It should feel easy.") }
    static var firstFuel: String { text("First fuel at") }
    static func minute(_ minute: Int) -> String { StrideEngine.shared.raceMinute(minute) }
    static func servings(_ intake: FuelIntake) -> String {
        intake.servings == 1 ? intake.name : text("\(intake.servings) x \(intake.name)")
    }
    static var start: String { text("I have started") }
    static var elapsed: String { text("Race clock") }
    static func pacingFor(_ time: String, _ source: String) -> String { text("Pacing for \(time). \(source).") }
    static var nextFuel: String { text("Next fuel in") }
    static func fuelAt(_ fuel: String, _ time: String) -> String { text("\(fuel), at \(time)") }
    static func nextSplit(_ split: RaceDaySplit) -> String { text("Plan for \(split.label) \(unit(split))") }
    static var finish: String { text("I have finished") }
    static var finishAsk: String { text("Have you finished your race?") }
    static var finishMessage: String {
        text("Your race clock ends here. You can change your answer on your race page.")
    }
    static var stopped: String { text("I did not finish") }
    static var askTitle: String { text("How did your race go?") }
    static var clockStopped: String { text("Your race clock has stopped.") }
    static var correct: String { text("Correct the start time") }
    static func correctMessage(_ elapsed: String) -> String {
        text("The clock shows \(elapsed). A new start time replaces it.")
    }
    static var correctStopped: String {
        text("The clock has stopped. A new start time replaces the one you have.")
    }
    static var correctType: String { text("Type the start time") }
    static func correctPlanned(_ time: String) -> String { text("Use the planned start, \(time)") }
    static var startAgain: String { text("Start again from 0:00") }
    static var screenOn: String { text("Keep the screen on") }
    static var notLive: String {
        text("This is your plan on a clock. Stride does not follow where you are and does not coach you live.")
    }

    /// "km" or "mi" from the engine's "4:59 /km", so that the label follows the splits' own unit.
    private static func unit(_ split: RaceDaySplit) -> String {
        split.paceText.split(separator: "/").last.map(String.init) ?? ""
    }
}
