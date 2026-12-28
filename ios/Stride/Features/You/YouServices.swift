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
    /// The kept check-in answers: an Apple Health read keeps the plan to them and notes the sync with them, and the goal
    /// race is kept to them. You never shows them.
    var checkIns: CheckInStore
    /// The morning report's notifications (IOS-105).
    var notifier: any MorningNotifying = SystemMorningNotifier()
    /// Removes the Today widget's snapshot (IOS-092).
    var clearWidget: @Sendable () -> Void = { TodayWidgetPublisher.clearApp() }
    var engine: StrideEngine = .shared
    /// HealthKit (IOS-090); tests pass a fake.
    var health: any HealthStoreReading = HealthKitStore.shared
    /// What a first start that was cut off has kept (IOS-135).
    var drafts: OnboardingDraftStore = .app
    /// Where the database files are, for "Delete all data" without an open database.
    var databaseDirectory: @Sendable () throws -> URL = { try StoreFiles.defaultDirectory() }

    /// Where the app writes what it shares, such as the plan's calendar file; "Delete all data" empties it.
    var temporaryDirectory: URL = FileManager.default.temporaryDirectory
    /// The Apple Watch's scheduled workouts (IOS-091), which "Delete all data" removes.
    var watch: any WatchWorkoutScheduling = SystemWatchScheduler()
    /// Tells the runner what "Delete all data" could not do.
    var report: @Sendable (WipeLeftovers) -> Void = { left in
        Task { @MainActor in RestartNotice.shared.show(left) }
    }

    static var live: YouServices { app(on: AppServices.holder) }

    /// The app's services on `holder`: nil at launch, before the database is opened.
    static func app(on holder: StoreHolder?) -> YouServices {
        YouServices(
            holder: holder, defaults: .standard, defaultsDomain: Bundle.main.bundleIdentifier,
            secrets: KeychainSecretStore(), clock: AppServices.clock, scheduler: SystemBackgroundScheduler(),
            lock: AppServices.syncLock, checkIns: .app)
    }

    var syncPreferences: SyncPreferences { SyncPreferences(defaults: defaults) }
    var demoPreferences: DemoPreferences { DemoPreferences(defaults: defaults) }
    /// The demo is on: the runner's own data and keys are behind it and must not be deleted.
    var isInDemo: Bool { demoPreferences.isOn || holder?.mode == .demo }
    var units: UnitsSetting { UnitsSetting(defaults: defaults) }
    var theme: ThemeSetting { ThemeSetting(defaults: defaults) }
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

    /// Turns Apple Health on: shows HealthKit's permission sheet, then watches for new workouts. Returns the reader for
    /// the first read; nil without a database. Throws when the sheet could not be shown.
    func turnOnHealth() async throws -> HealthSyncer? {
        try await health.requestReadAccess(to: HealthReadType.all)
        healthSetting.isOn = true
        guard let syncer = healthSyncer() else { return nil }
        health.startObserving { _ = await syncer.sync() }
        return syncer
    }

    var morningReport: MorningReportSetting { MorningReportSetting(defaults: defaults) }

    /// The app's version, as `Info.plist` reports it.
    static var appVersion: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    /// The state of You and its pages now. The Keychain read may block briefly: call it off the main actor.
    func state() -> YouState {
        let preferences = syncPreferences
        let store = GarminConnectionStore(secrets: secrets, preferences: preferences)
        let connection = (try? store.load()) ?? .disconnected
        let demoOn = demoPreferences.isOn
        return YouState(
            profile: preferences.profile,
            units: units.units,
            routeTrimMetres: routeTrim.metres,
            syncWindowDays: preferences.windowDays,
            garminConnected: connection.hasKey,
            demoOn: demoOn,
            coachOn: coach.isOn,
            version: Self.appVersion,
            theme: theme.theme,
            attention: demoOn ? nil : YouAttention(connection: connection, today: clock.today),
            goal: goalRace(),
            healthOn: healthSetting.isOn,
            healthAvailable: health.isAvailable,
            morningReportOn: morningReport.isOn,
            morningReportMinute: morningReport.minuteOfDay)
    }

    /// The race You counts down to, as the engine gives it: the saved plan's, else the runner's own. The demo is about
    /// a made-up runner, so the runner's own race stays out of it. Nil without a race, or when it cannot be read.
    func goalRace() -> GoalRace? {
        let store = holder?.current
        let saved = try? store?.savedPlan()
        let plan = saved.flatMap { try? TrainingPlan(json: $0.planJson) }
        return try? engine.goalRace(
            plan: plan, profile: demoPreferences.isOn ? nil : syncPreferences.profile,
            checkIn: checkIns.text(store?.mode ?? .real), today: clock.today, units: units.units)
    }
}

/// Everything You and its pages show (Android `SettingsUiState`). Values only: the words are ``YouText``'s.
struct YouState: Equatable, Sendable {
    var profile: RunnerProfile
    var units: Units
    var routeTrimMetres: Int
    var syncWindowDays: Int
    var garminConnected: Bool
    var demoOn: Bool
    var coachOn: Bool
    var version: String
    var theme = ThemeChoice.system
    /// What is wrong with the Garmin key; nil when all is well, and in demo mode, which does not use it.
    var attention: YouAttention?
    var goal: GoalRace?
    /// Apple Health is a source (IOS-090).
    var healthOn = false
    /// HealthKit is on this device (not on an iPad before iPadOS 17).
    var healthAvailable = true
    /// The Morning report setting (IOS-105): on, and its time in minutes after local midnight.
    var morningReportOn = false
    var morningReportMinute = MorningReportSetting.defaultMinuteOfDay
    /// The morning report is on (or was just turned on) but Stride may not show notifications.
    var notificationsDenied = false

    /// Runs come from somewhere: Garmin or Apple Health.
    var hasSource: Bool { garminConnected || healthOn }

    /// "Sync now" needs a source and the real data, as on Android.
    var canSyncNow: Bool { hasSource && !demoOn }

    /// Apple Health needs HealthKit and the real data: demo mode never reads it.
    var canUseHealth: Bool { healthAvailable && !demoOn }
}

/// A problem with the Garmin key only the runner can fix (Android `ConnectionAttention`).
enum YouAttention: Equatable, Sendable, CaseIterable {
    case keyLost
    case keyRejected
    case keyExpired
    case keyExpiring

    init?(connection: GarminConnection, today: String) {
        if connection.keyLost {
            self = .keyLost
        } else if connection.keyRejected {
            self = .keyRejected
        } else if connection.hasKey, let expiry = connection.keyExpiry,
            let left = GarminKeyDates.days(from: today, to: expiry), left <= GarminConnectModel.warningDays
        {
            self = left < 0 ? .keyExpired : .keyExpiring
        } else {
            return nil
        }
    }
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
    /// "Delete all data" could not delete the databases, so it touched nothing else.
    case notDeleted
    /// Not in the demo: it would delete the runner's own data or key.
    case demoOn
}
