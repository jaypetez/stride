import Foundation
import Synchronization

@testable import Stride

/// A recorded HTTP answer for the Garmin stub.
struct StubResponse: Sendable {
    var status: Int
    var body: Data
    var headers: [String: String] = [:]

    static func ok(_ text: String) -> StubResponse { StubResponse(status: 200, body: Data(text.utf8)) }

    static func ok(_ data: Data) -> StubResponse { StubResponse(status: 200, body: data) }

    static func code(_ status: Int, headers: [String: String] = [:]) -> StubResponse {
        StubResponse(status: status, body: Data("{}".utf8), headers: headers)
    }

    /// No connectivity: the request fails with this URL error instead of answering.
    static let offline = StubResponse(status: -1, body: Data())
}

/// One fake Garmin host for one test, answered by ``GarminStubProtocol`` without touching the network (IOS-030).
///
/// Routes are path fragments; the longest one contained in the request path answers, with a queue of responses
/// whose last one repeats (as Android's MockWebServer dispatcher in `OkHttpGarminClientTest`). The token path
/// answers the recorded token fixture unless a test routes it. Every request is recorded.
final class GarminStubServer: Sendable {
    let host = "garmin-\(UUID().uuidString.lowercased()).test"
    let session: URLSession

    private struct State {
        var routes: [String: [StubResponse]] = [:]
        var requests: [URLRequest] = []
        var tokenCount = 0
    }

    private let state = Mutex(State())
    private let token: String

    init(token: String) {
        self.token = token
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [GarminStubProtocol.self]
        session = URLSession(configuration: configuration)
        GarminStubProtocol.register(self)
    }

    var baseURL: URL { URL(string: "https://\(host)") ?? URL(fileURLWithPath: "/") }

    var requests: [URLRequest] { state.withLock { $0.requests } }

    /// How many times the token endpoint answered with a token.
    var tokenCount: Int { state.withLock { $0.tokenCount } }

    func route(_ path: String, _ responses: StubResponse...) {
        state.withLock { $0.routes[path] = responses }
    }

    /// The requests whose path contains `fragment`.
    func requests(containing fragment: String) -> [URLRequest] {
        requests.filter { $0.url?.path.contains(fragment) ?? false }
    }

    fileprivate func respond(to request: URLRequest) -> StubResponse {
        state.withLock { current in
            current.requests.append(request)
            let path = request.url?.path ?? ""
            guard let key = current.routes.keys.filter({ path.contains($0) }).max(by: { $0.count < $1.count }) else {
                if path.hasSuffix("/token") {
                    current.tokenCount += 1
                    return .ok(token)
                }
                return .code(404)
            }
            var queue = current.routes[key] ?? []
            let response = queue.count > 1 ? queue.removeFirst() : queue.first ?? .code(404)
            current.routes[key] = queue
            if path.hasSuffix("/token"), response.status == 200 { current.tokenCount += 1 }
            return response
        }
    }
}

/// Answers requests for registered ``GarminStubServer`` hosts. Tests run in parallel, so each server has its own
/// host and the protocol looks the server up by host. Servers stay registered for the life of the test process.
final class GarminStubProtocol: URLProtocol {
    private static let servers = Mutex<[String: GarminStubServer]>([:])

    static func register(_ server: GarminStubServer) {
        servers.withLock { $0[server.host] = server }
    }

    private static func server(for request: URLRequest) -> GarminStubServer? {
        guard let host = request.url?.host else { return nil }
        return servers.withLock { $0[host] }
    }

    override static func canInit(with request: URLRequest) -> Bool {
        server(for: request) != nil
    }

    override static func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        guard let url = request.url, let server = Self.server(for: request) else {
            client?.urlProtocol(self, didFailWithError: URLError(.unsupportedURL))
            return
        }
        let answer = server.respond(to: request)
        guard answer.status >= 0 else {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        guard
            let response = HTTPURLResponse(
                url: url, statusCode: answer.status, httpVersion: "HTTP/1.1", headerFields: answer.headers)
        else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: answer.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

/// Android's Garmin fixtures (android/core/garmin/src/test/resources), read from the repository: the simulator runs
/// on the Mac's file system, as the StrideEngine bridge tests read the goldens. Every fixture is synthetic: fake ids,
/// `REDACTED` names, no GPS and an unsigned `alg: none` token (see the fixtures' README.md).
enum GarminFixtures {
    static let resources: URL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Garmin
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("android/core/garmin/src/test/resources")

    static func data(_ path: String) throws -> Data {
        try Data(contentsOf: resources.appendingPathComponent(path))
    }

    static func text(_ name: String) throws -> String {
        String(bytes: try data("fixtures/\(name)"), encoding: .utf8) ?? ""
    }
}

/// What every Garmin client test starts from: its own stub host, an in-memory ``SecretStore`` holding the pasted key,
/// a pinned clock and recorded (not slept) backoff waits.
struct GarminTestbed {
    /// 2026-11-05T08:00:00Z, the fixture token's `iat`.
    static let now = Date(timeIntervalSince1970: 1_793_865_600)
    static let nowSec: Int64 = 1_793_865_600
    static let apiKey = "PERSONAL-KEY-should-never-leak-123"

    /// Records the backoff waits, in milliseconds, instead of sleeping.
    final class Sleeps: Sendable {
        private let waits = Mutex<[Int64]>([])

        var milliseconds: [Int64] { waits.withLock { $0 } }

        func record(_ duration: Duration) {
            let (seconds, attoseconds) = duration.components
            waits.withLock { $0.append(seconds * 1_000 + attoseconds / 1_000_000_000_000_000) }
        }
    }

    let server: GarminStubServer
    let secrets: InMemorySecretStore
    let sleeps = Sleeps()

    init() throws {
        server = GarminStubServer(token: try GarminFixtures.text("token.txt"))
        guard let key = Secret(Self.apiKey) else { throw URLError(.userAuthenticationRequired) }
        secrets = InMemorySecretStore([.garminAPIKey: key])
    }

    /// A client on the stub host; `tune` adjusts its config (page size, retries).
    func client(_ tune: (inout GarminConfig) -> Void = { _ in }) -> URLSessionGarminClient {
        var config = GarminConfig()
        config.baseURL = server.baseURL
        tune(&config)
        let sleeps = sleeps
        return URLSessionGarminClient(
            session: server.session, secrets: secrets, config: config, now: { Self.now },
            sleep: { sleeps.record($0) })
    }

    /// The query parameter `name` of a recorded request.
    static func query(_ request: URLRequest, _ name: String) -> String? {
        guard let url = request.url else { return nil }
        return URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == name }?.value
    }
}
