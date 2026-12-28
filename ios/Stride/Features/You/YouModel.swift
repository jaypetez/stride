import Foundation
import Observation
import StrideEngine
import SwiftUI

/// The state and actions of You and its pages (IOS-050, Android `SettingsViewModel`); each page has its own, except
/// beside the first page on iPad, where the two share one. Every change is written at once and read back, so it takes
/// effect without a relaunch: the other screens read the same preferences and the same database holder on their next
/// load. Database and Keychain work runs off the main actor.
@MainActor
@Observable
final class YouModel {
    private(set) var state: YouState?
    /// An action is running; the buttons that start another wait.
    private(set) var busy = false
    /// The last action's result, shown on its page and read by VoiceOver.
    private(set) var message: String?
    /// The export, once built.
    private(set) var exportDocument: YouExportDocument?
    /// The file exporter is showing the export.
    var exporting = false
    var confirmDelete = false

    let services: YouServices

    init(services: YouServices) {
        self.services = services
    }

    /// Reads the state (the Keychain off the main actor), and whether notifications are still allowed while the
    /// morning report is on: they can be turned off in Settings at any time.
    func load() async {
        let services = services
        var state = await Task.detached { services.state() }.value
        if state.morningReportOn {
            let allowed = await services.notifier.isAuthorized()
            state.notificationsDenied = !allowed
        }
        self.state = state
    }

    /// Something changed while the page stayed on screen: a sync, the day, or the phone's settings. Only what the
    /// runner cannot change here is read again, so a setting changed meanwhile is never undone.
    func refresh() async {
        let services = services
        let fresh = await Task.detached { services.state() }.value
        state?.goal = fresh.goal
        state?.garminConnected = fresh.garminConnected
        state?.attention = fresh.attention
        await refreshNotificationAccess()
    }

    /// Back in front, perhaps from Settings: whether notifications are still refused, while the card shows it or the
    /// morning report is on. Only that flag changes, so a setting changed meanwhile is never undone.
    func refreshNotificationAccess() async {
        guard showsNotificationAccess else { return }
        let allowed = await services.notifier.isAuthorized()
        // Turned off while waiting: there is nothing to explain any more.
        guard showsNotificationAccess else { return }
        state?.notificationsDenied = !allowed
    }

    private var showsNotificationAccess: Bool {
        state.map { $0.morningReportOn || $0.notificationsDenied } ?? false
    }

    func setUnits(_ units: Units) {
        services.units.units = units
        // Android keeps the units in the profile; the export and the profile form read them there.
        let preferences = services.syncPreferences
        var profile = preferences.profile
        profile.unitSystem = units == .imperial ? "IMPERIAL" : "METRIC"
        preferences.profile = profile
        state?.units = units
        state?.profile = profile
    }

    /// The theme changes at once: every window follows the stored choice (``WindowTheme``).
    func setTheme(_ theme: ThemeChoice) {
        services.theme.theme = theme
        state?.theme = theme
    }

    func setRouteTrim(_ metres: Int) {
        services.routeTrim.metres = metres
        state?.routeTrimMetres = services.routeTrim.metres
    }

    /// The Morning report switch (IOS-105). On asks for notification permission first and stays off when it is
    /// refused (the card then explains and links to Settings); off removes the pending and delivered notification.
    /// Either way the next background refresh is asked for again: at the chosen time, or the daily one.
    func setMorningReport(_ isOn: Bool) async {
        let setting = services.morningReport
        if isOn {
            let allowed = await services.notifier.requestAuthorization()
            setting.isOn = allowed
            state?.morningReportOn = allowed
            state?.notificationsDenied = !allowed
        } else {
            setting.isOn = false
            services.notifier.cancel()
            state?.morningReportOn = false
            state?.notificationsDenied = false
        }
        scheduleBackgroundRefresh()
    }

    /// The morning report's time, in minutes after local midnight; the next refresh moves with it.
    func setMorningReportTime(_ minute: Int) {
        let setting = services.morningReport
        setting.minuteOfDay = minute
        state?.morningReportMinute = setting.minuteOfDay
        scheduleBackgroundRefresh()
    }

    /// A new request replaces the one iOS holds for the same task.
    private func scheduleBackgroundRefresh() {
        let begin = services.morningReport.earliestBegin(clock: services.clock)
        try? services.scheduler.submit(BackgroundSync.request(earliest: begin))
    }

    /// A longer window back-fills on the next sync; start it now, as Android does.
    func setSyncWindow(_ days: Int, sync: SyncController?) {
        let preferences = services.syncPreferences
        preferences.windowDays = days
        state?.syncWindowDays = preferences.windowDays
        Task { await readWindow(sync: sync) }
    }

    /// "Sync now", which needs a source and no other action running.
    func syncNow(sync: SyncController?) async {
        guard !busy, let state, state.canSyncNow else { return }
        guard !state.garminConnected else {
            // The page shows the progress, and what went wrong.
            await sync?.syncNow()
            return
        }
        busy = true
        let outcome = await services.healthSyncer()?.sync()
        busy = false
        if case .success? = outcome {
            show(YouText.healthRead)
        } else {
            show(outcome == .busy ? YouText.syncRunning : YouText.failed)
        }
    }

    /// Syncs Garmin when it is connected, then Apple Health; without Garmin only Apple Health is read (#1157).
    func readWindow(sync: SyncController?) async {
        if let state, state.garminConnected, !state.demoOn, let sync {
            await sync.syncNow()
        } else {
            await services.healthSyncer()?.sync()
        }
    }

    /// Turns Apple Health on or off (IOS-090). On: HealthKit asks for exactly ``HealthReadType/all``, then the
    /// sync window is read and new workouts are watched for. Off: nothing more is read; the runs and readings already
    /// imported stay.
    func setHealth(_ isOn: Bool) async {
        guard !busy else { return }
        let services = services
        let setting = services.healthSetting
        guard isOn else {
            setting.isOn = false
            services.health.stopObserving()
            state?.healthOn = false
            show(YouText.healthTurnedOff)
            return
        }
        guard state?.canUseHealth ?? false else {
            state?.healthOn = false
            show(services.health.isAvailable ? YouText.healthDemo : YouText.healthUnavailable)
            return
        }
        busy = true
        do {
            try await services.health.requestReadAccess(to: HealthReadType.all)
        } catch {
            busy = false
            state?.healthOn = false
            show(YouText.healthNotAllowed)
            return
        }
        setting.isOn = true
        state?.healthOn = true
        busy = false
        show(YouText.healthTurnedOn)
        guard let syncer = services.healthSyncer() else { return }
        services.health.startObserving { _ = await syncer.sync() }
        await syncer.sync()
    }

    /// As the coach screen's own switch: off, the permission withdrawn, then the key deleted. A coach screen that is
    /// open cancels its request. Not in the demo: the key is the runner's own.
    func turnOffCoach() async {
        await run(success: nil) { services in
            guard !services.isInDemo else { throw YouError.demoOn }
            try CoachPreferences(defaults: services.defaults).turnOff(secrets: services.secrets)
        }
    }

    func enterDemo() async {
        await run(success: YouText.demoLoaded) { services in
            guard let holder = services.holder else { throw YouError.noDatabase }
            let demo = DemoMode(holder: holder, preferences: services.demoPreferences, clock: services.clock)
            try demo.enter()
            // The derived tables (metrics, daily load, races) come from the recompute, as after a sync.
            try MetricsRecomputer(store: holder.current, preferences: services.syncPreferences, clock: services.clock)
                .recompute(changed: nil, from: nil)
        }
    }

    func exitDemo() async {
        await run(success: YouText.demoRemoved) { services in
            guard let holder = services.holder else {
                // No database could be opened at launch: leave the demo all the same, or nothing could be deleted.
                try StoreFiles.remove(.demo, in: try services.databaseDirectory())
                services.checkIns.endDemo()
                services.demoPreferences.isOn = false
                services.demoPreferences.seasonDay = nil
                return
            }
            try DemoMode(holder: holder, preferences: services.demoPreferences, clock: services.clock).exit()
        }
    }

    /// Builds the export; the screen then shows the file exporter.
    func prepareExport() async {
        guard !busy else { return }
        busy = true
        let services = services
        let json = try? await Task.detached { try YouDataExporter.json(services: services) }.value
        busy = false
        if let json {
            exportDocument = YouExportDocument(json: json)
            exporting = true
        } else {
            show(YouText.failed)
        }
    }

    /// What the file exporter reports.
    func exportFinished(_ result: Result<URL, any Error>) {
        exporting = false
        exportDocument = nil
        switch result {
        case .success:
            show(YouText.exportSaved)
        case .failure(let error as CocoaError) where error.code == .userCancelled:
            break
        case .failure:
            show(YouText.failed)
        }
    }

    /// Deletes everything. Without preferences the app is back on onboarding, as on Android.
    func deleteEverything() async {
        confirmDelete = false
        await run(success: nil) { services in try await YouDataEraser.wipeEverything(services: services) }
    }

    private func run(success: String?, _ body: @escaping @Sendable (YouServices) async throws -> Void) async {
        guard !busy else { return }
        busy = true
        let services = services
        let failure = await Task.detached { () -> String? in
            do {
                try await body(services)
                return nil
            } catch YouError.syncRunning {
                return YouText.syncRunning
            } catch YouError.demoOn {
                return YouText.demoLocked
            } catch YouError.notDeleted {
                return YouText.notDeleted
            } catch {
                return YouText.failed
            }
        }.value
        busy = false
        await load()
        if let failure {
            show(failure)
        } else if let success {
            show(success)
        }
    }

    /// Another page shows beside the first one.
    func clearMessage() { message = nil }

    private func show(_ text: String) {
        message = text
        AccessibilityNotification.Announcement(text).post()
    }
}
