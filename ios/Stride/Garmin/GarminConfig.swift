import Foundation

/// The Garmin client's tuning, the same values as Android's `GarminConfig` (core:garmin). The base URL is
/// configurable so tests can point the client at a `URLProtocol` stub.
struct GarminConfig: Sendable {
    /// The Personal API host. A literal URL always parses; the fallback only keeps the code free of `!`.
    static let defaultBaseURL = URL(string: "https://personal.connectapi.garmin.com") ?? URL(fileURLWithPath: "/")
    /// Sent on every request so Garmin can identify the client (docs/garmin/personal-api.md).
    static let defaultUserAgent = "Stride-iOS"

    var baseURL: URL = Self.defaultBaseURL
    /// Every ranged call spans at most this many days (docs/garmin/personal-api.md).
    var maxWindowDays: Int = 28
    /// Activity search page size; Garmin answers 500 above about 45.
    var pageSize: Int = 20
    /// Retries for 408, 429, 5xx and network errors, after the first attempt.
    var maxRetries: Int = 3
    var initialBackoffMs: Int64 = 1_000
    var maxBackoffMs: Int64 = 30_000
    /// Re-exchange the key this long before the token's `exp`.
    var tokenRefreshMarginSec: Int64 = 300
    var userAgent: String = Self.defaultUserAgent
}

/// The Personal API's paths (docs/garmin/personal-api.md), as Android's `OkHttpGarminClient` companion.
enum GarminPath {
    static let token = "personalapitoken-service/personal-api/personal-api-key/token"
    static let activities = "activitylist-service/activities/search/activities"
    static let detail = "activity-service/activity"
    static let fit = "download-service/files/activity"
    static let dailies = "usersummary-service/v2/dailysummaries"
    static let sleep = "sleep-service/sleep/dailySleepSummariesByDate"
    static let hrv = "hrv-service/hrv/daily"
    static let stress = "usersummary-service/stats/stress/daily"
    static let weight = "weight-service/weight/range"
}
