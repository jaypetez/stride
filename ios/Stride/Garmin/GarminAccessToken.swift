import Foundation

/// A Garmin access token (a JWT, valid for 24 hours) and when it expires. The value is a ``Secret``, so the token
/// never shows in a log, `print` or the debugger.
struct GarminAccessToken: Sendable, Equatable {
    let value: Secret
    /// The JWT's `exp` claim, seconds since 1970.
    let expiresAtEpochSec: Int64
}

/// Reading the token endpoint's answer, as Android's `Jwt` (core:garmin).
enum GarminTokenBody {
    /// The token endpoint answers the raw JWT as text, sometimes quoted, and some clients report a JSON
    /// `{ "access_token": … }` body. Accepts all three; nil when there is no token.
    static func token(from body: String) -> Secret? {
        let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("{") {
            guard
                let object = try? JSONSerialization.jsonObject(with: Data(trimmed.utf8)) as? [String: Any],
                let token = object["access_token"] as? String
            else { return nil }
            return Secret(token)
        }
        if trimmed.count >= 2, trimmed.hasPrefix("\""), trimmed.hasSuffix("\"") {
            return Secret(String(trimmed.dropFirst().dropLast()))
        }
        return Secret(trimmed)
    }

    /// The `exp` claim (seconds since 1970) of a JWT, read without verifying it; nil when absent or malformed.
    static func expiry(of token: Secret) -> Int64? {
        let parts = token.reveal().split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count >= 2 else { return nil }
        var payload = parts[1].replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        while !payload.count.isMultiple(of: 4) {
            payload += "="
        }
        guard
            let data = Data(base64Encoded: payload),
            let claims = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
            let exp = claims["exp"] as? NSNumber
        else { return nil }
        return exp.int64Value
    }
}
