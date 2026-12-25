import Foundation

/// Whether Apple Health is a source (IOS-090), and when it was last read, in `UserDefaults`. Off by default: nothing
/// is read until the runner turns it on in You.
final class HealthSetting: @unchecked Sendable {
    // UserDefaults is thread-safe; the class only forwards to it.
    private let defaults: UserDefaults

    private enum Key {
        static let isOn = "appleHealthOn"
        static let lastRead = "appleHealthLastReadEpochSec"
        static let coveredFrom = "appleHealthCoveredFromEpochSec"
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// Apple Health is read on every sync and when it reports new workouts.
    var isOn: Bool {
        get { defaults.bool(forKey: Key.isOn) }
        set {
            defaults.set(newValue, forKey: Key.isOn)
            // Turned on again later: read the whole sync window, as the first time.
            if !newValue {
                lastReadEpochSec = nil
                coveredFromEpochSec = nil
            }
        }
    }

    /// When Apple Health was last read in full (Unix seconds); nil before a read that found workouts.
    var lastReadEpochSec: Int64? {
        get { (defaults.object(forKey: Key.lastRead) as? NSNumber)?.int64Value }
        set { defaults.set(newValue.map(NSNumber.init(value:)), forKey: Key.lastRead) }
    }

    /// How far back the reads up to ``lastReadEpochSec`` reach without a gap (Unix seconds). A sync window that starts
    /// earlier is read again in full (#1157).
    var coveredFromEpochSec: Int64? {
        get { (defaults.object(forKey: Key.coveredFrom) as? NSNumber)?.int64Value }
        set { defaults.set(newValue.map(NSNumber.init(value:)), forKey: Key.coveredFrom) }
    }
}
