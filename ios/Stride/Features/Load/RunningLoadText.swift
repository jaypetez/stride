import Foundation
import StrideEngine

/// The running-load page's words around the engine's text, from the `Load` String Catalog (Android's `running_load_*`).
enum RunningLoadText {
    static var title: String { loadString("Running load") }
    static func ofTotal(_ total: String) -> String { loadString("of \(total) total in 7 days") }
    static func ofTotalThatWeek(_ total: String) -> String { loadString("of \(total) total that week") }
    static var running: String { loadString("Running") }
    static var allSports: String { loadString("All sports") }
    static func chart(weeks: Int) -> String {
        weeks == 1
            ? loadString("Training load of 1 week, running and all sports.")
            : loadString("Training load of the last \(weeks) weeks, running and all sports.")
    }
    static func ratio(_ ratio: String, word: String) -> String {
        loadString("Your running this week is \(ratio) times what you have been used to: \(word).")
    }
    static var noRatio: String { loadString("Not enough weeks of running yet to compare this week with your usual.") }
    static var spikeTitle: String { loadString("Longest run this week") }
    static var noSpike: String { loadString("No big jump") }
    static var noSpikeMeans: String {
        loadString("No run of the last 7 days was much longer than your longest of the 30 days before it.")
    }
    static var notConverted: String {
        loadString(
            """
            Sports are never converted into each other: no ride counts as some kilometres of running. Three or more days \
            of other sports instead of running count as a break from running, so your plan eases you back in.
            """)
    }
    static var emptyTitle: String { loadString("No running load yet") }
    static func dates(_ from: String, _ until: String) -> String {
        loadString("\(FitnessDates.shortDate(from)) – \(FitnessDates.shortDate(until))")
    }

    /// This week's running against the usual, when the engine has enough weeks to say.
    static func ratio(_ page: RunningLoadPage) -> String {
        guard let ratio = page.ratioText, let word = page.headline?.statusWord else { return noRatio }
        return self.ratio(ratio, word: word.lowercased())
    }

    /// The hub's tile.
    static func tile(_ tile: RunningLoadTile) -> ExtraTile {
        guard let now = tile.headline else {
            return ExtraTile(.runningLoad, name: title, empty: tile.emptyText ?? emptyTitle)
        }
        let detail = ofTotal(now.totalText)
        return ExtraTile(
            .runningLoad,
            words: TileWords(
                name: title, value: now.valueText, status: now.statusWord, tone: now.tone, detail: detail),
            spoken: [title, now.valueText, now.statusWord, detail].compactMap { $0 }.joined(separator: ", "),
            values: tile.weeks)
    }
}

/// What the running-load page's headline says: the last 7 days, or the week picked on the chart.
struct RunningLoadHeadlineWords: Equatable {
    let value: String
    let status: String?
    let tone: MetricTone
    let detail: String

    init(_ now: RunningLoadHeadline, week: RunningLoadWeek?) {
        if let week {
            value = week.runningText
            status = RunningLoadText.dates(week.from, week.to)
            tone = .neutral
            detail = RunningLoadText.ofTotalThatWeek(week.totalText)
        } else {
            value = now.valueText
            status = now.statusWord
            tone = now.tone
            detail = RunningLoadText.ofTotal(now.totalText)
        }
    }

    var spoken: String { [RunningLoadText.title, value, status, detail].compactMap { $0 }.joined(separator: ", ") }
}

/// A string from the `Load` String Catalog.
private func loadString(_ value: String.LocalizationValue) -> String {
    String(localized: value, table: "Load")
}
