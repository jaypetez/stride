import Foundation
import StrideEngine

/// What an import on the last step has to say for itself: what is connected and what is stored.
struct OnboardingImportFacts: Equatable, Sendable {
    var garminConnected = false
    var healthOn = false
    var found = ImportedRuns()

    /// Reads them. The Keychain and the database may block briefly: call it off the main actor.
    static func read(_ services: YouServices, units: Units) -> OnboardingImportFacts {
        let connection = try? GarminConnectionStore(
            secrets: services.secrets, preferences: services.syncPreferences
        ).load()
        return OnboardingImportFacts(
            garminConnected: connection?.hasKey ?? false, healthOn: services.healthSetting.isOn,
            found: (try? stored(services, units: units)) ?? ImportedRuns())
    }

    /// The engine's count of the stored runs. The demo's are not the runner's.
    private static func stored(_ services: YouServices, units: Units) throws -> ImportedRuns {
        guard let store = services.holder?.current, store.mode == .real else { return ImportedRuns() }
        let activities = try store.activitiesChronological().map(RecordedActivity.init)
        let races = try store.read { db in
            (try RaceResultRecord.fetchAll(db), try RaceOverrideRecord.fetchAll(db))
        }
        return try services.engine.importedRuns(
            activities, results: races.0.map(StoredRaceResult.init),
            overrides: races.1.map { RaceVerdict(activityId: $0.activityId, verdict: $0.verdict) },
            zone: services.clock.zone.identifier, units: units)
    }
}

/// How the import on the last step stands (Android `ImportState`).
enum OnboardingImport: Equatable, Sendable {
    /// The chosen source is not connected yet, or there is none to connect.
    case notConnected
    /// Connected; the import has not started.
    case starting
    /// `share` is nil while nobody knows how much there is.
    case running(label: String, share: Share?, runs: Int)
    /// `reconnect`: trying again can't help, the connection itself needs a look.
    case failed(message: String, reconnect: Bool)
    /// Done. With no runs in it, there was nothing to import.
    case done(ImportedRuns)

    struct Share: Equatable, Sendable {
        let done: Int
        let total: Int
    }

    /// How an Apple Health read of this first start stands.
    enum HealthRead: Equatable, Sendable {
        case idle
        case reading
        case ended(HealthSyncOutcome)
    }

    /// Reads the import of `source` off what is stored and what is running. The demo and "not now" import nothing.
    static func of(
        _ source: OnboardingSource?, facts: OnboardingImportFacts, sync: SyncProgress = .idle,
        hasSynced: Bool = false, health: HealthRead = .idle, importingFiles: Bool = false
    ) -> OnboardingImport {
        switch source {
        case .garmin:
            facts.garminConnected ? garmin(sync, hasSynced: hasSynced, found: facts.found) : .notConnected
        case .appleHealth:
            facts.healthOn ? appleHealth(health, found: facts.found) : .notConnected
        case .files:
            files(importing: importingFiles, found: facts.found)
        case .demo, .later, nil:
            .notConnected
        }
    }

    private static func garmin(_ sync: SyncProgress, hasSynced: Bool, found: ImportedRuns) -> OnboardingImport {
        switch sync {
        case .running(let phase, let done, let total):
            .running(
                label: phase.label, share: total > 0 ? Share(done: done, total: total) : nil, runs: found.runs)
        // Left over from the launch, before there was a key.
        case .failed(.keyMissing): .starting
        case .failed(let reason): .failed(message: reason.message, reconnect: reason.needsUser)
        case .succeeded: .done(found)
        case .idle: hasSynced ? .done(found) : .starting
        }
    }

    private static func appleHealth(_ read: HealthRead, found: ImportedRuns) -> OnboardingImport {
        switch read {
        case .idle: .starting
        case .reading, .ended(.busy): .running(label: OnboardingText.readingHealth, share: nil, runs: found.runs)
        case .ended(.success): .done(found)
        case .ended(.off): .notConnected
        case .ended(.unavailable): .failed(message: YouText.healthUnavailable, reconnect: true)
        case .ended(.failed): .failed(message: OnboardingText.healthFailed, reconnect: false)
        }
    }

    private static func files(importing: Bool, found: ImportedRuns) -> OnboardingImport {
        if importing { return .running(label: OnboardingText.readingFiles, share: nil, runs: found.runs) }
        return found.runs > 0 ? .done(found) : .notConnected
    }

    /// Something is on its way: what is stored changes meanwhile.
    var isUnderWay: Bool {
        switch self {
        case .starting, .running: true
        case .notConnected, .failed, .done: false
        }
    }
}
