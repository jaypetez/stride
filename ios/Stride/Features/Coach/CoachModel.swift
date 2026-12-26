import Foundation
import Observation
import StrideEngine

/// A message the coach screen shows (Android's `UiText` errors). The words are in ``CoachText``.
enum CoachMessage: Equatable, Sendable {
    case caveatNotAccepted
    case keyEmpty
    case keyMissing
    case keychain
    case numbersRejected
    case llm(CoachLLMError)
}

/// The coach's state and actions (Android `CoachViewModel`), with the consent App Review 5.1.2(i) asks for.
///
/// The coach is off by default. Turning it on needs the Garmin-terms note accepted and the user's own Anthropic key,
/// which goes straight to the Keychain. Before the first request the user is asked, on the consent screen, to allow
/// sending the listed facts to Anthropic; "Not now" sends nothing. Withdrawing that permission (here or in You)
/// cancels a request in flight and drops any answer still on its way: no request is ever sent without it, which the
/// client checks again right before sending.
///
/// The FACTS come from the engine; the model only rephrases them, and its reply passes the engine's number check
/// before it is shown. The properties are set by the model; tests and previews set them directly.
@MainActor
@Observable
final class CoachModel {
    var loading = true
    var isEnabled = false
    var hasConsent = false
    var caveatAccepted = false
    var keyInput = ""
    var keyVisible = false
    var activityId: Int64?
    /// The metric page the coach was opened from, if any (NAV-033).
    var metric: CoachMetric?
    var subject = CoachSubject.trend
    var facts: CoachFacts?
    var noData = false
    /// Set while a check-in stops training: the screen shows only this, and nothing is sent.
    var safetyStop: CoachSafetyStop?
    var asking = false
    var answer: CheckedReply?
    var message: CoachMessage?
    /// The user agreed to an older list of what is sent, so the consent screen says why it asks again.
    var asksAgain = false
    /// The consent screen is up.
    var showsConsent = false

    /// The request in flight, if any (tests await it).
    private(set) var pending: Task<Void, Never>?
    private var factsGeneration = 0
    /// `load` ran once: coming back to the screen keeps the subject the user chose.
    private var loaded = false

    private let preferences: CoachPreferences
    private let secrets: any SecretStore
    private let source: any CoachFactsSource
    private let llm: any CoachLLM
    private let engine: StrideEngine

    init(
        preferences: CoachPreferences, secrets: any SecretStore, source: any CoachFactsSource, llm: any CoachLLM,
        engine: StrideEngine = .shared
    ) {
        self.preferences = preferences
        self.secrets = secrets
        self.source = source
        self.llm = llm
        self.engine = engine
    }

    /// The disclaimer under the screen (core:science, as on Android).
    var disclaimer: String { engine.coachDisclaimer }

    /// Reads the switches and loads the facts. With an activity or a metric the coach explains it by default. The
    /// screen calls it again each time it reappears (after a tab switch): that keeps the chosen subject and its answer,
    /// which is only dropped when the facts it was written for changed (#927).
    func load(activityId: Int64?, metric: CoachMetric? = nil) async {
        refreshSettings()
        if !loaded || activityId != self.activityId || metric != self.metric {
            loaded = true
            self.activityId = activityId
            self.metric = metric
            subject = metric != nil ? .metric : activityId == nil ? .trend : .activity
            answer = nil
            message = nil
        }
        loading = false
        let shown = facts
        await loadFacts()
        if facts != shown {
            answer = nil
        }
    }

    /// Re-reads the switches (consent may have been withdrawn in You).
    func refreshSettings() {
        let hasKey = (try? secrets.secret(for: .anthropicAPIKey)) != nil
        isEnabled = preferences.isEnabled && hasKey
        hasConsent = preferences.hasAIConsent
    }

    func choose(_ subject: CoachSubject) async {
        guard subject != self.subject else { return }
        self.subject = subject
        answer = nil
        message = nil
        await loadFacts()
    }

    /// Turns the coach on with the pasted key (Android `enable()`).
    func enable() {
        guard caveatAccepted else {
            message = .caveatNotAccepted
            return
        }
        guard let key = Secret(keyInput) else {
            message = .keyEmpty
            return
        }
        do {
            try secrets.setSecret(key, for: .anthropicAPIKey)
        } catch {
            message = .keychain
            return
        }
        preferences.isEnabled = true
        isEnabled = true
        keyInput = ""
        keyVisible = false
        message = nil
    }

    /// Turns the coach off, withdraws consent and deletes the key. The coach is off first, so it stays off even if
    /// deleting the key fails (Android `Disable`).
    func disable() {
        preferences.isEnabled = false
        withdrawConsent()
        try? secrets.removeSecret(for: .anthropicAPIKey)
        isEnabled = false
        caveatAccepted = false
    }

    /// "Explain…": asks for consent first if it was never given, or given to an older list.
    func ask() {
        guard isEnabled, facts != nil, !asking, !stopsForSafety() else { return }
        hasConsent = preferences.hasAIConsent
        guard hasConsent else {
            asksAgain = preferences.hasOlderConsent
            showsConsent = true
            return
        }
        send()
    }

    /// "Allow" on the consent screen: stores the permission and sends the request it was asked for.
    func allowAI() {
        preferences.hasAIConsent = true
        hasConsent = true
        showsConsent = false
        send()
    }

    /// "Not now" on the consent screen: nothing is sent.
    func declineAI() {
        showsConsent = false
    }

    /// Withdraws the permission: stops a request in flight and drops its answer.
    func withdrawConsent() {
        preferences.hasAIConsent = false
        hasConsent = false
        pending?.cancel()
        pending = nil
        asking = false
        answer = nil
        showsConsent = false
    }

    private func send() {
        // Checked again: the check-in may have been answered since the facts were read.
        guard isEnabled, preferences.hasAIConsent, !asking, !stopsForSafety(), let facts else { return }
        let key: Secret
        do {
            guard let stored = try secrets.secret(for: .anthropicAPIKey) else {
                message = .keyMissing
                return
            }
            key = stored
        } catch {
            message = .keychain
            return
        }
        let system = engine.coachSystemPrompt
        let user: String
        do {
            user = try engine.coachUserPrompt(factsJson: facts.json)
        } catch {
            message = .llm(.failed("unreadable facts"))
            return
        }
        asking = true
        message = nil
        answer = nil
        let llm = llm
        pending = Task { [weak self] in
            let result = await llm.complete(apiKey: key, system: system, user: user)
            self?.finish(result, facts: facts)
        }
    }

    private func finish(_ result: Result<String, CoachLLMError>, facts: CoachFacts) {
        // A withdrawn consent, a newer subject or a check-in that stops training drops the answer.
        guard !Task.isCancelled, preferences.hasAIConsent, facts == self.facts, !stopsForSafety() else {
            asking = false
            return
        }
        asking = false
        switch result {
        case .success(let text):
            guard let checked = try? engine.checkReplyNumbers(text, factsJson: facts.json), !checked.rejected else {
                message = .numbersRejected
                return
            }
            answer = checked
        case .failure(let error):
            message = .llm(error)
        }
    }

    /// Facts for the latest subject only: an older load that finishes late is dropped.
    private func loadFacts() async {
        factsGeneration += 1
        let generation = factsGeneration
        guard !stopsForSafety() else { return }
        let loaded: CoachFacts?
        switch subject {
        case .metric:
            if let metric {
                loaded = try? await source.facts(for: metric)
            } else {
                loaded = nil
            }
        default:
            loaded = try? await source.facts(for: subject, activityId: activityId)
        }
        guard generation == factsGeneration, !stopsForSafety() else { return }
        facts = loaded
        noData = facts == nil
    }

    /// True while a check-in stops training, or cannot be read. Nothing about training is left on the screen then,
    /// for any subject, and a request on its way is cancelled (Android `CoachViewModel.safetyStop`).
    private func stopsForSafety() -> Bool {
        safetyStop = source.safetyStop()
        guard safetyStop != nil else { return false }
        pending?.cancel()
        pending = nil
        asking = false
        facts = nil
        noData = false
        answer = nil
        message = nil
        showsConsent = false
        return true
    }
}
