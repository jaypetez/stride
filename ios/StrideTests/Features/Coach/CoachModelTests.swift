import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The coach's flow (IOS-051, Android `CoachViewModelTest`) on a stubbed Anthropic host: off by default, consent
/// before the first request, only the shared facts sent, replies through the number check, consent withdrawable.
@MainActor
@Suite("Coach model")
struct CoachModelTests {
    @Test("Off by default: nothing is sent and nothing is asked")
    func offByDefault() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        await bed.model.load(activityId: nil)
        #expect(!bed.model.isEnabled)
        #expect(!bed.model.hasConsent)
        bed.model.ask()
        #expect(!bed.model.showsConsent)
        #expect(bed.messages.isEmpty)
    }

    @Test("Turning on needs the note accepted and a key, which goes to the secret store")
    func enable() throws {
        let bed = CoachTestbed()
        bed.model.keyInput = "  \(CoachFixtures.apiKey)\n"
        bed.model.enable()
        #expect(bed.model.message == .caveatNotAccepted)
        bed.model.caveatAccepted = true
        bed.model.keyInput = "   "
        bed.model.enable()
        #expect(bed.model.message == .keyEmpty)
        #expect(!bed.model.isEnabled)
        bed.turnOn()
        #expect(bed.model.isEnabled)
        #expect(bed.preferences.isEnabled)
        #expect(bed.model.keyInput.isEmpty)
        #expect(bed.secrets.secret(for: .anthropicAPIKey)?.reveal() == CoachFixtures.apiKey)
        // Turning on is not consent: the user is asked before the first request.
        #expect(!bed.preferences.hasAIConsent)
    }

    @Test("No request before consent; \"Not now\" sends nothing")
    func consentFirst() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.turnOn()
        await bed.model.load(activityId: nil)
        bed.model.ask()
        #expect(bed.model.showsConsent)
        bed.model.declineAI()
        #expect(!bed.model.showsConsent)
        await bed.model.pending?.value
        #expect(bed.messages.isEmpty)
        #expect(!bed.preferences.hasAIConsent)
    }

    @Test("\"Allow\" stores consent and sends exactly the listed facts")
    func allowSendsTheListedFacts() async throws {
        let facts = try CoachFixtures.trendFacts()
        let bed = CoachTestbed(facts: [.trend: facts])
        bed.server.route("v1/messages", .ok(try CoachFixtures.reply("Fitness is 40.0 and form is -12.5.")))
        bed.turnOn()
        await bed.model.load(activityId: nil)
        bed.model.ask()
        bed.model.allowAI()
        await bed.model.pending?.value
        #expect(bed.preferences.hasAIConsent)
        let request = try #require(bed.messages.first)
        let body = try JSONDecoder().decode(MessagesRequest.self, from: CoachFixtures.body(of: request))
        let engine = StrideEngine.shared
        #expect(body.system == engine.coachSystemPrompt)
        let user = try #require(body.messages.first?.content)
        #expect(body.messages.count == 1)
        #expect(user == (try engine.coachUserPrompt(factsJson: facts.json)))
        // The FACTS in the request are the ones the "What Stride sends" list was made from.
        let sent = try #require(Self.factsJson(in: user))
        #expect(try engine.coachFactLines(factsJson: sent) == bed.model.facts?.lines)
        #expect(bed.model.answer?.text == "Fitness is 40.0 and form is -12.5.")
        #expect(bed.model.answer?.removed.isEmpty == true)
    }

    @Test("Opened from a metric page, the coach explains that metric and sends its facts (NAV-033)")
    func metricPage() async throws {
        let metric = CoachMetric(id: .form, range: .fourWeeks)
        let facts = try CoachFixtures.formFacts(metric)
        let trend = try CoachFixtures.trendFacts()
        let bed = CoachTestbed(facts: [.trend: trend, .metric: facts], metric: metric)
        bed.server.route("v1/messages", .ok(try CoachFixtures.reply("Your form is where it should be.")))
        bed.turnOn()
        await bed.model.load(activityId: nil, metric: metric)
        #expect(bed.model.subject == .metric)
        #expect(bed.model.facts == facts)
        // The chip and the first "What Stride sends" row name the metric.
        #expect(CoachText.subject(.metric, metric: metric) == "About \(ProgressText.name(.form))")
        #expect(facts.lines.first?.label == "Metric")
        #expect(facts.lines.first?.text == ProgressText.name(.form))
        bed.model.ask()
        bed.model.allowAI()
        await bed.model.pending?.value
        let request = try #require(bed.messages.first)
        let body = try JSONDecoder().decode(MessagesRequest.self, from: CoachFixtures.body(of: request))
        let user = try #require(body.messages.first?.content)
        #expect(user == (try StrideEngine.shared.coachUserPrompt(factsJson: facts.json)))
        #expect(user.contains("\"subject\":\"metric\""))
        #expect(user.contains("\"metric\":\"form\""))
        // The other subjects stay a tap away; a page with nothing to explain says so.
        await bed.model.choose(.trend)
        #expect(bed.model.facts == trend)
        await bed.model.load(activityId: nil, metric: CoachMetric(id: .form, range: .oneYear))
        #expect(bed.model.subject == .metric)
        #expect(bed.model.noData)
    }

    @Test("Replies pass the number check: invented numbers are removed, or the reply is hidden")
    func numberCheck() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.server.route(
            "v1/messages",
            .ok(try CoachFixtures.reply("Form is -12.5. You will run 3:05 for 10K.")),
            .ok(try CoachFixtures.reply("Run 99 km next week.")))
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: nil)
        bed.model.ask()
        await bed.model.pending?.value
        #expect(bed.model.answer?.text == "Form is -12.5.")
        #expect(bed.model.answer?.removed.count == 1)
        bed.model.ask()
        await bed.model.pending?.value
        #expect(bed.model.answer == nil)
        #expect(bed.model.message == .numbersRejected)
    }

    @Test("Withdrawing consent stops every later request")
    func withdrawStopsRequests() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.server.route("v1/messages", .ok(try CoachFixtures.reply("Form is -12.5.")))
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: nil)
        bed.model.ask()
        await bed.model.pending?.value
        #expect(bed.messages.count == 1)
        bed.model.withdrawConsent()
        #expect(!bed.preferences.hasAIConsent)
        #expect(bed.model.answer == nil)
        bed.model.ask()
        #expect(bed.model.showsConsent)
        bed.model.declineAI()
        await bed.model.pending?.value
        #expect(bed.messages.count == 1)
    }

    @Test("Consent withdrawn in You stops the client even if the model still thinks it is allowed")
    func clientChecksConsent() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: nil)
        bed.model.hasConsent = true
        // You withdraws through UserDefaults; the client reads it right before sending.
        bed.preferences.hasAIConsent = false
        let preferences = bed.preferences
        let client = AnthropicClient(
            session: bed.server.session, baseURL: bed.server.baseURL, hasConsent: { preferences.hasAIConsent })
        let result = await client.complete(
            apiKey: try #require(Secret(CoachFixtures.apiKey)), system: "S", user: "U")
        #expect(result == .failure(.noConsent))
        bed.model.ask()
        #expect(bed.model.showsConsent)
        #expect(bed.messages.isEmpty)
    }

    @Test("Withdrawing consent while a request is in flight drops its answer")
    func withdrawInFlight() async throws {
        let llm = HeldLLM()
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()], llm: llm)
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: nil)
        bed.model.ask()
        let pending = bed.model.pending
        #expect(bed.model.asking)
        while llm.calls == 0 { await Task.yield() }
        bed.model.withdrawConsent()
        llm.release()
        await pending?.value
        #expect(bed.model.answer == nil)
        #expect(!bed.model.asking)
    }

    @Test("Errors are shown; a missing key asks for it again")
    func errors() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.server.route("v1/messages", .code(401))
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: nil)
        bed.model.ask()
        await bed.model.pending?.value
        #expect(bed.model.message == .llm(.invalidKey))
        bed.secrets.removeSecret(for: .anthropicAPIKey)
        bed.model.ask()
        #expect(bed.model.message == .keyMissing)
        #expect(bed.messages.count == 1)
    }

    @Test("Turning off withdraws consent and deletes the key")
    func disable() async throws {
        let bed = CoachTestbed(facts: [.trend: try CoachFixtures.trendFacts()])
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: nil)
        bed.model.disable()
        #expect(!bed.model.isEnabled)
        #expect(!bed.preferences.isEnabled)
        #expect(!bed.preferences.hasAIConsent)
        #expect(bed.secrets.secret(for: .anthropicAPIKey) == nil)
        await bed.model.load(activityId: nil)
        #expect(!bed.model.isEnabled)
    }

    @Test("An activity is explained by default; subjects without facts show nothing to explain")
    func subjects() async throws {
        let facts = try CoachFixtures.trendFacts()
        let bed = CoachTestbed(facts: [.trend: facts])
        await bed.model.load(activityId: 42)
        #expect(bed.model.subject == .activity)
        #expect(bed.model.noData)
        await bed.model.choose(.trend)
        #expect(bed.model.facts == facts)
        #expect(!bed.model.noData)
        await bed.model.choose(.plan)
        #expect(bed.model.noData)
        #expect(!bed.model.disclaimer.isEmpty)
    }

    @Test("Coming back to the screen keeps the chosen subject with its own answer (#927)")
    func reappearKeepsTheSubject() async throws {
        let facts = try CoachFixtures.trendFacts()
        let bed = CoachTestbed(facts: [.trend: facts])
        bed.server.route("v1/messages", .ok(try CoachFixtures.reply("Form is -12.5.")))
        bed.turnOn()
        bed.preferences.hasAIConsent = true
        await bed.model.load(activityId: 42)
        await bed.model.choose(.trend)
        bed.model.ask()
        await bed.model.pending?.value
        let answer = try #require(bed.model.answer)

        // The screen's task runs again after a tab switch: the subject, its facts and its answer still agree.
        await bed.model.load(activityId: 42)
        #expect(bed.model.subject == .trend)
        #expect(bed.model.facts == facts)
        #expect(bed.model.answer == answer)

        // Another activity starts over on its own subject, with no answer about the previous one.
        await bed.model.load(activityId: 43)
        #expect(bed.model.subject == .activity)
        #expect(bed.model.answer == nil)
        #expect(bed.model.message == nil)
    }

    /// The FACTS JSON in a user turn: after "FACTS:\n", up to the question (or the end, for a plan).
    private static func factsJson(in user: String) -> String? {
        guard let start = user.range(of: "FACTS:\n") else { return nil }
        let rest = user[start.upperBound...]
        let end = rest.range(of: "\n\n")?.lowerBound ?? rest.endIndex
        return String(rest[..<end])
    }
}
