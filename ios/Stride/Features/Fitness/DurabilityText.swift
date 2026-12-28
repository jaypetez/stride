import Foundation
import StrideEngine

/// The durability page's words around the engine's text, from the `Durability` String Catalog (Android's `durability_*`).
enum DurabilityText {
    static var title: String { durabilityString("Long-run durability") }
    static var emptyTitle: String { durabilityString("No long runs to compare yet") }
    static var reading: String { durabilityString("Reading your long runs…") }
    static var series: String { durabilityString("Lost late in the run") }
    static var compared: String { durabilityString("Runs compared") }
    static var leftOut: String { durabilityString("Runs left out") }
    static var openRun: String { durabilityString("Open the run") }

    static func word(_ direction: DurabilityPage.Direction) -> String {
        switch direction {
        case .improving: durabilityString("Holding on better")
        case .steady: durabilityString("Steady")
        case .slipping: durabilityString("Fading a little more")
        case .notEnough: durabilityString("No trend yet")
        }
    }

    static func tone(_ direction: DurabilityPage.Direction) -> MetricTone {
        direction == .improving ? .accent2 : .neutral
    }

    static func band(_ key: String) -> String {
        switch key {
        case "held": durabilityString("Held steady")
        case "faded": durabilityString("Faded")
        default: durabilityString("Faded a little")
        }
    }

    static func lateOn(_ point: DurabilityPage.Point) -> String {
        let day = FitnessDates.shortDate(point.date)
        return point.gained
            ? durabilityString("gained late in your long run on \(day)")
            : durabilityString("lost late in your long run on \(day)")
    }

    static func loss(_ point: DurabilityPage.Point) -> String {
        point.gained
            ? durabilityString("\(point.percentText)% gained late on")
            : durabilityString("\(point.percentText)% lost late on")
    }

    static func spoken(_ point: DurabilityPage.Point, _ direction: DurabilityPage.Direction) -> String {
        [ProgressText.spokenPercent(point.percentText), lateOn(point), word(direction)].joined(separator: ", ")
    }

    static func chart(runs: Int) -> String {
        runs == 1
            ? durabilityString("Pace per heartbeat lost late in 1 long run, in percent. Less is better.")
            : durabilityString("Pace per heartbeat lost late in \(runs) long runs, in percent. Less is better.")
    }

    static func leftOut(count: Int) -> String {
        count == 1
            ? durabilityString("1 long run could not be compared fairly")
            : durabilityString("\(count) long runs could not be compared fairly")
    }

    static func method(weeks: Int) -> String {
        durabilityString(
            """
            For each steady run of 75 minutes or more in the last \(weeks) weeks, Stride compares the last third with the \
            first third: how much pace you got per heartbeat, with the pace corrected for hills where height was \
            recorded. The first 10 minutes are left out as a warm-up.
            """)
    }

    static var limits: String {
        durabilityString(
            """
            Hills and heat still change this number, and so does how rested you were, so one run says little. Very hilly \
            runs are left out, and so are hot ones when Stride knows the weather. It does not change your plan.
            """)
    }

    /// The hub's tile: the last long run, and how many more a trend needs.
    static func tile(_ page: DurabilityPage) -> ExtraTile {
        guard let last = page.points.last else { return ExtraTile(.durability, name: title, empty: page.text) }
        let lastRun =
            last.gained
            ? durabilityString("gained late in your last long run")
            : durabilityString("lost late in your last long run")
        let detail =
            switch page.runsMissing {
            case ...0: lastRun
            case 1: durabilityString("\(lastRun). 1 more steady long run for a trend")
            default: durabilityString("\(lastRun). \(page.runsMissing) more steady long runs for a trend")
            }
        let status = word(page.direction)
        return ExtraTile(
            .durability,
            words: TileWords(
                name: title, value: last.percentText, unit: ProgressText.unitPercent, status: status,
                tone: tone(page.direction), detail: detail),
            spoken: [title, ProgressText.spokenPercent(last.percentText), detail, status].joined(separator: ", "),
            values: page.points.map(\.lossPct), isInverted: true)
    }
}

/// A string from the `Durability` String Catalog.
private func durabilityString(_ value: String.LocalizationValue) -> String {
    String(localized: value, table: "Durability")
}
