import SwiftUI

/// The app shell (IOS-023): the five top-level destinations as a tab bar on compact width
/// (iPhone, and an iPad window in Slide Over or narrowed in Stage Manager or Split View) and as
/// a `NavigationSplitView` sidebar on regular width. It follows the horizontal size class, so it
/// switches live as an iPad window resizes; the selection and every stack's path live in
/// `AppNavigation`, so nothing is lost when it does.
///
/// Screens are placeholders until each screen's own issue builds it.
struct NavigationShell: View {
    @Bindable var navigation: AppNavigation
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var columnVisibility = NavigationSplitViewVisibility.all

    var body: some View {
        if horizontalSizeClass == .compact {
            tabs
        } else {
            sidebar
        }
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
                    DestinationLabel(destination: destination, isSelected: navigation.selected == destination)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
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
            PlaceholderScreen(route: destination.route)
                .navigationDestination(for: Route.self) { route in
                    PlaceholderScreen(route: route)
                }
        }
    }
}

/// A destination's Phosphor icon and label: the fill weight when selected. The label is the
/// VoiceOver label; the icon only repeats it.
struct DestinationLabel: View {
    let destination: TopLevelDestination
    let isSelected: Bool

    var body: some View {
        Label {
            Text(destination.label)
        } icon: {
            (isSelected ? destination.selectedIcon : destination.icon).image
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
