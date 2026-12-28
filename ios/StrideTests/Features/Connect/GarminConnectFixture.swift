import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// A Garmin client for Connect's tests: the token exchange accepts or refuses the pasted key, with no network.
actor GarminConnectStubClient: GarminClient {
    private(set) var exchangedKeys: [String] = []
    private(set) var clearCount = 0
    private var failure: GarminError?

    func refuse(with error: GarminError?) { failure = error }

    func exchangeToken(apiKey: Secret?) async throws(GarminError) -> GarminAccessToken {
        exchangedKeys.append(apiKey?.reveal() ?? "")
        if let failure { throw failure }
        guard let token = Secret("header.payload.signature") else { throw GarminError.parse(reason: "token") }
        return GarminAccessToken(value: token, expiresAtEpochSec: 0)
    }

    func activities(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [RecordedActivity] {
        throw GarminError.http(code: 404)
    }

    func activityDetail(id: Int64) async throws(GarminError) -> RecordedActivity {
        throw GarminError.http(code: 404)
    }

    func fitFile(activityID: Int64) async throws(GarminError) -> Data {
        throw GarminError.http(code: 404)
    }

    func wellness(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [DailyWellness] {
        throw GarminError.http(code: 404)
    }

    func clearToken() async {
        clearCount += 1
    }
}

/// A secret store in memory that can fail reading the Garmin key, as a broken Keychain would.
final class GarminFailingSecretStore: SecretStore {
    let inner = InMemorySecretStore()
    private let readFailure = Mutex<SecretStoreError?>(nil)

    func failReads(with error: SecretStoreError?) {
        readFailure.withLock { $0 = error }
    }

    func secret(for key: SecretKey) throws -> Secret? {
        if key == .garminAPIKey, let error = readFailure.withLock({ $0 }) { throw error }
        return inner.secret(for: key)
    }

    func setSecret(_ secret: Secret, for key: SecretKey) throws {
        inner.setSecret(secret, for: key)
    }

    func removeSecret(for key: SecretKey) throws {
        readFailure.withLock { $0 = nil }
        inner.removeSecret(for: key)
    }

    func removeAll() throws {
        inner.removeAll()
    }
}

/// Counts the syncs Connect starts.
@MainActor
final class GarminSyncCounter {
    private(set) var started = 0

    func start() { started += 1 }
}

/// Connect's model on an in-memory store, its own preferences and a clock pinned to 2026-12-10.
@MainActor
struct GarminConnectHarness {
    static let today = "2026-12-10"

    let client = GarminConnectStubClient()
    let secrets = GarminFailingSecretStore()
    let preferences: SyncPreferences
    let syncs = GarminSyncCounter()
    let model: GarminConnectModel

    init(syncsKeyFound: Bool = false) throws {
        guard let defaults = UserDefaults(suiteName: "connect.tests.\(UUID().uuidString)") else {
            throw GarminError.parse(reason: "no defaults")
        }
        preferences = SyncPreferences(defaults: defaults)
        let instant = try Date("2026-12-10T12:00:00Z", strategy: .iso8601)
        let syncs = syncs
        model = GarminConnectModel(
            client: client, store: GarminConnectionStore(secrets: secrets, preferences: preferences),
            clock: .pinned(at: instant, zone: .gmt), syncsKeyFound: syncsKeyFound, startSync: { syncs.start() })
    }

    var store: GarminConnectionStore { GarminConnectionStore(secrets: secrets, preferences: preferences) }

    /// A key Garmin accepted, expiring `days` days from today.
    func connected(expiringIn days: Int) throws {
        let expiry = try #require(GarminKeyDates.adding(.day, days, to: Self.today))
        let key = try #require(Secret("gpk-test"))
        try store.save(key: key, expiry: expiry)
        model.reload()
    }
}
