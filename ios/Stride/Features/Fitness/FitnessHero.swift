import StrideEngine
import SwiftUI

/// The hub's hero (Android `FitnessHero`): what fitness, fatigue and form say today in one sentence, their last three
/// months in one chart, and the three numbers, each opening its page. Picking a day on the chart moves the numbers to
/// it; the sentence stays today's. On a day a check-in rests the sentence gives no advice.
struct FitnessHero: View {
    let model: ProgressModel
    let action: MetricTileAction
    /// Marks the number whose page is shown beside the hub.
    var showsSelection = false
    @State private var scrubber: ChartScrubber

    init(
        model: ProgressModel, action: MetricTileAction, showsSelection: Bool = false,
        scrubber: ChartScrubber = ChartScrubber()
    ) {
        self.model = model
        self.action = action
        self.showsSelection = showsSelection
        _scrubber = State(initialValue: scrubber)
    }

    var body: some View {
        if let form = model.tile(.form) {
            let meaning = HeroText.meaning(form.statusKey, resting: model.isResting)
            StrideHero(
                tone: Self.tone(form.statusKey, hasMeaning: meaning != nil),
                tag: meaning == nil ? nil : ProgressText.today, title: meaning?.title ?? HeroText.empty,
                supporting: meaning?.sentence ?? model.formatter.tileText(form).empty
            ) {
                if model.season.count > 1 {
                    SeasonChart(season: model.season, formatter: model.formatter, scrubber: scrubber)
                        .accessibilityIdentifier(ProgressID.heroChart)
                }
                HeroStats(model: model, action: action, showsSelection: showsSelection, scrubber: scrubber)
            }
            // The days have moved on: what was picked is another day now.
            .onChange(of: model.season) {
                scrubber.index = nil
            }
        }
    }

    static func tone(_ statusKey: String?, hasMeaning: Bool) -> HeroTone {
        guard hasMeaning else { return .calm }
        return statusKey == "overreaching" ? .caution : .go
    }
}

/// Fitness, fatigue and form next to each other. Only this and the chart read the scrubber.
private struct HeroStats: View {
    let model: ProgressModel
    let action: MetricTileAction
    let showsSelection: Bool
    let scrubber: ChartScrubber

    var body: some View {
        let day = scrubber.picked(of: model.season.count).map { model.season[$0] }
        SideBySide(spacing: FloodlitSpacing.small) {
            ForEach(model.heroTiles, id: \.id) { tile in
                HeroStat(
                    words: HeroStatWords(tile: tile, day: day, formatter: model.formatter), action: action,
                    isSelected: showsSelection && model.selected == tile.id)
            }
        }
    }
}

/// What one of the hero's numbers says: today's, or those of a picked day.
struct HeroStatWords: Equatable {
    let id: MetricId
    let name: String
    let value: String
    /// Today's status word.
    let status: String?
    /// The word belongs to today, so it steps back while another day is picked.
    let showsStatus: Bool
    let spoken: String

    /// Instead of a value there is not.
    static let noValue = "–"

    init(tile: MetricTile, day: SeasonPoint?, formatter: MetricFormatter) {
        let today = formatter.tileText(tile)
        id = tile.id
        name = today.name
        status = today.status
        showsStatus = day == nil
        if let day {
            let picked = formatter.value(tile.id, day.value(of: tile.id))
            value = picked.text
            spoken = [today.name, picked.spoken, FitnessDates.shortDate(day.date)].joined(separator: ", ")
        } else {
            value = today.value?.text ?? Self.noValue
            spoken = today.spoken
        }
    }
}

extension SeasonPoint {
    /// This day's value of one of the hero's metrics.
    func value(of id: MetricId) -> Double {
        switch id {
        case .fitness: fitness
        case .fatigue: fatigue
        default: form
        }
    }
}

/// One number of the hero, to press: how the chart draws it, its name, the value and today's word.
private struct HeroStat: View {
    let words: HeroStatWords
    let action: MetricTileAction
    let isSelected: Bool

    /// Darkens the gradient, so white text only gets easier to read.
    private static let fill = Color.black.opacity(0.24)

    var body: some View {
        MetricControl(id: words.id, spoken: words.spoken, action: action, isSelected: isSelected) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                // Over the name: beside a metric page on the iPad three numbers have no room for both in one line.
                SeasonLineKey(id: words.id)
                Text(words.name)
                    .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.onHeroMuted.color)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                HeroNumber(value: words.value, size: .metric, animatesChanges: false)
                Text(words.status ?? " ")
                    .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.onHero.color)
                    .multilineTextAlignment(.leading)
                    .opacity(words.showsStatus ? 1 : 0)
            }
            .padding(FloodlitSpacing.medium)
            .frame(maxWidth: .infinity, minHeight: Spacing.step10, alignment: .topLeading)
            .ownHeight()
            .rowHeight()
            .background(Self.fill, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            .overlay {
                if isSelected {
                    RoundedRectangle(cornerRadius: FloodlitRadius.medium)
                        .strokeBorder(FloodlitColors.onHero.color, lineWidth: 2)
                }
            }
        }
    }
}
