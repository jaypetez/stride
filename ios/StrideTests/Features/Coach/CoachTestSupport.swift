import Foundation
import StrideEngine
import Synchronization

@testable import Stride

/// What the coach tests share: engine-built FACTS, fake fact sources, an Anthropic host stubbed with a `URLProtocol`
/// (the Garmin tests' ``GarminStubServer``: one fake host per test, every request recorded, no network) and a model
/// wired to them with in-memory secrets and a private `UserDefaults` suite.
enum CoachFixtures {
    static let apiKey = "sk-ant-COACH-KEY-should-never-leak-42"

    /// Stored rows for the trend: a PMC day and two runs (core:shared `TrendRequest`).
    static let trendRequest = """
        {"today":"2026-11-04",
         "dailyLoads":[{"date":"2026-11-03","load":60,"ctl":40,"atl":52.5,"tsb":-12.5}],
         "activities":[{"localDate":"2026-11-02","sport":"RUN","distanceM":10000,"durationSec":3000,"load":60},
                       {"localDate":"2026-11-01","sport":"RUN","distanceM":8000,"durationSec":2400}]}
        """

    /// The fitness-trend FACTS the engine builds from ``trendRequest``.
    static func trendFacts() throws -> CoachFacts {
        let engine = StrideEngine.shared
        let inputs = try engine.coachTrendInputs(requestJson: trendRequest) ?? ""
        return try CoachFacts(json: engine.coachTrendFacts(inputsJson: inputs, vdot: 48.3, units: .metric))
    }

    /// The coach's facts for the synced demo season's form page over four weeks (NAV-033), from the engine.
    static func formFacts(_ metric: CoachMetric) throws -> CoachFacts {
        let snapshot = try FitnessFixture.syncedSource().snapshot()
        return try CoachFacts(json: snapshot.metrics.coachFacts(metric.id, range: metric.range, units: .metric))
    }

    /// A Messages API reply with `text`.
    static func reply(_ text: String) throws -> String {
        let body: [String: Any] = [
            "content": [["type": "thinking", "thinking": "…"], ["type": "text", "text": text]],
            "stop_reason": "end_turn",
        ]
        return String(bytes: try JSONSerialization.data(withJSONObject: body), encoding: .utf8) ?? ""
    }

    /// The body a recorded request carried (URLProtocol sees it as a stream).
    static func body(of request: URLRequest) -> Data {
        if let data = request.httpBody { return data }
        guard let stream = request.httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4_096)
        while stream.hasBytesAvailable {
            let read = stream.read(&buffer, maxLength: buffer.count)
            guard read > 0 else { break }
            data.append(buffer, count: read)
        }
        return data
    }
}

/// A check-in that stops training, given or taken back at any moment of a test.
final class StopSwitch: Sendable {
    static let warning = CoachSafetyStop(messages: ["Stop training and see a clinician."], unreadable: false)

    private let state = Mutex<CoachSafetyStop?>(nil)

    var current: CoachSafetyStop? { state.withLock { $0 } }

    func set(_ stop: CoachSafetyStop?) {
        state.withLock { $0 = stop }
    }
}

/// A fact source with fixed answers per subject; the metric subject's answer is only for `metric`'s page.
struct FixedCoachFacts: CoachFactsSource {
    var facts: [CoachSubject: CoachFacts] = [:]
    var metric: CoachMetric?
    var stop = StopSwitch()

    func safetyStop() -> CoachSafetyStop? { stop.current }

    func facts(for subject: CoachSubject, activityId: Int64?) async throws -> CoachFacts? {
        facts[subject]
    }

    func facts(for metric: CoachMetric) async throws -> CoachFacts? {
        metric == self.metric ? facts[.metric] : nil
    }
}

/// A coach model on a stubbed Anthropic host, with the client's own consent check.
@MainActor
struct CoachTestbed {
    let server = GarminStubServer(token: "unused")
    let defaults: UserDefaults
    let preferences: CoachPreferences
    let secrets = InMemorySecretStore()
    let model: CoachModel
    let stop = StopSwitch()

    init(facts: [CoachSubject: CoachFacts] = [:], metric: CoachMetric? = nil, llm: (any CoachLLM)? = nil) {
        let suite = "coach-tests-\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suite) ?? .standard
        defaults.removePersistentDomain(forName: suite)
        let preferences = CoachPreferences(defaults: defaults)
        self.preferences = preferences
        let client = AnthropicClient(
            session: server.session, baseURL: server.baseURL, hasConsent: { preferences.hasAIConsent })
        model = CoachModel(
            preferences: preferences, secrets: secrets,
            source: FixedCoachFacts(facts: facts, metric: metric, stop: stop), llm: llm ?? client)
    }

    /// The requests that reached the stubbed Anthropic host.
    var messages: [URLRequest] { server.requests(containing: "v1/messages") }

    /// Turns the coach on with ``CoachFixtures/apiKey``, as the setup card does.
    func turnOn() {
        model.caveatAccepted = true
        model.keyInput = CoachFixtures.apiKey
        model.enable()
    }
}

/// An LLM whose answer waits until the test releases it, to withdraw consent while a request is in flight.
final class HeldLLM: CoachLLM {
    private let state = Mutex<(calls: Int, waiting: CheckedContinuation<Void, Never>?)>((0, nil))

    var calls: Int { state.withLock { $0.calls } }

    func complete(apiKey: Secret, system: String, user: String) async -> Result<String, CoachLLMError> {
        await withCheckedContinuation { continuation in
            state.withLock { $0 = ($0.calls + 1, continuation) }
        }
        return .success("Your fitness is building.")
    }

    /// Lets the held request answer.
    func release() {
        let waiting = state.withLock { current -> CheckedContinuation<Void, Never>? in
            defer { current.waiting = nil }
            return current.waiting
        }
        waiting?.resume()
    }
}
