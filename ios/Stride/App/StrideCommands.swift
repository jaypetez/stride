import SwiftUI

/// The focused window's navigation, for the keyboard commands (IOS-060). Each window's shell publishes its own, so a
/// shortcut acts on the window in front.
struct FocusedNavigationKey: FocusedValueKey {
    typealias Value = AppNavigation
}

extension FocusedValues {
    var navigation: AppNavigation? {
        get { self[FocusedNavigationKey.self] }
        set { self[FocusedNavigationKey.self] = newValue }
    }
}

/// The keyboard shortcuts (IOS-060), listed in iPadOS's ⌘-hold overlay and menu bar: ⌘1 to ⌘4 open the four
/// destinations in the focused window, ⌘R syncs now. Arrow keys move through the Runs list and the Plan agenda,
/// which are selectable lists.
struct StrideCommands: Commands {
    let sync: SyncController?
    @FocusedValue(\.navigation) private var navigation: AppNavigation?

    var body: some Commands {
        CommandMenu("Go") {
            ForEach(TopLevelDestination.allCases, id: \.self) { destination in
                Button(destination.label) {
                    navigation?.selected = destination
                }
                .keyboardShortcut(KeyEquivalent(destination.shortcutKey), modifiers: .command)
                .disabled(navigation == nil)
            }
            Divider()
            Button("Sync now") {
                guard let sync, sync.maySync else { return }
                Task { _ = await sync.syncNow() }
            }
            .keyboardShortcut("r", modifiers: .command)
            // No window to act on is also the first start, which syncs only from its own buttons (IOS-135).
            .disabled(navigation == nil || sync == nil || sync?.progress.isRunning == true)
        }
    }
}
