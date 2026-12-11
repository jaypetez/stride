import Foundation

/// The secrets Stride keeps, named as on Android (`SecretStore.kt`) so the two
/// apps describe the same things the same way.
///
/// Only secrets belong here. Plain preferences (units, sync window, demo mode,
/// coach enabled, last sync) go in `UserDefaults`.
enum SecretKey: String, CaseIterable, Sendable {
    /// The Garmin Personal API key the user pasted.
    case garminAPIKey = "garmin_api_key"
    /// The expiry date the user entered for that key.
    case garminAPIKeyExpiry = "garmin_api_key_expiry"
    /// The cached Garmin access token.
    case garminAccessToken = "garmin_access_token"
    /// When the cached access token expires.
    case garminAccessTokenExpiry = "garmin_access_token_expiry"
    /// The optional Anthropic key for the bring-your-own-key coach.
    case anthropicAPIKey = "anthropic_api_key"
}

/// A secret value that never shows itself in logs, `print`, string
/// interpolation, `dump` or the debugger's description.
///
/// Read the value only where it is sent, with ``reveal()``.
struct Secret: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    /// What every description of a secret prints instead of its value.
    static let redacted = "Secret(<redacted>)"

    private let storage: String

    /// Trims surrounding whitespace and newlines, as Android does, so a pasted
    /// key with a trailing newline still works. A blank value is not a secret.
    init?(_ value: String) {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        storage = trimmed
    }

    /// The plain value, for the one place that sends it (an HTTP header).
    func reveal() -> String { storage }

    var description: String { Self.redacted }
    var debugDescription: String { Self.redacted }
    var customMirror: Mirror { Mirror(self, children: [:], displayStyle: .struct) }
}

/// Why a secret could not be read, written or deleted. The descriptions name
/// the key and the status, never the value.
enum SecretStoreError: Error, Equatable, CustomStringConvertible {
    /// A Keychain call returned an unexpected `OSStatus`.
    case keychain(operation: String, status: OSStatus)
    /// A stored item was not UTF-8 text.
    case undecodable(SecretKey)

    var description: String {
        switch self {
        case .keychain(let operation, let status):
            "Keychain \(operation) failed with OSStatus \(status)"
        case .undecodable(let key):
            "The stored \(key.rawValue) is not UTF-8 text"
        }
    }
}

/// Where Stride keeps its secrets: the Keychain in the app
/// (``KeychainSecretStore``), memory in tests and previews
/// (``InMemorySecretStore``).
///
/// The calls are synchronous and may block briefly; call them off the main
/// actor when that matters.
protocol SecretStore: Sendable {
    /// The stored secret, or `nil` when there is none.
    func secret(for key: SecretKey) throws -> Secret?
    /// Stores or replaces the secret.
    func setSecret(_ secret: Secret, for key: SecretKey) throws
    /// Removes the secret; removing a missing secret is not an error.
    func removeSecret(for key: SecretKey) throws
    /// Removes every secret. "Delete all data" (IOS-050) calls this.
    func removeAll() throws
}
