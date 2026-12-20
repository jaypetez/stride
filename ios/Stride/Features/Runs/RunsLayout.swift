import SwiftUI

/// Runs at every window size (IOS-060). On compact width, or a regular window too narrow for two panes, it is the
/// iPhone list, whose rows open each run. On regular width it is a list-detail split: the list on the left, the
/// selected run on the right (`detail`), the first run selected when the list loads. The arrow keys move the
/// selection.
struct RunsLayout<Detail: View>: View {
    let load: RunsLoad<RunsListModel>
    var title = Route.activities.title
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
                    RunsListView(load: load, title: title, onRetry: onRetry)
                }
            }
        } else {
            RunsListView(load: load, title: title, onRetry: onRetry)
        }
    }

    /// The newest run, selected when nothing is.
    private var firstRun: Int64? {
        guard case .loaded(let model) = load else { return nil }
        return model.months.first?.rows.first?.id
    }

    /// A loaded, non-empty list: loading, errors and the empty state keep the full width.
    private var hasRuns: Bool { firstRun != nil }

    private var split: some View {
        HStack(spacing: 0) {
            RunsListView(load: load, title: title, selection: $selection, onRetry: onRetry)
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
    }
}
