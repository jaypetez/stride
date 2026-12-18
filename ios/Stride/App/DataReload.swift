import SwiftUI

/// Reloads a screen when the stored data changed while it stayed on screen: a sync succeeded or a FIT import
/// finished (#922). `.task` only reloads when the screen appears, and neither of these makes it appear again.
struct ReloadOnDataChange: ViewModifier {
    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(ImportCenter.self) private var imports: ImportCenter?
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
    }
}

extension View {
    /// Calls `reload` after a sync succeeds or a FIT import finishes; pair it with `.task` for the first load.
    func reloadsOnDataChange(_ reload: @escaping @MainActor () async -> Void) -> some View {
        modifier(ReloadOnDataChange(reload: reload))
    }
}
