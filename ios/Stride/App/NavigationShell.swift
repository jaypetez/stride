import SwiftUI

/// The app shell (IOS-023, NAV-032): the four top-level destinations as a tab bar on compact width
/// (iPhone, and an iPad window in Slide Over or narrowed in Stage Manager or Split View) and as
/// a `NavigationSplitView` sidebar on regular width. It follows the horizontal size class, so it
/// switches live as an iPad window resizes; the selection and every stack's path live in
/// `AppNavigation`, so nothing is lost when it does. On iPad the sidebar stays (docs/design/progress.md §5).
///
/// Each destination shows its screen (`DestinationScreen`). The window's navigation is in the environment for the
/// screens that keep state in it (Progress's view, `ProgressRoute`).
struct NavigationShell: View {
    @Bindable var navigation: AppNavigation
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var columnVisibility = NavigationSplitViewVisibility.all

    var body: some View {
        Group {
            if horizontalSizeClass == .compact {
                tabs
            } else {
                sidebar
            }
        }
        // Above the tab bar and the sidebar, so that turning a large iPhone keeps an open sheet and what is typed in it.
        .runFeelSheets(navigation.runFeel) { navigation.open(.home) }
        .raceWeekSheets(navigation.raceWeek)
        // Entering and leaving the demo are announced there too.
        .onChange(of: CheckInStore.app.changes.revision) {
            navigation.runFeel.forgetOtherSide()
            navigation.raceWeek.forgetOtherSide()
        }
        .environment(navigation)
    }

    private var tabs: some View {
        TabView(selection: $navigation.selected) {
            ForEach(TopLevelDestination.allCases, id: \.self) { destination in
                Tab(value: destination) {
                    stack(for: destination)
                } label: {
                    DestinationLabel(destination: destination, isSelected: navigation.selected == destination)
                }
            }
        }
        .tint(BrandColors.accentText.color)
    }

    private var sidebar: some View {
        NavigationSplitView(columnVisibility: $columnVisibility) {
            List(TopLevelDestination.allCases, id: \.self, selection: $navigation.sidebarSelection) { destination in
                NavigationLink(value: destination) {
                    DestinationLabel(
                        destination: destination,
                        isSelected: navigation.selected == destination,
                        // The tint on the selected row's grey highlight is under 4.5:1, so the
                        // label and its icon keep the body colour; the fill icon marks the selection.
                        // The row keeps the system sidebar font, which the row height is sized for:
                        // a larger brand font failed the audit's clipped-text check.
                        textColor: BrandColors.text.color
                    )
                }
                .accessibilityIdentifier(destination.navigationID)
            }
            .navigationTitle("Stride")
        } detail: {
            stack(for: navigation.selected)
                // Each destination keeps its own stack (and its scroll and state).
                .id(navigation.selected)
        }
        .navigationSplitViewStyle(.balanced)
        .tint(BrandColors.accentText.color)
    }

    private func stack(for destination: TopLevelDestination) -> some View {
        NavigationStack(path: Bindable(navigation)[dynamicMember: \.[path: destination]]) {
            DestinationScreen(route: destination.route)
                .navigationDestination(for: Route.self) { route in
                    DestinationScreen(route: route)
                }
        }
    }
}

/// A destination's Phosphor icon and label: the fill weight when selected. The label is the
/// VoiceOver label; the icon only repeats it. `textColor` pins the label's and icon's colour where
/// the container's tint would not meet text contrast (the sidebar); tabs leave it to the tab bar.
struct DestinationLabel: View {
    let destination: TopLevelDestination
    let isSelected: Bool
    var textColor: Color?

    var body: some View {
        Label {
            if let textColor {
                Text(destination.label)
                    .foregroundStyle(textColor)
                    // Never clipped by the row: the label takes the size its font needs, with
                    // room for the brand font's ascenders and descenders.
                    .fixedSize()
                    .padding(.vertical, 2)
            } else {
                Text(destination.label)
            }
        } icon: {
            if let textColor {
                (isSelected ? destination.selectedIcon : destination.icon).image
                    .foregroundStyle(textColor)
            } else {
                (isSelected ? destination.selectedIcon : destination.icon).image
            }
        }
    }
}

#Preview("Tabs") {
    NavigationShell(navigation: AppNavigation())
        .environment(\.horizontalSizeClass, .compact)
}

#Preview("Sidebar") {
    NavigationShell(navigation: AppNavigation())
        .environment(\.horizontalSizeClass, .regular)
}
