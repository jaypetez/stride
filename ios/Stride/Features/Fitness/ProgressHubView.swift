import StrideEngine
import SwiftUI

/// The Progress hub (docs/design/progress.md §2): the importing note when the history backfill is running, then the
/// four groups in a fixed order, each a heading over its tiles. Groups and tiles never reorder or hide: a metric
/// without data shows its empty tile.
struct ProgressHubView: View {
    let model: ProgressModel
    let action: MetricTileAction
    /// Marks the tile whose page is shown beside the hub.
    var showsSelection = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        GeometryReader { proxy in
            hub(width: proxy.size.width)
        }
    }

    private func hub(width: CGFloat) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if model.importingHistory {
                    Text(ProgressText.importingHistory)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.textMuted.color)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, Spacing.step3)
                        .accessibilityAddTraits(.updatesFrequently)
                }
                ForEach(model.groups) { group in
                    ProgressGroupHeading(text: ProgressText.group(group.group))
                        .accessibilityIdentifier(ProgressID.group(group.group))
                    ProgressTileGrid(oneColumn: dynamicTypeSize.isAccessibilitySize) {
                        ForEach(group.tiles, id: \.id) { tile in
                            MetricTileControl(
                                tile: tile, formatter: model.formatter, action: action,
                                isSelected: showsSelection && model.selected == tile.id)
                        }
                    }
                }
            }
            .padding(.horizontal, ProgressPage.sidePadding(width: width))
            .padding(.bottom, Spacing.step7)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        // On the scroll view, as a container: an identifier on a view that is not one is handed down to every child,
        // and the tiles would lose theirs. Beside a metric page (iPad) the hub keeps it; on iPhone the hub is the
        // screen's only element and takes the screen's identifier instead (the UI tests look in the screen there).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ProgressID.hub)
    }
}

/// A group or section heading: a heading for assistive technology.
struct ProgressGroupHeading: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(BrandColors.textMuted.color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, Spacing.step7)
            .padding(.bottom, Spacing.step3)
            .accessibilityAddTraits(.isHeader)
    }
}

/// Page metrics shared by the hub and the metric pages (points, not training numbers).
enum ProgressPage {
    /// Side padding: 16 pt on a phone-width column, 24 from 600 up.
    static func sidePadding(width: CGFloat) -> CGFloat {
        width < ProgressTileGrid.mediumWidth ? Spacing.step5 : Spacing.step7
    }
}
