import SwiftUI

/// The Progress destination (NAV-032): the screen on the window's Progress view, kept in `AppNavigation` so it
/// survives switching tabs and a relaunch, and set by `stride://progress/...` links. Without a window's navigation
/// (previews) it keeps the view itself.
struct ProgressRoute: View {
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var fallback = ProgressSection.overview

    var body: some View {
        if let navigation {
            ProgressScreen(section: Bindable(navigation).progressSection)
        } else {
            ProgressScreen(section: $fallback)
        }
    }
}

/// Progress (NAV-032, docs/design/progress.md §4 and §5; Android's Progress tab): the Overview / Runs / Records switch
/// under the title, over the metric hub (the Fitness screen, NAV-031), the runs list (Runs, IOS-042) or races and
/// personal records (IOS-043). Each view keeps its own screen identifier (`screen.fitness`, `screen.runs`,
/// `screen.races`) inside `screen.progress`. Pushed pages (a metric, a run) don't show the switch.
struct ProgressScreen: View {
    @Binding var section: ProgressSection

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .safeAreaInset(edge: .top, spacing: 0) {
                ProgressSwitch(section: $section)
                    .padding(.horizontal, Spacing.step5)
                    .padding(.vertical, Spacing.step3)
                    .frame(maxWidth: FitnessLayout.maxContentWidth)
                    .frame(maxWidth: .infinity)
                    .background(background.color)
            }
            .background(background.color.ignoresSafeArea())
            .navigationTitle(Route.progress.title)
            .navigationBarTitleDisplayMode(.inline)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.progress.screenID)
    }

    /// Runs and Records are not redesigned yet; the bar is the colour of the page under it.
    private var background: ColorToken {
        section == .overview ? FloodlitColors.background : BrandColors.background
    }

    @ViewBuilder private var content: some View {
        switch section {
        case .overview:
            FitnessRoute(title: Route.progress.title)
        case .runs:
            RunsScreen(title: Route.progress.title)
        case .records:
            RacesScreen(title: Route.progress.title)
        }
    }
}

/// The Progress switch: Overview, Runs and Records as one `FloodlitSwitch` labelled "Progress view", each segment
/// `progress.segment.<view>`.
struct ProgressSwitch: View {
    @Binding var section: ProgressSection

    var body: some View {
        FloodlitSwitch(
            segments: ProgressSection.allCases.map { view in
                SwitchSegment(value: view, label: ProgressText.section(view), id: view.segmentID)
            },
            selected: section, groupLabel: ProgressText.switchLabel
        ) { selected in
            section = selected
        }
        .accessibilityIdentifier(ProgressID.progressSwitch)
    }
}

#Preview("Progress") {
    NavigationStack {
        ProgressRoute()
    }
}
