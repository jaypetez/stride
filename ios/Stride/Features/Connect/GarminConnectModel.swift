import Foundation
import Observation

/// Why a key could not be connected (Android `ConnectError`).
enum GarminConnectError: Equatable, Sendable {
    case emptyKey
    case invalidKey
    case network
    case rateLimited
    case server(code: Int)
    case http(code: Int)
    case parse
    /// Saving or deleting on the device failed (the Keychain refused).
    case saveFailed

    /// The error the token exchange's failure shows (Android `toConnectError`).
    init(_ error: GarminError) {
        switch error {
        case .keyMissing, .keyInvalid:
            self = .invalidKey
        case .network:
            self = .network
        case .rateLimited:
            self = .rateLimited
        case .server(let code):
            self = .server(code: code)
        case .http(let code):
            self = .http(code: code)
        case .parse:
            self = .parse
        }
    }

    var message: String {
        switch self {
        case .emptyKey: GarminConnectText.errorEmpty
        case .invalidKey: GarminConnectText.errorInvalid
        case .network: GarminConnectText.errorNetwork
        case .rateLimited: GarminConnectText.errorRateLimited
        case .server(let code): GarminConnectText.errorServer(code)
        case .http(let code): GarminConnectText.errorHttp(code)
        case .parse: GarminConnectText.errorParse
        case .saveFailed: GarminConnectText.errorSaveFailed
        }
    }
}

/// How the connected key stands, spelled out on the screen, never by colour alone (Android AUD-035).
enum GarminKeyStatus: Equatable, Sendable {
    case connected
    case expiringSoon
    case expired

    var label: String {
        switch self {
        case .connected: GarminConnectText.statusConnected
        case .expiringSoon: GarminConnectText.statusExpiringSoon
        case .expired: GarminConnectText.statusExpired
        }
    }
}

/// Connect Garmin's state and actions (IOS-033), the Swift twin of Android's `ConnectViewModel`: paste a Personal
/// API key, choose its lifetime (or pick the exact expiry day), connect (Garmin checks the key before anything is
/// stored), then the first sync starts. Rejected, expired, expiring and lost keys all lead back to the key form.
///
/// The pasted key lives only in ``keyInput`` until it is saved to the Keychain; it is never logged or restored.
@MainActor
@Observable
final class GarminConnectModel {
    /// The connected card warns this many days before the key expires (Android `EXPIRY_WARNING_DAYS`).
    nonisolated static let warningDays = 14

    enum Load: Equatable {
        case loading
        case failed
        case loaded(GarminConnection)
    }

    private(set) var load: Load = .loading
    /// Today, `YYYY-MM-DD`, from the app's clock.
    private(set) var today: String
    private(set) var keyInput = ""
    var keyVisible = false
    private(set) var lifetime: GarminKeyLifetime = .days90
    /// The expiry day the key will be saved with, `YYYY-MM-DD`: never before today.
    private(set) var expiry: String
    private(set) var connecting = false
    private(set) var error: GarminConnectError?
    var showDisconnect = false
    private(set) var disconnecting = false

    private let client: any GarminClient
    private let store: GarminConnectionStore
    private let clock: StrideClock
    private let startSync: @MainActor () -> Void
    /// Until the first read: a key that is there already is synced too.
    private var syncsKeyFound: Bool

    /// - Parameters:
    ///   - startSync: runs after a key is saved: schedules the daily sync and starts the first one.
    ///   - syncsKeyFound: starts it for a key that is there when the page opens too (the first start, IOS-135).
    init(
        client: any GarminClient, store: GarminConnectionStore, clock: StrideClock,
        syncsKeyFound: Bool = false, startSync: @escaping @MainActor () -> Void = {}
    ) {
        self.client = client
        self.store = store
        self.clock = clock
        self.syncsKeyFound = syncsKeyFound
        self.startSync = startSync
        today = clock.today
        expiry = GarminKeyLifetime.days90.expiry(from: clock.today)
    }

    // MARK: Derived state

    var connection: GarminConnection? {
        if case .loaded(let connection) = load { return connection }
        return nil
    }

    var isConnected: Bool { connection?.hasKey ?? false }

    /// Days from today to the stored key's expiry; negative once it has passed, nil when unknown.
    var daysLeft: Int? {
        guard isConnected, let expiry = connection?.keyExpiry else { return nil }
        return GarminKeyDates.days(from: today, to: expiry)
    }

    var isExpired: Bool { (daysLeft ?? 0) < 0 }

    var isExpiringSoon: Bool {
        guard let daysLeft else { return false }
        return (0...Self.warningDays).contains(daysLeft)
    }

    var isRejected: Bool { connection?.keyRejected ?? false }

    var isKeyLost: Bool { (connection?.keyLost ?? false) && !isConnected }

    /// Connected users still see the key form when the key needs replacing (Android `needsNewKey`).
    var needsNewKey: Bool { !isConnected || isExpired || isExpiringSoon || isRejected }

    var status: GarminKeyStatus {
        if isExpired { return .expired }
        if isExpiringSoon { return .expiringSoon }
        return .connected
    }

    /// What the connected card says about the expiry.
    var expiryText: String {
        guard let expiry = connection?.keyExpiry, let daysLeft else { return GarminConnectText.expiryUnset }
        let day = GarminKeyDates.display(expiry)
        if daysLeft < 0 { return GarminConnectText.expiredOn(day) }
        if daysLeft == 0 { return GarminConnectText.expiresToday }
        return GarminConnectText.expiresOn(day, days: daysLeft)
    }

    /// The latest day the picker offers: Garmin keys last at most a year, with headroom (Android `MAX_KEY_YEARS`).
    var latestExpiry: String { GarminKeyDates.adding(.year, 2, to: today) ?? today }

    // MARK: Events

    /// Reads the connection from the device; an unreadable one shows "Try again".
    func reload() {
        today = clock.today
        do {
            load = .loaded(try store.load())
        } catch {
            load = .failed
        }
        // A day picked on an earlier day may now be in the past; never save one (Android AUD-037).
        if expiry < today {
            expiry = lifetime.expiry(from: today)
        }
        guard syncsKeyFound, let connection else { return }
        syncsKeyFound = false
        // An expired key too: its sync says that it needs a new one.
        if connection.hasKey { startSync() }
    }

    func setKey(_ key: String) {
        keyInput = key
        error = nil
    }

    func choose(_ lifetime: GarminKeyLifetime) {
        self.lifetime = lifetime
        expiry = lifetime.expiry(from: clock.today)
    }

    /// The picker only offers today or later; clamped anyway so a stale day is never saved.
    func pick(expiry day: String) {
        expiry = max(day, clock.today)
    }

    /// Checks the pasted key with Garmin, saves it with its expiry, and starts the first sync. Every path clears the
    /// spinner (Android AUD-030).
    func connect() async {
        guard !connecting else { return }
        guard let key = Secret(keyInput) else {
            error = .emptyKey
            return
        }
        connecting = true
        error = nil
        defer { connecting = false }
        do throws(GarminError) {
            _ = try await client.exchangeToken(apiKey: key)
        } catch {
            self.error = GarminConnectError(error)
            return
        }
        do {
            try store.save(key: key, expiry: expiry)
        } catch {
            self.error = .saveFailed
            return
        }
        // A token cached for the old key must not be used with the new one.
        await client.clearToken()
        keyInput = ""
        keyVisible = false
        reload()
        startSync()
    }

    /// Removes the key and the cached token; synced data stays (deleting it is "Delete all data", IOS-050).
    func disconnect() async {
        disconnecting = true
        error = nil
        defer {
            disconnecting = false
            showDisconnect = false
        }
        do {
            try store.forget()
        } catch {
            self.error = .saveFailed
            return
        }
        await client.clearToken()
        reload()
    }
}
