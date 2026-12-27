import Foundation
import StrideEngine
import Synchronization

/// The plain preferences sync reads and writes, in `UserDefaults` (Android keeps them in `UserPreferences`): the sync
/// window, the last success and failure, whether Garmin rejected the key, and the runner's profile (whose anchors a
/// race or break recalibration updates). Tests pass their own suite.
final class SyncPreferences: @unchecked Sendable {
    // UserDefaults is thread-safe; the class only forwards to it.
    private let defaults: UserDefaults

    /// The sync window's bounds and default, in days (Android `UserSettings`).
    static let windowRange = 28...730
    static let defaultWindowDays = 180

    private enum Key {
        static let windowDays = "syncWindowDays"
        static let lastSync = "lastSyncEpochSec"
        static let lastFailure = "lastSyncFailure"
        static let keyRejected = "garminKeyRejected"
        static let keySaved = "garminKeySaved"
        static let profile = "runnerProfile"
        static let streamsPending = "streamsPendingRecompute"
        static let stillToDoFor = "stillToDoFor"
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// How far back sync reaches, clamped to 28–730 days.
    var windowDays: Int {
        get { Self.clamp(defaults.object(forKey: Key.windowDays) as? Int ?? Self.defaultWindowDays) }
        set { defaults.set(Self.clamp(newValue), forKey: Key.windowDays) }
    }

    private static func clamp(_ days: Int) -> Int {
        min(max(days, windowRange.lowerBound), windowRange.upperBound)
    }

    /// When the last sync succeeded (Unix seconds).
    var lastSyncEpochSec: Int64? {
        get { (defaults.object(forKey: Key.lastSync) as? NSNumber)?.int64Value }
        set { defaults.set(newValue.map(NSNumber.init(value:)), forKey: Key.lastSync) }
    }

    /// Why the last sync stopped, until one succeeds.
    var lastFailure: SyncFailure? {
        get { defaults.string(forKey: Key.lastFailure).flatMap(SyncFailure.init(rawValue:)) }
        set { defaults.set(newValue?.rawValue, forKey: Key.lastFailure) }
    }

    /// Garmin rejected the stored key; the Connect screen asks for a new one.
    var garminKeyRejected: Bool {
        get { defaults.bool(forKey: Key.keyRejected) }
        set { defaults.set(newValue, forKey: Key.keyRejected) }
    }

    /// A Garmin key was saved on this device (IOS-033). With no key in the Keychain, the key was lost (the app's data
    /// was restored to another device, where `ThisDeviceOnly` Keychain items do not follow) and Connect asks again.
    var garminKeySaved: Bool {
        get { defaults.bool(forKey: Key.keySaved) }
        set { defaults.set(newValue, forKey: Key.keySaved) }
    }

    /// Runs whose FIT streams a sync saved but has not yet recomputed the metrics of (#929). Kept until a recompute
    /// covers them, so a sync that is cancelled or killed during the FIT downloads does not leave those runs on
    /// summary-level metrics: the next sync recomputes them.
    var streamsPendingRecompute: Set<Int64> {
        get { Set((defaults.array(forKey: Key.streamsPending) as? [NSNumber] ?? []).map(\.int64Value)) }
        set {
            let ids = newValue.sorted().map(NSNumber.init(value:))
            defaults.set(ids.isEmpty ? nil : ids, forKey: Key.streamsPending)
        }
    }

    /// The run the runner said did not replace that day's session, so Today does not ask again (Android `stillToDoFor`).
    var stillToDoFor: Int64? {
        get { (defaults.object(forKey: Key.stillToDoFor) as? NSNumber)?.int64Value }
        set { defaults.set(newValue.map(NSNumber.init(value:)), forKey: Key.stillToDoFor) }
    }

    /// True once a profile has been saved (onboarding or You → Edit profile).
    var hasProfile: Bool { defaults.object(forKey: Key.profile) != nil }

    /// The runner's profile; an unreadable one reads as empty.
    var profile: RunnerProfile {
        get {
            guard let data = defaults.data(forKey: Key.profile) else { return RunnerProfile() }
            return (try? JSONDecoder().decode(RunnerProfile.self, from: data)) ?? RunnerProfile()
        }
        set { defaults.set(try? JSONEncoder().encode(newValue), forKey: Key.profile) }
    }
}

/// One lock for everything that writes synced data (ADR 0004's advisory lock, Android `SyncLock`). Unlike Android,
/// which queues a second sync, iOS refuses it: a launch, a pull and a background refresh must never run twice at once.
final class SyncLock: Sendable {
    /// Who holds the lock. A sync waits for an Apple Health read, which is short, and gives up for anything else.
    enum Holder: Sendable {
        case appleHealth
        case other
    }

    private let held = Mutex<Holder?>(nil)

    /// Takes the lock; false when it is already held.
    func tryAcquire(for holder: Holder = .other) -> Bool {
        held.withLock { held in
            if held != nil { return false }
            held = holder
            return true
        }
    }

    func release() {
        held.withLock { $0 = nil }
    }

    var isHeld: Bool { holder != nil }

    var holder: Holder? { held.withLock { $0 } }
}
