/// Why a Garmin call failed, typed as Android's `GarminError` (core:garmin) so both apps react the same way.
///
/// Descriptions never contain the API key or the access token, so they are safe to log or show (MVP-003, IOS-030).
enum GarminError: Error, Equatable, Sendable, CustomStringConvertible {
    /// No key has been stored yet.
    case keyMissing
    /// The key was rejected: revoked, expired or mistyped. Sync stops and the Connect screen is flagged.
    case keyInvalid
    /// No connectivity, DNS, TLS or a timeout. `reason` names the error kind only.
    case network(reason: String)
    /// Still throttled (HTTP 429) after the bounded retries.
    case rateLimited(retryAfterSec: Int64?)
    /// HTTP 5xx after the bounded retries.
    case server(code: Int)
    /// Any other non-success status.
    case http(code: Int)
    /// The body could not be decoded.
    case parse(reason: String)

    /// Errors that stop a sync rather than being skipped: the key, throttling or connectivity (as Android).
    var stopsSync: Bool {
        switch self {
        case .keyMissing, .keyInvalid, .rateLimited, .network:
            true
        case .server, .http, .parse:
            false
        }
    }

    var description: String {
        switch self {
        case .keyMissing:
            "GarminError.keyMissing"
        case .keyInvalid:
            "GarminError.keyInvalid"
        case .network(let reason):
            "GarminError.network(\(reason))"
        case .rateLimited(let seconds):
            "GarminError.rateLimited(\(seconds.map(String.init) ?? "nil"))"
        case .server(let code):
            "GarminError.server(\(code))"
        case .http(let code):
            "GarminError.http(\(code))"
        case .parse(let reason):
            "GarminError.parse(\(reason))"
        }
    }
}
