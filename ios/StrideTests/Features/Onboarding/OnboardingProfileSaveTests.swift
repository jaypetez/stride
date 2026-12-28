import Foundation
import StrideEngine
import Testing

@testable import Stride

/// #860: what onboarding saves must land where every screen reads it (`SyncPreferences.profile` and the display
/// units), as You → Edit profile saves it; a profile saved by the old onboarding moves there once.
@MainActor
@Suite("Onboarding saves the app's profile")
struct OnboardingProfileSaveTests {
    @Test("Units and heart rates chosen in onboarding reach the app's profile and units (#860)")
    func finishSavesUnitsAndHeartRates() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish)
        harness.model.profile.form.unitSystem = .imperial
        harness.model.profile.form.maxHr = "190"
        harness.model.profile.form.restingHr = "48"
        #expect(await harness.model.finish(.today) == .today)
        let saved = SyncPreferences(defaults: harness.you.defaults).profile
        #expect(saved.name == "Ada" && saved.maxHr == 190 && saved.restingHr == 48)
        #expect(saved.unitSystem == ProfileUnits.imperial.rawValue)
        #expect(UnitsSetting(defaults: harness.you.defaults).units == .imperial)
    }

    @Test("What an import worked out meanwhile stays: the threshold pace and the VDOT (IOS-135)")
    func finishKeepsTheAnchors() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: .garmin)
        await harness.model.connect()
        let preferences = harness.services.you.syncPreferences
        var profile = preferences.profile
        profile.vdot = 48.5
        profile.thresholdPaceSecPerKm = 265
        preferences.profile = profile
        #expect(await harness.model.finish(.today) == .today)
        #expect(preferences.profile.vdot == 48.5 && preferences.profile.thresholdPaceSecPerKm == 265)
        #expect(preferences.profile.name == "Ada")
    }

    @Test("A profile saved by onboarding before #860 moves to the app's profile once, and never over a newer one")
    func legacyProfileMoves() throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let defaults = harness.you.defaults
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
