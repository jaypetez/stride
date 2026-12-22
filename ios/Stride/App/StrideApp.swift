import SwiftUI

/// The Stride app for iPhone and iPad (ADR 0012).
///
/// Swift here is UI, platform I/O and presentation only. Every number the app
/// shows (load, VDOT, paces, plans, predictions) and its text formatting will
/// come from the shared Kotlin engine through the `StrideEngine` facade package
/// (IOS-014), never from Swift arithmetic. See ios/README.md.
///
/// One `WindowGroup`: on iPad each window is its own scene with its own
/// navigation, saved and restored per scene (`AppRoot`).
@main
struct StrideApp: App {
    /// Garmin sync (IOS-032): on launch and in the daily background refresh; Today and You add pull-to-refresh and
    /// "Sync now" through the same controller.
    @State private var sync = AppServices.liveSync()

    init() {
        // Profiles saved by onboarding before #860 move to where the app reads them, before any screen or sync runs.
        OnboardingStore().moveLegacyProfile()
    }

    var body: some Scene {
        WindowGroup {
            AppRoot()
                // nil, following the system, unless a UI test asks for dark (IOS-061).
                .preferredColorScheme(LaunchAppearance.current)
                // Today's sync status, pull-to-refresh and "Sync now" (IOS-041).
                .environment(sync)
                // A second window's launch sync is refused by the sync lock, so every scene may ask.
                .task { _ = await sync?.syncOnLaunch() }
        }
        // ⌘1 to ⌘4 and ⌘R on a hardware keyboard (IOS-060).
        .commands { StrideCommands(sync: sync) }
        .backgroundTask(.appRefresh(BackgroundSync.taskIdentifier)) { [sync] in
            _ = await sync?.handleAppRefresh()
        }
    }
}
