import SwiftUI

/// The Stride app for iPhone and iPad (ADR 0012).
///
/// Swift here is UI, platform I/O and presentation only. Every number the app
/// shows (load, VDOT, paces, plans, predictions) and its text formatting will
/// come from the shared Kotlin engine through the `StrideEngine` facade package
/// (IOS-014), never from Swift arithmetic. See ios/README.md.
@main
struct StrideApp: App {
    var body: some Scene {
        WindowGroup {
            RootView()
        }
    }
}
