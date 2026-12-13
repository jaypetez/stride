import Foundation

/// Why the coach could not answer (Android `CoachLlmError`). No case carries the API key.
enum CoachLLMError: Error, Equatable, Sendable {
    /// The user has not allowed (or has withdrawn) sending data to Anthropic: nothing was sent.
    case noConsent
    case invalidKey
    case rateLimited
    case overloaded
    case network
    case refused
    /// The model id was retired or is unknown to this key (HTTP 404, or a 400 naming the model).
    case modelUnavailable
    case failed(String)
}

/// A one-shot text completion. Tests stub the transport with a `URLProtocol`, or replace the whole client.
protocol CoachLLM: Sendable {
    func complete(apiKey: Secret, system: String, user: String) async -> Result<String, CoachLLMError>
}

/// The Messages API request body (Android `MessagesRequest`): the model, the system prompt and one user turn.
struct MessagesRequest: Codable, Equatable, Sendable {
    struct Message: Codable, Equatable, Sendable {
        let role: String
        let content: String
    }

    struct OutputConfig: Codable, Equatable, Sendable {
        let effort: String
    }

    let model: String
    let maxTokens: Int
    let system: String
    let messages: [Message]
    let outputConfig: OutputConfig

    enum CodingKeys: String, CodingKey {
        case model
        case maxTokens = "max_tokens"
        case system
        case messages
        case outputConfig = "output_config"
    }
}

/// Calls the Anthropic Messages API directly from the device with the user's own key (`POST /v1/messages`), as
/// Android's `OkHttpAnthropicClient` does: same model, version, token limit and effort. Nothing here logs; the key is
/// read from its ``Secret`` only to set the `x-api-key` header.
///
/// `hasConsent` is read right before every request: without the user's permission to send data to Anthropic (App
/// Review 5.1.2(i)) the client returns ``CoachLLMError/noConsent`` and sends nothing.
struct AnthropicClient: CoachLLM {
    /// A literal URL always parses; the fallback only keeps the code free of `!`.
    static let defaultBaseURL = URL(string: "https://api.anthropic.com") ?? URL(fileURLWithPath: "/")
    static let apiVersion = "2023-06-01"
    /// Fast and cheap: the coach only rephrases computed facts (Android `DEFAULT_MODEL`).
    static let defaultModel = "claude-haiku-5-5"
    static let maxTokens = 1024

    let session: URLSession
    var baseURL: URL = Self.defaultBaseURL
    var model: String = Self.defaultModel
    let hasConsent: @Sendable () -> Bool

    static func request(model: String, system: String, user: String) -> MessagesRequest {
        MessagesRequest(
            model: model, maxTokens: maxTokens, system: system,
            messages: [MessagesRequest.Message(role: "user", content: user)],
            outputConfig: MessagesRequest.OutputConfig(effort: "low"))
    }

    func complete(apiKey: Secret, system: String, user: String) async -> Result<String, CoachLLMError> {
        guard hasConsent() else { return .failure(.noConsent) }
        var request = URLRequest(url: baseURL.appending(path: "v1/messages"))
        request.httpMethod = "POST"
        request.setValue(apiKey.reveal(), forHTTPHeaderField: "x-api-key")
        request.setValue(Self.apiVersion, forHTTPHeaderField: "anthropic-version")
        request.setValue("application/json", forHTTPHeaderField: "content-type")
        do {
            request.httpBody = try JSONEncoder().encode(Self.request(model: model, system: system, user: user))
        } catch {
            return .failure(.failed("unencodable request"))
        }
        let data: Data
        let response: URLResponse
        do {
            // Cancelling the task (leaving the screen, withdrawing consent) cancels the request.
            (data, response) = try await session.data(for: request)
        } catch {
            return .failure(.network)
        }
        guard let http = response as? HTTPURLResponse else { return .failure(.network) }
        return Self.result(status: http.statusCode, body: data)
    }

    /// Maps an HTTP answer as Android does.
    static func result(status: Int, body: Data) -> Result<String, CoachLLMError> {
        switch status {
        case 200..<300:
            return parse(body)
        case 401, 403:
            return .failure(.invalidKey)
        case 404:
            return .failure(.modelUnavailable)
        case 400 where mentionsModel(body):
            return .failure(.modelUnavailable)
        case 429:
            return .failure(.rateLimited)
        case 500...:
            return .failure(.overloaded)
        default:
            return .failure(.failed("HTTP \(status)"))
        }
    }

    /// A 400 whose error message names the model (e.g. "model: claude-… not found").
    static func mentionsModel(_ body: Data) -> Bool {
        let text = String(bytes: body, encoding: .utf8) ?? ""
        return text.range(of: #"\bmodel\b"#, options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// The reply's text blocks (thinking blocks, if any, are skipped).
    static func parse(_ body: Data) -> Result<String, CoachLLMError> {
        guard let response = try? JSONDecoder().decode(MessagesResponse.self, from: body) else {
            return .failure(.failed("unreadable reply"))
        }
        let text = (response.content ?? []).filter { $0.type == "text" }.compactMap(\.text).joined()
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if response.stopReason == "refusal" { return .failure(.refused) }
        if text.isEmpty { return .failure(.failed("empty reply")) }
        return .success(text)
    }
}

/// The Messages API reply: its content blocks and why it stopped.
private struct MessagesResponse: Decodable {
    struct Block: Decodable {
        let type: String
        let text: String?
    }

    let content: [Block]?
    let stopReason: String?

    enum CodingKeys: String, CodingKey {
        case content
        case stopReason = "stop_reason"
    }
}
