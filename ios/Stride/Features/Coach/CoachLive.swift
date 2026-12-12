import Foundation

/// The coach's live dependencies: the Keychain, `UserDefaults`, the on-device store and a URLSession to Anthropic.
@MainActor
enum CoachLive {
    /// The store the facts are read from: the demo database in demo mode, the real one otherwise. Nil when it cannot
    /// be opened; the coach then has nothing to explain.
    private static let holder: StoreHolder? = try? StoreHolder(mode: DemoPreferences().isOn ? .demo : .real)

    /// One session for the app's life. Ephemeral: nothing about the requests is cached on disk.
    private static let session = URLSession(configuration: .ephemeral)

    /// A coach model on the live dependencies. Cheap: SwiftUI may build one per view update and keep the first.
    static func model() -> CoachModel {
        let preferences = CoachPreferences()
        let source: any CoachFactsSource =
            holder.map { StoreCoachFactsSource(holder: $0, clock: LaunchOptions().clock) } ?? NoCoachFacts()
        let client = AnthropicClient(session: session, hasConsent: { preferences.hasAIConsent })
        return CoachModel(preferences: preferences, secrets: KeychainSecretStore(), source: source, llm: client)
    }
}

/// No store: nothing to explain.
struct NoCoachFacts: CoachFactsSource {
    func facts(for subject: CoachSubject, activityId: Int64?) async throws -> CoachFacts? { nil }
}
