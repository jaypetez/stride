import Foundation

/// The app's live services (IOS-032): the database, the Garmin client on the Keychain, and sync. Built once at
/// launch; nil when the database cannot be opened, in which case the app shows its screens without syncing.
@MainActor
enum AppServices {
    /// True when the app is only the host of the unit tests: it must not sync (or touch Garmin) behind their back.
    static var isTestHost: Bool { ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil }

    static func liveSync(options: LaunchOptions = LaunchOptions()) -> SyncController? {
        guard !isTestHost, let holder = try? StoreHolder(mode: .real) else { return nil }
        let clock = options.clock
        let status = SyncStatus()
        let preferences = SyncPreferences()
        let syncer = GarminSyncer(
            client: URLSessionGarminClient(secrets: KeychainSecretStore()), holder: holder, preferences: preferences,
            demo: DemoPreferences(), clock: clock, status: status, lock: SyncLock())
        let background = BackgroundSync(syncer: syncer, scheduler: SystemBackgroundScheduler(), clock: clock)
        return SyncController(status: status, syncer: syncer, background: background, preferences: preferences)
    }
}
