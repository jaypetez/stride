import Foundation

/// The database the screens read (IOS-042): opened once, on first use, as the launch asks. With `-StrideDemo`, or
/// when the app was left in demo mode, that is the demo database filled with the shared season (``DemoMode``);
/// otherwise the real one. Nil when it cannot be opened, and in the unit-test host, where tests build their own
/// stores: the screens then show their empty states.
enum AppStore {
    /// The open database's holder: read `current` for each operation, a mode switch replaces it.
    static let holder: StoreHolder? = open(options: LaunchOptions())

    /// True when the app only hosts the unit tests.
    static var isTestHost: Bool { ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil }

    /// The launch's clock (`-StrideNow`), so "today" is the same in every screen.
    static let clock = LaunchOptions().clock

    private static func open(options: LaunchOptions) -> StoreHolder? {
        guard !isTestHost, let holder = try? StoreHolder(mode: .real) else { return nil }
        let demo = DemoMode(holder: holder, preferences: DemoPreferences(), clock: options.clock)
        try? demo.start(with: options)
        return holder
    }
}
