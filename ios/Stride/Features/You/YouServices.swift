import Foundation
import StrideEngine
import SwiftUI

/// What You reads and changes (IOS-050, Android `SettingsViewModel`'s collaborators): the database holder, the plain
/// preferences, the Keychain, the clock, the background scheduler, the sync lock and the notification centre. The app
/// uses ``live``; tests pass a scratch directory, a `UserDefaults` suite, an in-memory or scratch Keychain service and
/// a fake notification centre.
struct YouServices: @unchecked Sendable {
    // UserDefaults is thread-safe; every other member is Sendable.
    var holder: StoreHolder?
    var defaults: UserDefaults
    /// The preferences domain "Delete all data" empties: the app's bundle identifier, or a test suite's name.
    var defaultsDomain: String?
    var secrets: any SecretStore
    var clock: StrideClock
    var scheduler: any BackgroundTaskSubmitting
    var lock: SyncLock
    /// The answers an Apple Health read keeps the plan to, and notes the sync with.
    var checkIns: CheckInStore
    /// The morning report's notifications (IOS-105).
    var notifier: any MorningNotifying = SystemMorningNotifier()
    /// Removes the Today widget's snapshot (IOS-092).
    var clearWidget: @Sendable () -> Void = { TodayWidgetPublisher.clearApp() }
    /// The workouts on the Apple Watch; tests pass a fake.
    var watch: any WatchWorkoutScheduling = SystemWatchScheduler()
    var engine: StrideEngine = .shared
    /// HealthKit (IOS-090); tests pass a fake.
    var health: any HealthStoreReading = HealthKitStore.shared

    static var live: YouServices {
        YouServices(
            holder: AppServices.holder, defaults: .standard, defaultsDomain: Bundle.main.bundleIdentifier,
            secrets: KeychainSecretStore(), clock: AppServices.clock, scheduler: SystemBackgroundScheduler(),
            lock: AppServices.syncLock, checkIns: .app)
    }

    var syncPreferences: SyncPreferences { SyncPreferences(defaults: defaults) }
    var demoPreferences: DemoPreferences { DemoPreferences(defaults: defaults) }
    var units: UnitsSetting { UnitsSetting(defaults: defaults) }
    var routeTrim: RouteTrimSetting { RouteTrimSetting(defaults: defaults) }
    var coach: CoachSetting { CoachSetting(defaults: defaults) }
    var healthSetting: HealthSetting { HealthSetting(defaults: defaults) }

    /// The Apple Health reader on these services; nil without a database.
    func healthSyncer() -> HealthSyncer? {
        holder.map {
            HealthSyncer(
                source: health, holder: $0, preferences: syncPreferences, setting: healthSetting, clock: clock,
                lock: lock,
                adapter: PlanAdaptationRunner(preferences: syncPreferences, clock: clock, checkIns: checkIns),
                engine: engine)
        }
    }
    var morningReport: MorningReportSetting { MorningReportSetting(defaults: defaults) }

    /// The app's version, as `Info.plist` reports it.
    static var appVersion: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    /// The screen's state now. The Keychain read may block briefly: call it off the main actor.
    func state() -> YouState {
        let preferences = syncPreferences
        return YouState(
            profile: preferences.profile,
            units: units.units,
            routeTrimMetres: routeTrim.metres,
            syncWindowDays: preferences.windowDays,
            garminConnected: (try? secrets.secret(for: .garminAPIKey)) != nil,
            garminKeyRejected: preferences.garminKeyRejected,
            demoOn: demoPreferences.isOn,
            coachOn: coach.isOn,
            version: Self.appVersion,
            healthOn: healthSetting.isOn,
            healthAvailable: health.isAvailable,
            morningReportOn: morningReport.isOn,
            morningReportMinute: morningReport.minuteOfDay)
    }
}

/// Everything the You screen shows (Android `SettingsUiState`). Values only: the words are ``YouText``'s.
struct YouState: Equatable, Sendable {
    var profile: RunnerProfile
    var units: Units
    var routeTrimMetres: Int
    var syncWindowDays: Int
    var garminConnected: Bool
    var garminKeyRejected: Bool
    var demoOn: Bool
    var coachOn: Bool
    var version: String
    /// Apple Health is a source (IOS-090).
    var healthOn = false
    /// HealthKit is on this device (not on an iPad before iPadOS 17).
    var healthAvailable = true
    /// The Morning report setting (IOS-105): on, and its time in minutes after local midnight.
    var morningReportOn = false
    var morningReportMinute = MorningReportSetting.defaultMinuteOfDay
    /// The morning report is on (or was just turned on) but Stride may not show notifications.
    var notificationsDenied = false

    /// "Sync now" needs a Garmin key and the real data, as on Android.
    var canSyncNow: Bool { garminConnected && !demoOn }

    /// Apple Health needs HealthKit and the real data: demo mode never reads it.
    var canUseHealth: Bool { healthAvailable && !demoOn }
}

extension EnvironmentValues {
    /// You's services; tests and previews replace them.
    @Entry var youServices: YouServices = .live
}

/// Why an action in You did not run.
enum YouError: Error, Equatable {
    /// A sync holds the lock; "Delete all data" waits for it rather than racing it.
    case syncRunning
    /// The database could not be opened at launch.
    case noDatabase
}
