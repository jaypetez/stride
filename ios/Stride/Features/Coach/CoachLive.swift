import Foundation

/// The coach's live dependencies: the Keychain, `UserDefaults`, the app's database and a URLSession to Anthropic.
@MainActor
enum CoachLive {
    /// One session for the app's life. Ephemeral: nothing about the requests is cached on disk.
    private static let session = URLSession(configuration: .ephemeral)

    /// A coach model on the live dependencies. Cheap: SwiftUI may build one per view update and keep the first.
    static func model() -> CoachModel {
        let preferences = CoachPreferences()
        // The app's one database (demo or real, `AppServices.holder`); none in the unit-test host.
        let source: any CoachFactsSource
        if let holder = AppServices.holder {
            source = StoreCoachFactsSource(
                holder: holder, clock: AppServices.clock, units: { UnitsSetting().units }, checkIns: .app,
                progress: .live)
        } else {
            source = NoCoachFacts()
        }
        let client = AnthropicClient(session: session, hasConsent: { preferences.hasAIConsent })
        return CoachModel(preferences: preferences, secrets: KeychainSecretStore(), source: source, llm: client)
    }
}

/// No store: nothing to explain.
struct NoCoachFacts: CoachFactsSource {
    func facts(for subject: CoachSubject, activityId: Int64?) async throws -> CoachFacts? { nil }
}
