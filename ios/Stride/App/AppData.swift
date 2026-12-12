import Foundation
import Synchronization

/// The database the app's screens read (IOS-044): opened on first use, off the main thread, with demo mode
/// started (or restored) as the launch options ask (IOS-026). Nil in the unit-test host, which builds its own
/// stores, and when the database cannot be opened.
final class AppData: Sendable {
    /// The app's data, for the launch options it was started with.
    static let shared = AppData(options: LaunchOptions())

    let options: LaunchOptions
    private let state = Mutex<StoreHolder?>(nil)

    init(options: LaunchOptions) {
        self.options = options
    }

    /// The clock "today" is read with: pinned by `-StrideNow`.
    var clock: StrideClock { options.clock }

    /// The open database holder; nil in the unit-test host. Blocking: call it off the main thread.
    func holder() throws -> StoreHolder? {
        guard ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil else { return nil }
        return try state.withLock { holder in
            if let holder { return holder }
            let opened = try StoreHolder(mode: .real)
            try DemoMode(holder: opened, preferences: DemoPreferences(), clock: options.clock).start(with: options)
            holder = opened
            return opened
        }
    }
}
