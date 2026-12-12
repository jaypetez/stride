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
    /// Garmin sync (IOS-032): on launch, on pull-to-refresh and in the daily background refresh.
    @State private var sync = AppServices.liveSync()

    var body: some Scene {
        WindowGroup {
            AppRoot()
        }
        .backgroundTask(.appRefresh(BackgroundSync.taskIdentifier)) { [sync] in
            _ = await sync?.handleAppRefresh()
        }
    }
}
