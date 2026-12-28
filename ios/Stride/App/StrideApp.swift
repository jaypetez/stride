import SwiftUI
import UserNotifications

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
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // Opens the database, and before that finishes a "Delete all data" that was cut off: before anything else
        // reads or writes a preference.
        _ = AppServices.holder
        // Profiles saved by onboarding before #860 move to where the app reads them, before any screen or sync runs.
        OnboardingStore().moveLegacyProfile()
        // What the first start kept goes with its end, also when Stride was closed in between (IOS-135).
        if OnboardingStore().onboardingComplete { try? OnboardingDraftStore.app.remove() }
        // The picture of a week whose share sheet was open when the app was closed.
        try? WeekPictureFile.remove()
        // A tap on the morning report opens Today (IOS-105); set before launch finishes, so a cold launch from the
        // notification still hears about the tap.
        UNUserNotificationCenter.current().delegate = NotificationDelegate.shared
        // The morning notification and the week on the Apple Watch follow every answer about illness and pain.
        if !AppServices.isTestHost { CheckInFollower.app.start() }
    }

    var body: some Scene {
        WindowGroup {
            AppRoot()
                // The runner's theme (IOS-134), or what a UI test asks for (IOS-061).
                .windowTheme()
                // Today's sync status, pull-to-refresh and "Sync now" (IOS-041).
                .environment(sync)
                // A second window's launch sync is refused by the sync lock, so every scene may ask.
                .task { await sync?.appLaunched() }
                .task { await Self.forgetOldCheckIns() }
                .task { await Self.checkForStop() }
        }
        // Back in front in the morning: the same morning report check as at launch (IOS-105). Only while one is due,
        // and a sync already running (the launch's) refuses it.
        .onChange(of: scenePhase) { old, phase in
            if ReloadOnDataChange.reloads(from: old, to: phase) {
                Task { await sync?.checkMorningReportOnResume() }
                Task { await Self.forgetOldCheckIns() }
                Task { await Self.checkForStop() }
            }
        }
        // ⌘1 to ⌘4 and ⌘R on a hardware keyboard (IOS-060).
        .commands { StrideCommands(sync: sync) }
        .backgroundTask(.appRefresh(BackgroundSync.taskIdentifier)) { [sync] in
            _ = await sync?.handleAppRefresh()
        }
    }

    /// No workout stays on the watch while training is stopped.
    private static func checkForStop() async {
        if !AppServices.isTestHost { await CheckInFollower.app.checkForStop() }
    }

    /// Days of an illness or pain too old to count are not kept (IOS-121).
    private static func forgetOldCheckIns() async {
        let clock = AppServices.clock
        let holder = AppServices.holder
        await Task.detached {
            try? CheckInStore.app.forgetOldDays(clock: clock)
            try? CheckInStore.app.forgetOldPlanDays(clock: clock) {
                try holder?.withReal { try $0.planDayInput(clock) } ?? .bare(clock)
            }
        }.value
    }
}
