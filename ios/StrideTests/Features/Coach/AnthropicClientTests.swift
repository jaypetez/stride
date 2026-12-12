import Foundation
import Testing

@testable import Stride

/// The Messages API client (IOS-051, Android `OkHttpAnthropicClientTest`) against a `URLProtocol` stub: no network.
@Suite("Anthropic client")
struct AnthropicClientTests {
    private let server = GarminStubServer(token: "unused")

    private func client(consent: Bool = true) -> AnthropicClient {
        AnthropicClient(session: server.session, baseURL: server.baseURL, hasConsent: { consent })
    }

    private func key() throws -> Secret {
        try #require(Secret(CoachFixtures.apiKey))
    }

    @Test("Sends the model, key, version, system prompt and one user turn")
    func requestShape() async throws {
        server.route("v1/messages", .ok(try CoachFixtures.reply("Nice and steady.")))
        let result = await client().complete(apiKey: try key(), system: "SYSTEM", user: "FACTS:\n{}")
        #expect(result == .success("Nice and steady."))
        let request = try #require(server.requests(containing: "v1/messages").first)
        #expect(request.httpMethod == "POST")
        #expect(request.url?.path == "/v1/messages")
        #expect(request.value(forHTTPHeaderField: "x-api-key") == CoachFixtures.apiKey)
        #expect(request.value(forHTTPHeaderField: "anthropic-version") == "2023-06-01")
        #expect(request.value(forHTTPHeaderField: "content-type") == "application/json")
        let body = try JSONDecoder().decode(MessagesRequest.self, from: CoachFixtures.body(of: request))
        #expect(body == AnthropicClient.request(model: "claude-haiku-5-5", system: "SYSTEM", user: "FACTS:\n{}"))
        #expect(body.maxTokens == 1024)
        #expect(body.outputConfig.effort == "low")
        #expect(body.messages == [MessagesRequest.Message(role: "user", content: "FACTS:\n{}")])
    }

    @Test("Sends nothing without consent")
    func noConsent() async throws {
        server.route("v1/messages", .ok(try CoachFixtures.reply("Hi.")))
        let result = await client(consent: false).complete(apiKey: try key(), system: "S", user: "U")
        #expect(result == .failure(.noConsent))
        #expect(server.requests.isEmpty)
    }

    @Test(
        "Maps HTTP errors as Android does",
        arguments: [
            (401, CoachLLMError.invalidKey), (403, .invalidKey), (404, .modelUnavailable), (429, .rateLimited),
            (500, .overloaded), (529, .overloaded), (418, .failed("HTTP 418")),
        ])
    func httpErrors(status: Int, expected: CoachLLMError) async throws {
        server.route("v1/messages", .code(status))
        #expect(await client().complete(apiKey: try key(), system: "S", user: "U") == .failure(expected))
    }

    @Test("A 400 naming the model is a retired model; another 400 is a failure")
    func badRequest() {
        let model = Data(#"{"error":{"message":"model: claude-old not found"}}"#.utf8)
        #expect(AnthropicClient.result(status: 400, body: model) == .failure(.modelUnavailable))
        let other = Data(#"{"error":{"message":"max_tokens too large"}}"#.utf8)
        #expect(AnthropicClient.result(status: 400, body: other) == .failure(.failed("HTTP 400")))
    }

    @Test("No connection is a network error")
    func offline() async throws {
        server.route("v1/messages", .offline)
        #expect(await client().complete(apiKey: try key(), system: "S", user: "U") == .failure(.network))
    }

    @Test("Reads text blocks only; a refusal, an empty or unreadable reply is an error")
    func parsing() {
        let refusal = Data(#"{"content":[{"type":"text","text":"No."}],"stop_reason":"refusal"}"#.utf8)
        #expect(AnthropicClient.parse(refusal) == .failure(.refused))
        let empty = Data(#"{"content":[{"type":"thinking","thinking":"…"}]}"#.utf8)
        #expect(AnthropicClient.parse(empty) == .failure(.failed("empty reply")))
        #expect(AnthropicClient.parse(Data("<html>".utf8)) == .failure(.failed("unreadable reply")))
        let split = Data(#"{"content":[{"type":"text","text":" Easy "},{"type":"text","text":"week. "}]}"#.utf8)
        #expect(AnthropicClient.parse(split) == .success("Easy week."))
    }

    @Test("The key appears in no error and no description of the client's results")
    func keyNeverLeaks() async throws {
        server.route("v1/messages", .code(401))
        let result = await client().complete(apiKey: try key(), system: "S", user: "U")
        #expect(!String(describing: result).contains(CoachFixtures.apiKey))
        #expect(!String(reflecting: try key()).contains(CoachFixtures.apiKey))
    }
}
