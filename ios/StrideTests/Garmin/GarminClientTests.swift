import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The Garmin Personal API client (IOS-030) against Android's recorded fixtures through a `URLProtocol` stub: no
/// test touches the network. Mirrors core:garmin's `OkHttpGarminClientTest`, so both clients answer the same way.
/// Token exchange, activities, errors and retries here; wellness, FIT files and secrets in GarminDataTests.
@Suite("Garmin client")
struct GarminClientTests {
    let bed: GarminTestbed
    var server: GarminStubServer { bed.server }
    var secrets: InMemorySecretStore { bed.secrets }
    var sleeps: GarminTestbed.Sleeps { bed.sleeps }

    init() throws {
        bed = try GarminTestbed()
    }

    private func client(_ tune: (inout GarminConfig) -> Void = { _ in }) -> URLSessionGarminClient {
        bed.client(tune)
    }

    private func day(_ text: String) throws -> GarminDay {
        try #require(GarminDay(text))
    }

    // MARK: Token exchange

    @Test("The key is exchanged at the token endpoint and the JWT's exp is the expiry")
    func exchangeSendsTheKeyAndReadsTheExpiry() async throws {
        let token = try await client().exchangeToken(apiKey: nil)
        #expect(token.expiresAtEpochSec == GarminTestbed.nowSec + 86_400)
        let request = try #require(server.requests.only)
        #expect(request.httpMethod == "POST")
        #expect(request.url?.path.hasSuffix(GarminPath.token) == true)
        #expect(request.value(forHTTPHeaderField: "Authorization") == "ApiKey \(GarminTestbed.apiKey)")
        // The token endpoint answers 406 to `Accept: application/json`.
        #expect(request.value(forHTTPHeaderField: "Accept") == "*/*")
        #expect(request.value(forHTTPHeaderField: "User-Agent") == GarminConfig.defaultUserAgent)
        // Exchanged with the stored key, so the token is cached in the SecretStore.
        #expect(secrets.secret(for: .garminAccessToken) == token.value)
        #expect(secrets.secret(for: .garminAccessTokenExpiry)?.reveal() == String(GarminTestbed.nowSec + 86_400))
    }

    @Test("An explicit key is validated without touching the cached token")
    func explicitKeyIsNotCached() async throws {
        let pasted = try #require(Secret("  pasted-key \n"))
        _ = try await client().exchangeToken(apiKey: pasted)
        #expect(server.requests.only?.value(forHTTPHeaderField: "Authorization") == "ApiKey pasted-key")
        #expect(secrets.secret(for: .garminAccessToken) == nil)
    }

    @Test("Quoted and JSON token bodies are read; a token without exp lasts 24 hours")
    func tokenBodies() async throws {
        #expect(GarminTokenBody.token(from: "\"abc.def.ghi\"\n")?.reveal() == "abc.def.ghi")
        #expect(GarminTokenBody.token(from: #"{"access_token":"abc.def.ghi"}"#)?.reveal() == "abc.def.ghi")
        #expect(GarminTokenBody.token(from: "  ") == nil)
        #expect(GarminTokenBody.token(from: "{}") == nil)
        let fixture = try #require(GarminTokenBody.token(from: try GarminFixtures.text("token.txt")))
        #expect(GarminTokenBody.expiry(of: fixture) == 1_793_952_000)

        server.route("/token", .ok("\"opaque-token\""))
        let token = try await client().exchangeToken(apiKey: nil)
        #expect(token.value.reveal() == "opaque-token")
        #expect(token.expiresAtEpochSec == GarminTestbed.nowSec + 24 * 3_600)
    }

    @Test("No stored key is keyMissing, and nothing is sent")
    func missingKey() async throws {
        secrets.removeAll()
        await #expect(throws: GarminError.keyMissing) { try await client().exchangeToken(apiKey: nil) }
        await #expect(throws: GarminError.keyMissing) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-02"))
        }
        #expect(server.requests.isEmpty)
    }

    @Test("A rejected or expired key is keyInvalid at the token endpoint (401 and 403)")
    func rejectedKey() async throws {
        server.route("/token", .code(401))
        await #expect(throws: GarminError.keyInvalid) {
            try await client().exchangeToken(apiKey: Secret("bad"))
        }
        server.route("/token", .code(403))
        await #expect(throws: GarminError.keyInvalid) {
            try await client().exchangeToken(apiKey: Secret("expired"))
        }
    }

    @Test("A cached token is reused; one about to expire is exchanged again")
    func reExchangeAfterExpiry() async throws {
        let cached = try #require(Secret("cached.token.x"))
        let inAnHour = try #require(Secret(String(GarminTestbed.nowSec + 3_600)))
        let inAMinute = try #require(Secret(String(GarminTestbed.nowSec + 60)))
        secrets.setSecret(cached, for: .garminAccessToken)
        secrets.setSecret(inAnHour, for: .garminAccessTokenExpiry)
        server.route(GarminPath.activities, .ok("[]"))
        _ = try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        #expect(server.tokenCount == 0)
        #expect(server.requests.last?.value(forHTTPHeaderField: "Authorization") == "Bearer cached.token.x")

        // Inside the 5-minute refresh margin: exchanged again before use.
        secrets.setSecret(inAMinute, for: .garminAccessTokenExpiry)
        _ = try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        #expect(server.tokenCount == 1)
        #expect(server.requests.last?.value(forHTTPHeaderField: "Authorization") != "Bearer cached.token.x")
        #expect(secrets.secret(for: .garminAccessToken) != cached)
    }

    @Test("A 401 on a data call exchanges the key once, then succeeds")
    func unauthorizedReExchangesOnce() async throws {
        server.route(GarminPath.activities, .code(401), .ok("[]"))
        _ = try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        #expect(server.tokenCount == 2)
    }

    @Test("A revoked key surfaces keyInvalid")
    func revokedKey() async throws {
        server.route(GarminPath.activities, .code(401))
        await #expect(throws: GarminError.keyInvalid) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        }
        #expect(server.tokenCount == 2)
    }

    @Test("clearToken forgets the cached token")
    func clearToken() async throws {
        let garmin = client()
        _ = try await garmin.exchangeToken(apiKey: nil)
        await garmin.clearToken()
        #expect(secrets.secret(for: .garminAccessToken) == nil)
        #expect(secrets.secret(for: .garminAccessTokenExpiry) == nil)
        #expect(secrets.secret(for: .garminAPIKey) != nil)
    }

    // MARK: Activities

    @Test("Activities are fetched in 28-day windows, newest first, de-duplicated and sorted")
    func activitiesAreWindowed() async throws {
        server.route(GarminPath.activities, .ok(try GarminFixtures.text("activities.json")))
        let activities = try await client().activities(from: day("2026-08-01"), to: day("2026-11-04"))
        let searches = server.requests(containing: "activities/search")
        // 96 days: 4 windows of at most 28 days; each answers 6 (< page size 20), so one page each.
        #expect(searches.count == 4)
        for request in searches {
            let start = try day(try #require(GarminTestbed.query(request, "startDate")))
            let end = try day(try #require(GarminTestbed.query(request, "endDate")))
            #expect(start.adding(days: 27) >= end)
            #expect(GarminTestbed.query(request, "limit") == "20")
            #expect(request.value(forHTTPHeaderField: "Authorization")?.hasPrefix("Bearer ") == true)
            #expect(request.value(forHTTPHeaderField: "Accept") == "application/json")
            #expect(request.value(forHTTPHeaderField: "User-Agent") == GarminConfig.defaultUserAgent)
        }
        #expect(GarminTestbed.query(try #require(searches.first), "endDate") == "2026-11-04")
        #expect(activities.count == 6)
        #expect(server.tokenCount == 1)
        #expect(activities.contains { $0.sport == "RUN" })
        #expect(activities.contains { $0.sport == "CYCLE" })
        #expect(activities.map(\.startEpochSec) == activities.map(\.startEpochSec).sorted(by: >))
        #expect(activities.filter(\.isRaceFlagged).map(\.id) == [900_000_001])
    }

    @Test("A full page asks for the next one")
    func fullPagesArePaged() async throws {
        server.route(GarminPath.activities, .ok(try GarminFixtures.text("activities.json")), .ok("[]"))
        _ = try await client { $0.pageSize = 6 }.activities(from: day("2026-11-01"), to: day("2026-11-04"))
        #expect(server.requests(containing: "search").map { GarminTestbed.query($0, "start") } == ["0", "6"])
    }

    @Test("Malformed activities are skipped and the recorded offset is kept")
    func malformedActivities() async throws {
        server.route(GarminPath.activities, .ok(try GarminFixtures.text("activities-malformed.json")))
        let activities = try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        #expect(Set(activities.map(\.id)) == [910_000_001, 910_000_006])
        let abroad = try #require(activities.first { $0.id == 910_000_001 })
        #expect(abroad.startEpochSec == 1_793_743_500)
        #expect(abroad.timeZone == "+09:00")
        #expect(activities.first { $0.id == 910_000_006 }?.timeZone == "+01:00")
    }

    @Test("A page that is not a list is a parse error")
    func pageThatIsNotAList() async throws {
        server.route(GarminPath.activities, .ok(try GarminFixtures.text("error-400.json")))
        let error = await #expect(throws: GarminError.self) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        }
        guard case .parse(let reason) = error else {
            Issue.record("expected a parse error, got \(String(describing: error))")
            return
        }
        #expect(reason.hasPrefix(GarminPath.activities))
    }

    @Test("The detail endpoint maps the summary start and the IANA zone")
    func activityDetail() async throws {
        server.route(GarminPath.detail, .ok(try GarminFixtures.text("activity-detail.json")))
        let activity = try await client().activityDetail(id: 900_000_006)
        #expect(activity.id == 900_000_006)
        #expect(activity.timeZone == "Europe/Berlin")
        #expect(activity.startEpochSec == 1_793_772_300)
        #expect(server.requests.last?.url?.path.hasSuffix("\(GarminPath.detail)/900000006") == true)

        server.route(GarminPath.detail, .ok(#"{"activityId": 1}"#))
        await #expect(throws: GarminError.parse(reason: "activity has no usable start time")) {
            try await client().activityDetail(id: 1)
        }
        server.route(GarminPath.detail, StubResponse(status: 204, body: Data()))
        await #expect(throws: GarminError.http(code: 204)) { try await client().activityDetail(id: 1) }
    }

    // MARK: Errors and retries

    @Test("429 and 5xx back off exponentially, then give up")
    func backoffThenGiveUp() async throws {
        server.route(
            GarminPath.activities, .code(429, headers: ["Retry-After": "2"]), .code(503), .code(500), .code(500))
        await #expect(throws: GarminError.server(code: 500)) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        }
        // 3 retries: max(Retry-After 2 s, 1 s), then 2 s, then 4 s.
        #expect(sleeps.milliseconds == [2_000, 2_000, 4_000])
    }

    @Test("A rate limit recovers within the retry budget")
    func rateLimitRecovers() async throws {
        server.route(GarminPath.activities, .code(429), .ok("[]"))
        _ = try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        #expect(sleeps.milliseconds == [1_000])
    }

    @Test("A Retry-After beyond the cap gives up at once as rateLimited")
    func hugeRetryAfter() async throws {
        server.route(GarminPath.activities, .code(429, headers: ["Retry-After": "3600"]))
        await #expect(throws: GarminError.rateLimited(retryAfterSec: 3_600)) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-04"))
        }
        #expect(sleeps.milliseconds.isEmpty)
    }

    @Test("Retry waits never exceed the cap")
    func retryWaitsAreCapped() async throws {
        server.route(GarminPath.activities, .code(500))
        let garmin = client {
            $0.maxRetries = 6
            $0.maxBackoffMs = 5_000
        }
        await #expect(throws: GarminError.server(code: 500)) {
            try await garmin.activities(from: day("2026-11-01"), to: day("2026-11-04"))
        }
        #expect(sleeps.milliseconds == [1_000, 2_000, 4_000, 5_000, 5_000, 5_000])
    }

    @Test("Other HTTP errors are typed and not retried")
    func otherHttpErrors() async throws {
        server.route(GarminPath.activities, .code(400))
        await #expect(throws: GarminError.http(code: 400)) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-02"))
        }
        server.route(GarminPath.activities, .code(403))
        await #expect(throws: GarminError.http(code: 403)) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-02"))
        }
        #expect(sleeps.milliseconds.isEmpty)
    }

    @Test("Offline is a network error after the bounded retries")
    func offline() async throws {
        server.route(GarminPath.activities, .offline)
        let error = await #expect(throws: GarminError.self) {
            try await client().activities(from: day("2026-11-01"), to: day("2026-11-02"))
        }
        #expect(error == .network(reason: "URLError(\(URLError.Code.notConnectedToInternet.rawValue))"))
        #expect(sleeps.milliseconds == [1_000, 2_000, 4_000])
    }

    @Test("A cancelled sync is not retried or held in a backoff")
    func cancelledIsNotRetried() async throws {
        server.route(GarminPath.activities, .offline)
        let garmin = client()
        let from = try day("2026-11-01")
        let end = try day("2026-11-02")
        let task = Task { () async -> GarminError? in
            withUnsafeCurrentTask { $0?.cancel() }
            do throws(GarminError) {
                _ = try await garmin.activities(from: from, to: end)
                return nil
            } catch {
                return error
            }
        }
        let error = await task.value
        #expect(error != nil)
        #expect(sleeps.milliseconds.isEmpty)
    }
}

extension Array {
    /// The single element, or nil when there are none or several.
    fileprivate var only: Element? { count == 1 ? first : nil }
}
