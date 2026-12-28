import Foundation
import StrideEngine
import WidgetKit

/// Keeps the Today widget's snapshot current (IOS-092): builds the engine's `TodayWidget` from the database through
/// the same day the Today screen shows, writes it to the app group as JSON and asks WidgetKit to reload.
/// The app calls it after each sync (in the foreground and in the background refresh), after the plan screen loads
/// (a new plan, a re-plan, an undo or a mark), when it comes back to the foreground and when the day changes. The
/// widget only reads the file; it never opens the database.
struct TodayWidgetPublisher: Sendable {
    /// Today's snapshot from the database (blocking).
    let snapshot: @Sendable () throws -> TodayWidget
    /// What to show when that fails: no session (``TodayLoader/unreadWidget(_:mode:clock:engine:)``).
    let unread: @Sendable () throws -> TodayWidget
    let file: TodaySnapshotFile
    /// Reloads the widget's timelines.
    var reload: @Sendable () -> Void = { WidgetCenter.shared.reloadAllTimelines() }
    /// Whether the runner has finished the first start. Before that Stride suggests no run (IOS-135): the health
    /// questions and the disclaimer may still be open.
    var isReady: @Sendable () -> Bool = { true }

    /// What a publish did.
    enum Outcome: Equatable, Sendable {
        /// The snapshot changed: written, and the widget reloaded.
        case written
        /// The file already holds this snapshot: nothing to do.
        case unchanged
        /// There is nothing to show or the file could not be written: the old snapshot is gone.
        case failed
        /// The first start is not finished: nothing written, and an older snapshot removed.
        case withheld
    }

    /// Builds today's snapshot and writes it when it changed. Blocking: call it off the main thread.
    ///
    /// When the database cannot be read the last snapshot does not stay: it may hold a session that a check-in has
    /// stopped since. The widget then says to open Stride, or that coaching is paused when the kept check-in stops it.
    @discardableResult
    func publish() -> Outcome {
        guard isReady() else {
            if file.data() != nil { clear() }
            return .withheld
        }
        let data: Data
        do {
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            data = try encoder.encode((try? snapshot()) ?? unread())
        } catch {
            clear()
            return .failed
        }
        if file.data() == data {
            return .unchanged
        }
        do {
            try file.write(data)
        } catch {
            clear()
            return .failed
        }
        reload()
        return .written
    }

    /// Removes the snapshot ("Delete all data") and reloads the widget, which then shows that nothing is planned.
    func clear() {
        file.remove()
        reload()
    }

    /// The app's publisher: the open database (demo or real) in the display units, and the app group's file. Nil in the
    /// unit-test host and when the app group is not available.
    static func app() -> TodayWidgetPublisher? {
        guard !AppServices.isTestHost, let file = TodaySnapshotFile.appGroupFile() else { return nil }
        return TodayWidgetPublisher(
            snapshot: { try TodayLoader.app().widget() },
            unread: {
                try TodayLoader.unreadWidget(.app, mode: AppServices.holder?.mode ?? .real, clock: AppServices.clock)
            },
            file: file, isReady: { OnboardingStore().onboardingComplete })
    }

    /// Publishes the app's snapshot off the main thread; does nothing without an app group.
    static func refresh() async {
        guard let publisher = app() else { return }
        _ = await Task.detached(priority: .utility) { publisher.publish() }.value
    }

    /// Removes the app group's snapshot ("Delete all data"); not in the unit-test host, whose tests use their own files.
    static func clearApp() {
        guard !AppServices.isTestHost, let file = TodaySnapshotFile.appGroupFile() else { return }
        TodayWidgetPublisher(
            snapshot: { throw CancellationError() }, unread: { throw CancellationError() }, file: file
        ).clear()
    }
}
