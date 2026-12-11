import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum RootViewID {
    static let placeholder = "root.placeholder"
}

/// The first screen: a placeholder until the real navigation lands
/// (`NavigationSplitView` on iPad, `TabView` on compact width).
///
/// It shows no engine data: screens get their numbers and text from the
/// `StrideEngine` facade (IOS-014) once it exists.
struct RootView: View {
    var body: some View {
        NavigationStack {
            ContentUnavailableView {
                Label("Stride", systemImage: "figure.run")
            } description: {
                Text("Your running coach is on its way to iPhone and iPad.")
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(RootViewID.placeholder)
            .navigationTitle("Stride")
        }
    }
}

#Preview {
    RootView()
}
