import SwiftUI

@testable import Stride

/// How a page is drawn for its picture when it has links: without a navigation stack around it a `NavigationLink` is
/// switched off, and its row or button is grey.
enum PageInStack {
    /// Room for the navigation bar, which can keep its place above a page while it is hidden. The end of the page has
    /// to be in the picture.
    static let barHeight: CGFloat = 120
}

extension View {
    /// The page at the top of a navigation stack without its bar. Make the picture `PageInStack.barHeight` higher.
    func inNavigationStack() -> some View {
        NavigationStack {
            frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                .background(FloodlitColors.background.color)
                .toolbar(.hidden, for: .navigationBar)
        }
        .ignoresSafeArea()
    }
}
