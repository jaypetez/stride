import SwiftUI

/// Reloads a screen when what it shows may have changed while it stayed on screen: a sync succeeded or a FIT import
/// finished (#922), the app came back to the foreground or the day changed, so a screen built for yesterday is built
/// again for today (#923), or the runner answered "How do you feel?" in this window or in another one, so that no pace
/// of before a stop stays on a screen. `.task` only reloads when the screen appears, and none of these makes it appear.
struct ReloadOnDataChange: ViewModifier {
    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(ImportCenter.self) private var imports: ImportCenter?
    @Environment(\.scenePhase) private var scenePhase
    var checkIns = CheckInStore.app
    let reload: @MainActor () async -> Void

    func body(content: Content) -> some View {
        content
            .onChange(of: sync?.progress) { _, progress in
                if case .succeeded? = progress {
                    Task { await reload() }
                }
            }
            .onChange(of: imports?.finishedImports) {
                Task { await reload() }
            }
            .onChange(of: checkIns.changes.revision) {
                Task { await reload() }
            }
            .onChange(of: scenePhase) { old, phase in
                if Self.reloads(from: old, to: phase) {
                    Task { await reload() }
                }
            }
            // Midnight (and a time zone or clock change) while the app is open; iOS queues it while suspended.
            .onReceive(NotificationCenter.default.publisher(for: Self.dayChanged)) { _ in
                Task { await reload() }
            }
    }

    private static let dayChanged = UIApplication.significantTimeChangeNotification

    /// The app is back in front: a resumed app may have been suspended since an earlier day.
    static func reloads(from old: ScenePhase, to phase: ScenePhase) -> Bool {
        phase == .active && old != .active
    }
}

extension View {
    /// Calls `reload` after a sync succeeds, a FIT import finishes, the check-in answer changes, the app returns to the
    /// foreground or the day changes; pair it with `.task` for the first load.
    func reloadsOnDataChange(_ reload: @escaping @MainActor () async -> Void) -> some View {
        modifier(ReloadOnDataChange(reload: reload))
    }
}
