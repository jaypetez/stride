import Observation
import SwiftUI

/// Whether the app must be closed and opened again (#1284): its database could not be opened at launch and "Delete all
/// data" has deleted the files. The next launch makes a new database; until then no page could keep anything.
@MainActor
@Observable
final class RestartNotice {
    static let shared = RestartNotice()

    var isNeeded = false
}

/// Shown instead of the whole app while a ``RestartNotice`` is up. It has no button: an iOS app does not close itself.
struct YouRestartScreen: View {
    var body: some View {
        FloodlitPage {
            EmptyState(
                title: YouText.restartTitle, message: YouText.restartText, icon: .system("arrow.clockwise"))
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("screen.restart")
    }
}
