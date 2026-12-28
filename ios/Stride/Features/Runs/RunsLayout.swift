import SwiftUI

/// Runs at every window size (IOS-060). On compact width, or a regular window too narrow for two panes, it is the
/// iPhone list, whose rows open each run. On regular width it is a list-detail split: the list on the left, the
/// selected run on the right (`detail`), the first run selected when the list loads. The arrow keys move the
/// selection.
struct RunsLayout<Detail: View>: View {
    let load: RunsLoad<RunsListModel>
    var title = Route.activities.title
    /// The picked filter's key.
    @Binding var filter: String
    @Binding var selection: Int64?
    var onRetry: () -> Void = {}
    @ViewBuilder let detail: (Int64) -> Detail
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        if sizeClass == .regular, hasRuns {
            GeometryReader { geometry in
                if WideLayout.splits(sizeClass, width: geometry.size.width) {
                    split
                } else {
                    list
                }
            }
        } else {
            list
        }
    }

    private var list: some View {
        RunsListView(load: load, title: title, filter: $filter, onRetry: onRetry)
    }

    /// The newest run of the filter, selected when nothing is. A selected run stays open when a filter hides its row.
    private var firstRun: Int64? {
        guard case .loaded(let model) = load else { return nil }
        return model.filter(filter)?.months.first?.rows.first?.id
    }

    /// The selected run is no longer among the activities, whatever the filter: after the demo began or ended.
    private var selectionIsGone: Bool {
        guard case .loaded(let model) = load, let selection else { return false }
        return !model.rows.contains { $0.id == selection }
    }

    /// A loaded, non-empty list: loading, errors and the empty state keep the full width.
    private var hasRuns: Bool { firstRun != nil }

    private var split: some View {
        HStack(spacing: 0) {
            RunsListView(load: load, title: title, filter: $filter, selection: $selection, onRetry: onRetry)
                .frame(width: WideLayout.listWidth)
            Divider()
            Group {
                if let shown = selection ?? firstRun {
                    detail(shown)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .onChange(of: firstRun, initial: true) { _, first in
            if selection == nil {
                selection = first
            }
        }
        .onChange(of: selectionIsGone, initial: true) { _, isGone in
            if isGone {
                selection = firstRun
            }
        }
    }
}
