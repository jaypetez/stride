import Foundation
import Observation

/// The step a running sync is on, shown on Today and in You (Android `SyncPhase`).
enum SyncPhase: String, Sendable, CaseIterable {
    case checking
    case importing
    case details
    case computing

    var label: String {
        switch self {
        case .checking:
            "Checking for new runs"
        case .importing:
            "Importing history"
        case .details:
            "Downloading run details"
        case .computing:
            "Computing your fitness"
        }
    }
}

/// Why a sync stopped (Android `SyncFailure`). Persisted by its raw value, which is Android's name, so it survives a
/// relaunch as `last_sync_failure` does on Android (AUD-032).
enum SyncFailure: String, Sendable, CaseIterable, Error {
    case keyMissing = "KEY_MISSING"
    case keyInvalid = "KEY_INVALID"
    case offline = "OFFLINE"
    case rateLimited = "RATE_LIMITED"
    case server = "SERVER"
    case unexpected = "UNEXPECTED"

    /// The Garmin error's failure, as Android's `GarminSyncer.failure` maps it.
    init(_ error: GarminError) {
        switch error {
        case .keyMissing:
            self = .keyMissing
        case .keyInvalid:
            self = .keyInvalid
        case .network:
            self = .offline
        case .rateLimited:
            self = .rateLimited
        case .server:
            self = .server
        case .http, .parse:
            self = .unexpected
        }
    }

    /// What Today and You say.
    var message: String {
        switch self {
        case .keyMissing:
            "Connect Garmin to sync your runs."
        case .keyInvalid:
            "Garmin rejected your API key. It may have expired — reconnect with a new key."
        case .offline:
            "No connection to Garmin. Sync will retry automatically."
        case .rateLimited:
            "Garmin is busy. Sync will retry shortly."
        case .server:
            "Garmin had a problem. Sync will retry shortly."
        case .unexpected:
            "Sync failed unexpectedly. Try again later."
        }
    }

    /// A missing or rejected key needs the user; anything else is retried later.
    var needsUser: Bool { self == .keyMissing || self == .keyInvalid }
}

/// Sync progress for the UI (Android `SyncProgress`).
enum SyncProgress: Sendable, Equatable {
    case idle
    case running(SyncPhase, done: Int, total: Int)
    case succeeded(atEpochSec: Int64, newActivities: Int)
    case failed(SyncFailure)

    /// What screens show: live progress, or, when nothing ran in this launch, the last stored failure.
    func orLastFailure(_ last: SyncFailure?) -> SyncProgress {
        guard self == .idle, let last else { return self }
        return .failed(last)
    }

    var isRunning: Bool {
        if case .running = self { return true }
        return false
    }
}

/// How a sync ended.
enum SyncOutcome: Sendable, Equatable {
    case success(newActivities: Int)
    /// Transient (offline, throttled, 5xx): the next launch, pull or background refresh tries again.
    case retry(SyncFailure)
    /// Needs the user (a missing or rejected key).
    case stop(SyncFailure)
    /// Another sync holds the lock; this one did nothing (ADR 0004's advisory lock).
    case alreadyRunning
    /// Cancelled partway (the background time ran out); what was imported is kept and the next sync resumes.
    case cancelled
}

/// The live sync state the screens observe (Android `SyncStatus`).
@MainActor
@Observable
final class SyncStatus {
    private(set) var progress: SyncProgress = .idle

    func update(_ progress: SyncProgress) {
        self.progress = progress
    }
}
