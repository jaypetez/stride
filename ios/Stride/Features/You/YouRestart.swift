import Observation
import SwiftUI

/// Why Stride must be closed and opened again after "Delete all data".
enum RestartReason: Sendable {
    /// Everything is gone, but there is no database to go on with: the next launch makes one (#1284).
    case deleted
    /// Something could not be deleted yet: the next launch does it.
    case unfinished
}

/// What "Delete all data" left to say, over the whole app: its own page goes with the preferences.
@MainActor
@Observable
final class RestartNotice {
    static let shared = RestartNotice()

    /// Until the next launch no page could keep anything.
    private(set) var reason: RestartReason?
    var showsWatch = false

    func show(_ left: WipeLeftovers) {
        if let restart = left.restart { reason = restart }
        if left.watch { showsWatch = true }
    }
}

/// Shown instead of the whole app while a ``RestartNotice`` has a reason. It has no button: an iOS app does not close
/// itself.
struct YouRestartScreen: View {
    let reason: RestartReason

    var body: some View {
        FloodlitPage {
            EmptyState(
                title: reason == .deleted ? YouText.restartTitle : YouText.unfinishedTitle,
                message: reason == .deleted ? YouText.restartText : YouText.unfinishedText,
                icon: .system("arrow.clockwise"))
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("screen.restart")
    }
}
