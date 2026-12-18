import Foundation
import StrideEngine

/// The Garmin Personal API from the phone (ADR 0012, IOS-030): the Swift twin of Android's `GarminClient`
/// (core:garmin, MVP-003, docs/garmin/personal-api.md).
///
/// Ranged calls are split into windows of at most ``GarminConfig/maxWindowDays`` days internally; callers can pass
/// any range. Responses decode in the shared engine (`StrideEngine`), so sync sees the same core:model activities and
/// wellness days as on Android.
protocol GarminClient: Sendable {
    /// Exchanges `apiKey` (or the stored key when nil) for a 24-hour access token. With an explicit key this
    /// validates it without touching the cached token, which is what the Connect screen uses before saving.
    func exchangeToken(apiKey: Secret?) async throws(GarminError) -> GarminAccessToken

    /// Activities that started between `start` and `end` inclusive, newest first.
    func activities(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [RecordedActivity]

    /// One activity's summary, enriched with its IANA time zone.
    func activityDetail(id: Int64) async throws(GarminError) -> RecordedActivity

    /// The original FIT file (unzipped).
    func fitFile(activityID: Int64) async throws(GarminError) -> Data

    /// Daily summaries, sleep, HRV, stress and weight merged per calendar date.
    func wellness(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [DailyWellness]

    /// Forgets the cached access token (on disconnect or a key change).
    func clearToken() async
}

/// ``GarminClient`` on `URLSession`.
///
/// The pasted key and the cached token live in the ``SecretStore`` (the Keychain in the app) and are read only to
/// build a request header. The client never logs, and never puts the key or token into an error or a description.
/// Like Android, each person pastes their own Personal API key: Stride never ships one.
actor URLSessionGarminClient: GarminClient {
    private let session: URLSession
    private let secrets: any SecretStore
    private let config: GarminConfig
    private let engine: StrideEngine
    private let now: @Sendable () -> Date
    private let sleep: @Sendable (Duration) async -> Void

    /// The token exchange in flight, so concurrent calls share one exchange.
    private var exchange: Task<Result<GarminAccessToken, GarminError>, Never>?

    /// - Parameters:
    ///   - now: the clock; injectable so tests pin token expiry.
    ///   - sleep: the backoff wait; injectable so tests don't actually wait.
    init(
        session: URLSession = .shared,
        secrets: any SecretStore,
        config: GarminConfig = GarminConfig(),
        engine: StrideEngine = .shared,
        now: @escaping @Sendable () -> Date = { Date() },
        sleep: @escaping @Sendable (Duration) async -> Void = { try? await Task.sleep(for: $0) }
    ) {
        self.session = session
        self.secrets = secrets
        self.config = config
        self.engine = engine
        self.now = now
        self.sleep = sleep
    }

    // MARK: Token

    func exchangeToken(apiKey: Secret?) async throws(GarminError) -> GarminAccessToken {
        guard let key = apiKey ?? storedSecret(.garminAPIKey) else { throw GarminError.keyMissing }
        var request = URLRequest(url: url(GarminPath.token))
        request.httpMethod = "POST"
        request.httpBody = Data()
        request.setValue("ApiKey \(key.reveal())", forHTTPHeaderField: "Authorization")
        // The token endpoint answers the raw JWT as text and 406 Not Acceptable to `Accept: application/json`
        // (docs/garmin/personal-api.md, "Token exchange").
        request.setValue("*/*", forHTTPHeaderField: "Accept")
        request.setValue(config.userAgent, forHTTPHeaderField: "User-Agent")
        let body = try await execute(request, isTokenCall: true)
        guard let text = String(bytes: body, encoding: .utf8), let value = GarminTokenBody.token(from: text) else {
            throw GarminError.parse(reason: "empty token response")
        }
        let expiresAt = GarminTokenBody.expiry(of: value) ?? nowEpochSec + Self.defaultTokenLifetimeSec
        let token = GarminAccessToken(value: value, expiresAtEpochSec: expiresAt)
        if apiKey == nil {
            cache(token)
        }
        return token
    }

    func clearToken() {
        try? secrets.removeSecret(for: .garminAccessToken)
        try? secrets.removeSecret(for: .garminAccessTokenExpiry)
    }

    // MARK: Data

    func activities(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [RecordedActivity] {
        var all: [RecordedActivity] = []
        for window in GarminDateWindow.split(from: start, to: end, maxDays: config.maxWindowDays) {
            var offset = 0
            while true {
                let query = [
                    URLQueryItem(name: "startDate", value: window.start.description),
                    URLQueryItem(name: "endDate", value: window.end.description),
                    URLQueryItem(name: "start", value: String(offset)),
                    URLQueryItem(name: "limit", value: String(config.pageSize)),
                ]
                let body = try await getText(url(GarminPath.activities, query: query))
                let page: GarminActivityPage
                do {
                    page = try engine.garminActivityPage(body)
                } catch {
                    throw Self.parseError(GarminPath.activities, error)
                }
                all += page.activities
                if page.itemCount < config.pageSize { break }
                offset += config.pageSize
            }
        }
        var seen = Set<Int64>()
        return all.filter { seen.insert($0.id).inserted }.sorted { $0.startEpochSec > $1.startEpochSec }
    }

    func activityDetail(id: Int64) async throws(GarminError) -> RecordedActivity {
        let body = try await getText(url("\(GarminPath.detail)/\(id)"))
        if body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { throw GarminError.http(code: 204) }
        let activity: RecordedActivity?
        do {
            activity = try engine.garminActivityDetail(body)
        } catch {
            throw Self.parseError(GarminPath.detail, error)
        }
        guard let activity else { throw GarminError.parse(reason: "activity has no usable start time") }
        return activity
    }

    func fitFile(activityID: Int64) async throws(GarminError) -> Data {
        let request = dataRequest(url("\(GarminPath.fit)/\(activityID)"), accept: "application/x-zip-compressed")
        let body = try await executeAuthorized(request)
        return try FitArchive.fitFile(from: body).get()
    }

    func wellness(from start: GarminDay, to end: GarminDay) async throws(GarminError) -> [DailyWellness] {
        var bodies = GarminWellnessBodies()
        for window in GarminDateWindow.split(from: start, to: end, maxDays: config.maxWindowDays) {
            let first = window.start.description
            let last = window.end.description
            let range = [URLQueryItem(name: "startDate", value: first), URLQueryItem(name: "endDate", value: last)]
            // Wellness is optional enrichment. One endpoint failing (a device that doesn't record it, an unconfirmed
            // response shape, a 4xx or 5xx on a range) must not abort the sync and lose the runs' fitness metrics.
            // The key, throttling and connectivity still stop it (as Android).
            if let body = try await optional(url(GarminPath.dailies, query: range)) { bodies.dailies.append(body) }
            if let body = try await optional(url(GarminPath.sleep, query: range)) { bodies.sleeps.append(body) }
            if let body = try await optional(url("\(GarminPath.hrv)/\(first)/\(last)")) { bodies.hrv.append(body) }
            if let body = try await optional(url("\(GarminPath.stress)/\(first)/\(last)")) {
                bodies.stress.append(body)
            }
            let weight = url(
                "\(GarminPath.weight)/\(first)/\(last)", query: [URLQueryItem(name: "includeAll", value: "false")])
            if let body = try await optional(weight) { bodies.weights.append(body) }
        }
        do {
            // Bodies that don't decode are skipped by the engine and named in `skipped`, as Android skips them.
            return try engine.garminWellness(bodies).days
        } catch {
            throw Self.parseError("wellness", error)
        }
    }

    // MARK: Plumbing

    private static let defaultTokenLifetimeSec: Int64 = 24 * 3_600
    /// How much of a decoder message a parse error keeps (no body content beyond the decoder's own excerpt).
    private static let parseDetailMax = 160

    private var nowEpochSec: Int64 { Int64(now().timeIntervalSince1970) }

    private func url(_ path: String, query: [URLQueryItem] = []) -> URL {
        let url = config.baseURL.appending(path: path)
        return query.isEmpty ? url : url.appending(queryItems: query)
    }

    private func dataRequest(_ url: URL, accept: String) -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.setValue(accept, forHTTPHeaderField: "Accept")
        request.setValue(config.userAgent, forHTTPHeaderField: "User-Agent")
        return request
    }

    /// GETs a JSON body as text; a 204 or an empty body is "".
    private func getText(_ url: URL) async throws(GarminError) -> String {
        let body = try await executeAuthorized(dataRequest(url, accept: "application/json"))
        guard let text = String(bytes: body, encoding: .utf8) else {
            throw GarminError.parse(reason: "\(url.path): the body is not UTF-8")
        }
        return text
    }

    /// A wellness body, or nil when the endpoint failed with an error that does not stop a sync.
    private func optional(_ url: URL) async throws(GarminError) -> String? {
        do throws(GarminError) {
            return try await getText(url)
        } catch {
            if error.stopsSync { throw error }
            return nil
        }
    }

    /// Adds the bearer token; on a 401 re-exchanges the key once, then reports ``GarminError/keyInvalid``.
    private func executeAuthorized(_ base: URLRequest) async throws(GarminError) -> Data {
        var reExchanged = false
        while true {
            let token = try await validToken(forceRefresh: reExchanged)
            var request = base
            request.setValue("Bearer \(token.value.reveal())", forHTTPHeaderField: "Authorization")
            do throws(GarminError) {
                return try await execute(request, isTokenCall: false)
            } catch {
                guard error == .keyInvalid, !reExchanged else { throw error }
                clearToken()
                reExchanged = true
            }
        }
    }

    private func validToken(forceRefresh: Bool) async throws(GarminError) -> GarminAccessToken {
        if !forceRefresh, let cached = cachedToken(),
            cached.expiresAtEpochSec - config.tokenRefreshMarginSec > nowEpochSec
        {
            return cached
        }
        if let exchange {
            return try await exchange.value.get()
        }
        let task = Task { () async -> Result<GarminAccessToken, GarminError> in
            do throws(GarminError) {
                return .success(try await self.exchangeToken(apiKey: nil))
            } catch {
                return .failure(error)
            }
        }
        exchange = task
        defer { exchange = nil }
        return try await task.value.get()
    }

    /// Executes with bounded exponential backoff on 408, 429, 5xx and network errors.
    private func execute(_ request: URLRequest, isTokenCall: Bool) async throws(GarminError) -> Data {
        var attempt = 0
        var backoffMs = config.initialBackoffMs
        while true {
            let outcome = await send(request, isTokenCall: isTokenCall)
            // A cancelled task (iOS ended the background refresh) fails with URLError.cancelled: never retry it,
            // and never wait out a backoff the cancellation cannot interrupt (#861).
            guard case .failure(let error) = outcome, let retryAfterMs = Self.retryDelayMs(error),
                attempt < config.maxRetries, !Task.isCancelled
            else { return try outcome.get() }
            // A Retry-After beyond the cap (say 3600 s) would park the sync for an hour: give up now with
            // rateLimited and let the scheduler retry later (AUD-026).
            if retryAfterMs > config.maxBackoffMs { throw error }
            await sleep(.milliseconds(min(max(retryAfterMs, backoffMs), config.maxBackoffMs)))
            backoffMs = min(backoffMs * 2, config.maxBackoffMs)
            attempt += 1
        }
    }

    private func send(_ request: URLRequest, isTokenCall: Bool) async -> Result<Data, GarminError> {
        let result: (Data, URLResponse)
        do {
            result = try await session.data(for: request)
        } catch let error as URLError {
            // Only the error code: a URLError's description can echo the URL, never headers, but keep it minimal.
            return .failure(.network(reason: "URLError(\(error.code.rawValue))"))
        } catch {
            return .failure(.network(reason: String(describing: type(of: error))))
        }
        let (data, response) = result
        guard let http = response as? HTTPURLResponse else { return .failure(.network(reason: "not HTTP")) }
        return Self.classify(
            status: http.statusCode, body: data, retryAfter: http.value(forHTTPHeaderField: "Retry-After"),
            isTokenCall: isTokenCall)
    }

    // MARK: Secrets

    private func storedSecret(_ key: SecretKey) -> Secret? {
        // An unreadable Keychain item is treated as missing: the Connect screen asks for the key again.
        try? secrets.secret(for: key)
    }

    private func cachedToken() -> GarminAccessToken? {
        guard
            let value = storedSecret(.garminAccessToken),
            let expiry = storedSecret(.garminAccessTokenExpiry).flatMap({ Int64($0.reveal()) })
        else { return nil }
        return GarminAccessToken(value: value, expiresAtEpochSec: expiry)
    }

    private func cache(_ token: GarminAccessToken) {
        // A token that cannot be cached is still used; the next call exchanges the key again.
        guard let expiry = Secret(String(token.expiresAtEpochSec)) else { return }
        try? secrets.setSecret(token.value, for: .garminAccessToken)
        try? secrets.setSecret(expiry, for: .garminAccessTokenExpiry)
    }
}

// Pure response handling, shared by every call (as Android's `classify` and `retryDelayMs`).
extension URLSessionGarminClient {
    private static func parseError(_ path: String, _ error: any Error) -> GarminError {
        let message = (error as? EngineError)?.message ?? String(describing: type(of: error))
        let detail = message.split(whereSeparator: \.isNewline).first.map { String($0.prefix(parseDetailMax)) } ?? ""
        return .parse(reason: "\(path): \(detail)")
    }

    /// An HTTP answer as data or a typed error: 401 (and 403 from the token endpoint) is a rejected key.
    static func classify(status: Int, body: Data, retryAfter: String?, isTokenCall: Bool) -> Result<Data, GarminError> {
        switch status {
        case 204:
            .success(Data())
        case 200..<300:
            .success(body)
        case 401:
            .failure(.keyInvalid)
        case 403 where isTokenCall:
            .failure(.keyInvalid)
        case 429:
            .failure(.rateLimited(retryAfterSec: retryAfter.flatMap { Int64($0.trimmingCharacters(in: .whitespaces)) }))
        case 500...:
            .failure(.server(code: status))
        default:
            .failure(.http(code: status))
        }
    }

    /// How long to wait before retrying `error`, or nil when it is not retried.
    private static func retryDelayMs(_ error: GarminError) -> Int64? {
        switch error {
        case .rateLimited(let seconds):
            let clamped = min(max(seconds ?? 0, 0), Int64.max / 1_000)
            return clamped * 1_000
        case .server, .network:
            return 0
        case .http(let code):
            return code == 408 ? 0 : nil
        case .keyMissing, .keyInvalid, .parse:
            return nil
        }
    }
}
