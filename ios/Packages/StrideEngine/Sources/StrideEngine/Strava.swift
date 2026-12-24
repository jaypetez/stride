import Foundation
internal import StrideEngineKt

// Strava (INTEG-016). The app talks to Strava (platform I/O: URLSession, ASWebAuthenticationSession, the Keychain);
// the engine builds the OAuth URLs and forms, checks the redirect, maps the activity list and streams, picks the sync
// window, dedups against other sources, sweeps raw runs after 7 days into daily loads, and says when the coach must
// not see the data: the same core:shared code Android's Strava sync runs.

/// What Strava's redirect to `stride://localhost/strava` says.
public enum StravaCallback: Sendable, Equatable {
    /// Allowed, with the code to exchange.
    case code(String)
    /// The runner cancelled.
    case denied
    /// Allowed, but without reading activities.
    case missingScope
    /// Not this connect's redirect (wrong or stale `state`): ignore it.
    case invalid
}

/// Strava's tokens. The description hides them.
public struct StravaTokens: Sendable, Equatable, CustomStringConvertible {
    public let accessToken: String
    public let refreshToken: String
    public let expiresAtEpochSec: Int64
    /// The athlete's first name, from the code exchange only.
    public let athleteName: String?

    public init(accessToken: String, refreshToken: String, expiresAtEpochSec: Int64, athleteName: String? = nil) {
        self.accessToken = accessToken
        self.refreshToken = refreshToken
        self.expiresAtEpochSec = expiresAtEpochSec
        self.athleteName = athleteName
    }

    public var description: String { "StravaTokens(expiresAt=\(expiresAtEpochSec))" }
}

/// One page of Strava's activity list, decoded by the engine.
public struct StravaActivityPage: Sendable, Equatable {
    public let activities: [RecordedActivity]
    /// Items on the page, decoded or not: a page shorter than ``StravaEngine/pageSize()`` is the last one.
    public let itemCount: Int
    public let skipped: Int
}

/// One local day's load kept from Strava runs swept after 7 days (the `strava_swept_load` row).
public struct SweptDayLoad: Codable, Sendable, Equatable {
    public let date: String
    public let load: Double
    public let durationSec: Double
    public let distanceM: Double
    public let method: String

    public init(date: String, load: Double, durationSec: Double, distanceM: Double, method: String) {
        self.date = date
        self.load = load
        self.durationSec = durationSec
        self.distanceM = distanceM
        self.method = method
    }
}

/// A stored Strava activity's load, from its metrics row, for the sweep.
public struct StravaActivityLoad: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let load: Double
    public let method: String

    public init(activityId: Int64, load: Double, method: String) {
        self.activityId = activityId
        self.load = load
        self.method = method
    }
}

/// Strava's endpoints and the engine's Strava rules.
public struct StravaEngine: Sendable {
    public static let shared = StravaEngine()

    private var kotlin: StravaBridge { StravaBridge.shared }

    public init() {}

    private func constant(_ key: String) throws -> String {
        try Bridge.call { try kotlin.constants() }[key] ?? ""
    }

    public func redirectScheme() throws -> String { try constant("redirectScheme") }
    public func redirectUri() throws -> String { try constant("redirectUri") }
    public func callbackDomain() throws -> String { try constant("callbackDomain") }
    public func apiSettingsUrl() throws -> String { try constant("apiSettingsUrl") }
    public func tokenUrl() throws -> String { try constant("tokenUrl") }
    public func deauthorizeUrl() throws -> String { try constant("deauthorizeUrl") }
    public func apiBase() throws -> String { try constant("apiBase") }
    public func retentionDays() throws -> Int { Int(try Bridge.call { try kotlin.retentionDays() }) }
    public func maxPages() throws -> Int { Int(try Bridge.call { try kotlin.maxPages() }) }
    public func pageSize() throws -> Int { Int(try Bridge.call { try kotlin.pageSize() }) }

    public func activitiesUrl(after: Int64, page: Int) throws -> String {
        try Bridge.call { try kotlin.activitiesUrl(afterEpochSec: after, page: Int32(page)) }
    }

    public func streamsUrl(stravaId: Int64) throws -> String {
        try Bridge.call { try kotlin.streamsUrl(stravaId: stravaId) }
    }

    /// The Strava id behind a stored activity id, or nil when it is not a Strava one.
    public func stravaId(of activityId: Int64) throws -> Int64? {
        try Bridge.call { try kotlin.stravaId(activityId: activityId) }?.int64Value
    }

    // OAuth

    public func isValidClientId(_ id: String) throws -> Bool {
        try Bridge.call { try kotlin.isValidClientId(clientId: id) }
    }

    public func isValidClientSecret(_ secret: String) throws -> Bool {
        try Bridge.call { try kotlin.isValidClientSecret(secret: secret) }
    }

    /// Strava's consent page, read-only scope, redirecting to ``redirectUri()`` with `state`.
    public func authorizeUrl(clientId: String, state: String) throws -> String {
        try Bridge.call { try kotlin.authorizeUrl(clientId: clientId, state: state) }
    }

    public func isCallback(_ url: String) throws -> Bool { try Bridge.call { try kotlin.isCallback(url: url) } }

    public func callback(_ url: String, expectedState: String?) throws -> StravaCallback {
        switch try Bridge.call({ try kotlin.callbackKind(url: url, expectedState: expectedState) }) {
        case "code":
            let code = try Bridge.call { try kotlin.callbackCode(url: url, expectedState: expectedState) }
            return code.map(StravaCallback.code) ?? .invalid
        case "denied": return .denied
        case "missingScope": return .missingScope
        default: return .invalid
        }
    }

    public func tokenForm(clientId: String, clientSecret: String, code: String) throws -> String {
        try Bridge.call { try kotlin.tokenForm(clientId: clientId, clientSecret: clientSecret, code: code) }
    }

    public func refreshForm(clientId: String, clientSecret: String, refreshToken: String) throws -> String {
        try Bridge.call {
            try kotlin.refreshForm(clientId: clientId, clientSecret: clientSecret, refreshToken: refreshToken)
        }
    }

    public func deauthorizeForm(accessToken: String) throws -> String {
        try Bridge.call { try kotlin.deauthorizeForm(accessToken: accessToken) }
    }

    /// The token endpoint's answer, or nil when it is not a usable one.
    public func decodeTokens(_ body: String, previousName: String?) throws -> StravaTokens? {
        try Bridge.call { try kotlin.decodeTokens(body: body, previousName: previousName) }.map { t in
            StravaTokens(
                accessToken: t.accessToken, refreshToken: t.refreshToken, expiresAtEpochSec: t.expiresAtEpochSec,
                athleteName: t.athleteName)
        }
    }

    public func needsRefresh(_ tokens: StravaTokens, now: Int64) throws -> Bool {
        try Bridge.call {
            try kotlin.needsRefresh(
                accessToken: tokens.accessToken, refreshToken: tokens.refreshToken,
                expiresAtEpochSec: tokens.expiresAtEpochSec, nowEpochSec: now)
        }
    }

    // Mapping

    /// One page of `GET /athlete/activities`. Throws an ``EngineError`` when the body is not an array.
    public func activityPage(_ body: String) throws -> StravaActivityPage {
        let page = try Bridge.call { try kotlin.activityPage(body: body) }
        let activities = page.activities.map { a in
            RecordedActivity(
                id: a.id, name: a.name, sport: a.sport.name, startEpochSec: a.startEpochSec, timeZone: a.timeZone,
                durationSec: a.durationSec, movingTimeSec: a.movingTimeSec.double, distanceM: a.distanceM,
                elevationGainM: a.elevationGainM.double, avgHr: a.avgHr.double, maxHr: a.maxHr.double,
                avgSpeedMps: a.avgSpeedMps.double, maxSpeedMps: a.maxSpeedMps.double,
                avgCadenceSpm: a.avgCadenceSpm.double, calories: a.calories.double, source: a.source.name,
                hasStreams: a.hasStreams, isRaceFlagged: a.isRaceFlagged)
        }
        return StravaActivityPage(activities: activities, itemCount: Int(page.itemCount), skipped: Int(page.skipped))
    }

    /// The streams body of one activity, or nil when it has no time stream.
    public func streams(_ body: String, activityId: Int64, isRun: Bool) throws -> ActivityStreams? {
        let s = try Bridge.call { try kotlin.streams(body: body, activityId: activityId, isRun: isRun) }
        return s.map { s in
            ActivityStreams(
                activityId: s.activityId, timeSec: s.timeSec.doubles, heartRate: s.heartRate?.doubles,
                speedMps: s.speedMps?.doubles, distanceM: s.distanceM?.doubles, altitudeM: s.altitudeM?.doubles,
                cadenceSpm: s.cadenceSpm?.doubles)
        }
    }

    /// The "View on Strava" link of a Strava activity; nil for any other.
    public func viewOnStravaUrl(_ activity: RecordedActivity) throws -> URL? {
        let json = try Bridge.json(activity)
        return try Bridge.call { try kotlin.viewOnStravaUrl(activityJson: json) }.flatMap(URL.init(string:))
    }

    // Sync window and dedup

    /// The list's `after`: the sync window on the first sync (nil cursor), else at least the 7 days kept.
    public func listAfter(cursor: Int64?, now: Int64, windowDays: Int) throws -> Int64 {
        try Bridge.call {
            try kotlin.listAfter(
                cursorEpochSec: cursor.map { KotlinLong(value: $0) }, nowEpochSec: now, windowDays: Int32(windowDays))
        }
    }

    public func nextCursor(previous: Int64?, fetched: [RecordedActivity]) throws -> Int64? {
        let json = try Bridge.json(fetched)
        return try Bridge.call {
            try kotlin.nextCursor(previous: previous.map { KotlinLong(value: $0) }, fetchedJson: json)
        }?.int64Value
    }

    /// Whether to download the activity's streams: only runs still inside the 7 days kept.
    public func wantsStreams(_ activity: RecordedActivity, now: Int64) throws -> Bool {
        let json = try Bridge.json(activity)
        return try Bridge.call { try kotlin.wantsStreams(activityJson: json, nowEpochSec: now) }
    }

    /// Stored Strava activities the list read from `after` no longer has: deleted on Strava.
    public func gone(stored: [RecordedActivity], fetched: [RecordedActivity], after: Int64) throws -> [Int64] {
        let storedJson = try Bridge.json(stored)
        let fetchedJson = try Bridge.json(fetched)
        return try Bridge.call {
            try kotlin.gone(storedJson: storedJson, fetchedJson: fetchedJson, afterEpochSec: after)
        }.map(\.int64Value)
    }

    /// The id of a stored activity from another source that the Strava candidate duplicates (any other source wins).
    public func duplicateOf(_ candidate: RecordedActivity, among stored: [RecordedActivity]) throws -> Int64? {
        let candidateJson = try Bridge.json(candidate)
        let storedJson = try Bridge.json(stored)
        return try Bridge.call { try kotlin.duplicateOf(candidateJson: candidateJson, storedJson: storedJson) }?
            .int64Value
    }

    /// Ids of stored Strava runs that one of `others` (Garmin, Apple Health, FIT) records too: delete them.
    public func replacedBy(_ others: [RecordedActivity], stored: [RecordedActivity]) throws -> [Int64] {
        let othersJson = try Bridge.json(others)
        let storedJson = try Bridge.json(stored)
        return try Bridge.call { try kotlin.replacedBy(othersJson: othersJson, storedJson: storedJson) }.map(
            \.int64Value)
    }

    // The 7-day sweep

    /// Ids of stored Strava activities older than the 7 days kept.
    public func expiredIds(_ stored: [RecordedActivity], now: Int64) throws -> [Int64] {
        let json = try Bridge.json(stored)
        return try Bridge.call { try kotlin.expiredIds(storedJson: json, nowEpochSec: now) }.map(\.int64Value)
    }

    /// The swept days with the expired activities' loads added, by their local date (else `zone`).
    public func sweep(
        existing: [SweptDayLoad], expired: [RecordedActivity], loads: [StravaActivityLoad], zone: String
    ) throws -> [SweptDayLoad] {
        let existingJson = try Bridge.json(existing)
        let expiredJson = try Bridge.json(expired)
        let loadsJson = try Bridge.json(loads)
        return try Bridge.call {
            try kotlin.sweep(existingJson: existingJson, expiredJson: expiredJson, loadsJson: loadsJson, zone: zone)
        }.map { d in
            SweptDayLoad(
                date: d.date, load: d.dayLoad, durationSec: d.durationSec, distanceM: d.distanceM, method: d.method)
        }
    }

    // The coach (API Policy §5.3)

    /// Whether the coach must not see this activity.
    public func coachWithholds(_ activity: RecordedActivity) throws -> Bool {
        let json = try Bridge.json(activity)
        return try Bridge.call { try kotlin.activityWithheld(activityJson: json) }
    }

    /// Whether history-wide coach facts are withheld while Strava data is stored.
    public func coachWithholdsHistory(hasStravaActivities: Bool, hasSweptLoads: Bool) throws -> Bool {
        try Bridge.call {
            try kotlin.historyWithheld(hasStravaActivities: hasStravaActivities, hasSweptStravaLoads: hasSweptLoads)
        }
    }
}
