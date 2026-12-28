import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Runs stored before the profile was have zones and loads from estimated heart rates; the end of the first start
/// scores them with the ones just typed (IOS-135).
@MainActor
@Suite("Onboarding: runs stored before the profile")
struct OnboardingScoreTests {
    /// How the stored runs were scored.
    private static func scores(_ harness: OnboardingHarness) throws -> [StoredMetricsRef] {
        try harness.you.holder.current.storedMetricsRefs().sorted { $0.activityId < $1.activityId }
    }

    /// The scores are what the saved profile gives: rebuilding them changes nothing.
    private static func expectScoredWithTheProfile(_ harness: OnboardingHarness) throws {
        let after = try scores(harness)
        YouProfileRecompute.run(harness.services.you)
        let again = try scores(harness)
        #expect(!after.isEmpty)
        #expect(after.map(\.anchorsHash) == again.map(\.anchorsHash) && after.map(\.load) == again.map(\.load))
    }

    @Test("A file opened before the profile was saved is scored with the heart rates typed since")
    func importBeforeTheProfile() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        let you = harness.services.you
        let importer = FitImporter(
            holder: harness.you.holder, preferences: you.syncPreferences, clock: you.clock, lock: you.lock)
        await ImportCenter(importer: importer).importFiles(
            [GarminFixtures.resources.appendingPathComponent("fit/easy-run-30min.fit")], into: nil)
        let before = try Self.scores(harness)
        #expect(before.count == 1)

        harness.walk(to: .finish)
        harness.model.profile.form.maxHr = "205"
        #expect(await harness.model.finish(.today) == .today)
        #expect(you.syncPreferences.profile.maxHr == 205)
        #expect(try Self.scores(harness).map(\.anchorsHash) != before.map(\.anchorsHash))
        try Self.expectScoredWithTheProfile(harness)
    }

    @Test("The demo opens with loads from the max heart rate just typed")
    func demoWithMaxHeartRate() async throws {
        let harness = try OnboardingHarness()
        defer { harness.remove() }
        harness.walk(to: .finish, source: .demo)
        let you = harness.services.you
        let holder = harness.you.holder
        // The real demo instead of the harness's, which only counts.
        let model = OnboardingModel(
            services: OnboardingServices(you: you) {
                try DemoMode(holder: holder, preferences: you.demoPreferences, clock: you.clock).enter()
            })
        #expect(model.step == .finish)
        model.profile.form.maxHr = "205"
        #expect(await model.finish(.demo) == .demo)
        #expect(holder.mode == .demo && you.syncPreferences.profile.maxHr == 205)
        try Self.expectScoredWithTheProfile(harness)
    }
}
