import StrideEngine
import SwiftUI

/// The Progress hub (docs/design/progress.md §2; Android `ProgressHubScreen`): the importing note while the history
/// backfill is running, the hero with fitness, fatigue and form, then this week in one line and the other metrics
/// in four groups, each a heading over its tiles. Groups and tiles never reorder or hide: a metric without data shows its empty tile.
struct ProgressHubView: View {
    let model: ProgressModel
    /// This week, running load and durability, which load beside the metrics.
    let review: ReviewLoader<HubReview>
    let action: MetricTileAction
    /// Marks the metric whose page is shown beside the hub.
    var showsSelection = false

    var body: some View {
        GeometryReader { proxy in
            hub(width: ProgressPage.contentWidth(proxy.size.width))
        }
    }

    private func hub(width: CGFloat) -> some View {
        FloodlitPage {
            if model.importingHistory {
                Text(ProgressText.importingHistory)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.updatesFrequently)
            }
            FitnessHero(model: model, action: action, showsSelection: showsSelection)
            WeekCard(text: review.weekText)
            ForEach(model.groups) { group in
                VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                    SectionHeader(ProgressText.group(group.group))
                        .accessibilityIdentifier(ProgressID.group(group.group))
                    ProgressTileGrid(
                        tiles: group.tiles, model: model, action: action, width: width,
                        showsSelection: showsSelection, extra: review.tile(in: group.group))
                }
            }
        }
        // On the scroll view, as a container: an identifier on a view that is not one is handed down to every child,
        // and the tiles would lose theirs. Beside a metric page (iPad) the hub keeps it; on iPhone the hub is the
        // screen's only element and takes the screen's identifier instead (the UI tests look in the screen there).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ProgressID.hub)
    }
}

/// Page metrics shared by the hub and the metric pages (points, not training numbers).
enum ProgressPage {
    /// How wide the column of a ``FloodlitPage`` in a view of `width` is.
    static func contentWidth(_ width: CGFloat) -> CGFloat {
        max(min(width - FloodlitSpacing.screen * 2, FitnessLayout.maxContentWidth), 0)
    }
}
