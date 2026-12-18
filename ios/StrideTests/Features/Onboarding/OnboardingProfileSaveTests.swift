import Foundation
import StrideEngine
import Testing

@testable import Stride

/// #860: what onboarding saves must land where every screen reads it (`SyncPreferences.profile` and the display
/// units), as You → Edit profile saves it; a profile saved by the old onboarding moves there once.
@MainActor
@Suite("Onboarding saves the app's profile")
struct OnboardingProfileSaveTests {
    typealias Harness = OnboardingModelTests.Harness

    @Test("Connect Garmin saves the profile where the app reads it, with metric units by default")
    func finishSavesTheAppProfile() async throws {
        let harness = try Harness()
        harness.walk(to: .finish)
        #expect(await harness.model.finish(.connectGarmin) == .connectGarmin)
        let saved = SyncPreferences(defaults: harness.defaults).profile
        #expect(saved.name == "Ada")
        #expect(saved.birthYear == 1990)
        #expect(saved.sex == "FEMALE")
        #expect(UnitsSetting(defaults: harness.defaults).units == .metric)
    }

    @Test("Imperial units and heart rates chosen in onboarding reach the app's profile and units (#860)")
    func finishSavesUnitsAndHeartRates() async throws {
        let harness = try Harness()
        harness.walk(to: .finish)
        harness.model.profile.unitSystem = .imperial
        harness.model.profile.maxHr = "190"
        harness.model.profile.restingHr = "48"
        #expect(await harness.model.finish(.connectGarmin) == .connectGarmin)
        let saved = SyncPreferences(defaults: harness.defaults).profile
        #expect(saved.name == "Ada")
        #expect(saved.unitSystem == ProfileUnits.imperial.rawValue)
        #expect(saved.maxHr == 190)
        #expect(saved.restingHr == 48)
        #expect(UnitsSetting(defaults: harness.defaults).units == .imperial)
    }

    @Test("A profile saved by onboarding before #860 moves to the app's profile once, and never over a newer one")
    func legacyProfileMoves() throws {
        let harness = try Harness()
        let defaults = harness.defaults
        defaults.set(#"{"name":"Ada","unitSystem":"IMPERIAL","maxHr":190}"#, forKey: OnboardingStore.Key.profile)
        defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        harness.store.moveLegacyProfile()
        #expect(SyncPreferences(defaults: defaults).profile.maxHr == 190)
        #expect(UnitsSetting(defaults: defaults).units == .imperial)

        // A profile edited since is never overwritten by the old one.
        let preferences = SyncPreferences(defaults: defaults)
        var edited = preferences.profile
        edited.maxHr = 185
        preferences.profile = edited
        harness.store.moveLegacyProfile()
        #expect(SyncPreferences(defaults: defaults).profile.maxHr == 185)
    }
}
