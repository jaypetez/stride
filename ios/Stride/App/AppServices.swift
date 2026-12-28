import Foundation

/// The app's live services (IOS-032): the database, the Garmin client on the Keychain, and sync. Built once at
/// launch; nil when the database cannot be opened, in which case the app shows its screens without syncing.
@MainActor
enum AppServices {
    /// True when the app is only the host of the unit tests: it must not sync (or touch Garmin) behind their back.
    nonisolated static var isTestHost: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    /// The launch's clock (`-StrideNow`), so "today" is the same for sync and every screen.
    nonisolated static let clock = LaunchOptions().clock

    /// The one database the app opens (sync writes it, the screens read it), opened once as the launch asks: with
    /// `-StrideDemo`, or when the app was left in demo mode, the demo database filled with the shared season
    /// (`DemoMode`); otherwise the real one. Nil when it cannot be opened, and in the unit-test host, where tests
    /// build their own stores. Read `current` for each operation: a mode switch replaces it.
    nonisolated static let holder: StoreHolder? = openHolder(options: LaunchOptions())

    nonisolated private static func openHolder(options: LaunchOptions) -> StoreHolder? {
        guard !isTestHost else { return nil }
        // First: a "Delete all data" that did not get to its end. Until it has, no database and no sync.
        guard YouDataEraser.finishAtLaunch(services: .app(on: nil)) else { return nil }
        guard let holder = try? StoreHolder(mode: .real) else { return nil }
        let demo = DemoMode(holder: holder, preferences: DemoPreferences(), clock: options.clock)
        try? demo.start(with: options)
        return holder
    }

    /// The FIT file importer (IOS-034) on the app's database; nil when it cannot be opened.
    nonisolated static func fitImporter() -> FitImporter? {
        holder.map { FitImporter(holder: $0, preferences: SyncPreferences(), clock: clock, lock: syncLock) }
    }

    /// The one lock for everything that writes synced data: sync, and "Delete all data" in You (IOS-050).
    nonisolated static let syncLock = SyncLock()

    /// The Apple Health reader (IOS-090) on the app's database and HealthKit; nil when the database cannot be opened.
    nonisolated static func healthSyncer(setting: HealthSetting = HealthSetting()) -> HealthSyncer? {
        holder.map {
            HealthSyncer(
                source: HealthKitStore.shared, holder: $0, preferences: SyncPreferences(), setting: setting,
                clock: clock, lock: syncLock,
                adapter: PlanAdaptationRunner(preferences: SyncPreferences(), clock: clock, checkIns: .app))
        }
    }

    static func liveSync() -> SyncController? {
        guard let holder else { return nil }
        let status = SyncStatus()
        let preferences = SyncPreferences()
        let syncer = GarminSyncer(
            client: URLSessionGarminClient(secrets: KeychainSecretStore()), holder: holder, preferences: preferences,
            demo: DemoPreferences(), clock: clock, status: status, lock: syncLock,
            adapter: PlanAdaptationRunner(preferences: preferences, clock: clock, checkIns: .app))
        // The morning report (IOS-105) reads the same database through the Today session.
        let morning = MorningReporter(
            setting: MorningReportSetting(), notifier: SystemMorningNotifier(),
            reports: StoreMorningReportReader(
                holder: holder, preferences: preferences, units: UnitsSetting(), clock: clock, checkIns: .app),
            clock: clock)
        let background = BackgroundSync(
            syncer: syncer, scheduler: SystemBackgroundScheduler(), clock: clock, morning: morning,
            widget: { await TodayWidgetPublisher.refresh() }, gate: .app)
        let health = healthSyncer()
        // New workouts in Apple Health wake the app (background delivery) and are read at once.
        if let health, health.setting.isOn {
            health.source.startObserving { _ = await health.sync() }
        }
        return SyncController(
            status: status, syncer: syncer, background: background, preferences: preferences, health: health)
    }
}
