import Foundation
import Observation
import StrideEngine
import SwiftUI

/// The You screen's state and actions (IOS-050, Android `SettingsViewModel`). Every change is written at once and
/// read back, so it takes effect without a relaunch: the other screens read the same preferences and the same
/// database holder on their next load. Database and Keychain work runs off the main actor.
@MainActor
@Observable
final class YouModel {
    private(set) var state: YouState?
    /// An action is running; the buttons that start another wait.
    private(set) var busy = false
    /// The last action's result, shown under the header and read by VoiceOver.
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

    /// Reads the state (the Keychain off the main actor).
    func load() async {
        let services = services
        state = await Task.detached { services.state() }.value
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

    func setRouteTrim(_ metres: Int) {
        services.routeTrim.metres = metres
        state?.routeTrimMetres = services.routeTrim.metres
    }

    /// A longer window back-fills on the next sync; start it now when Garmin is connected, as Android does.
    func setSyncWindow(_ days: Int, sync: SyncController?) {
        let preferences = services.syncPreferences
        preferences.windowDays = days
        state?.syncWindowDays = preferences.windowDays
        if state?.canSyncNow == true, let sync {
            Task { await sync.syncNow() }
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

    func turnOffCoach() async {
        let services = services
        try? await Task.detached { try services.secrets.removeSecret(for: .anthropicAPIKey) }.value
        services.coach.isOn = false
        state?.coachOn = false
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
            guard let holder = services.holder else { throw YouError.noDatabase }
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
        await run(success: nil) { services in try YouDataEraser.wipeEverything(services: services) }
    }

    private func run(success: String?, _ body: @escaping @Sendable (YouServices) throws -> Void) async {
        guard !busy else { return }
        busy = true
        let services = services
        let failure = await Task.detached { () -> String? in
            do {
                try body(services)
                return nil
            } catch YouError.syncRunning {
                return YouText.syncRunning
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

    private func show(_ text: String) {
        message = text
        AccessibilityNotification.Announcement(text).post()
    }
}
