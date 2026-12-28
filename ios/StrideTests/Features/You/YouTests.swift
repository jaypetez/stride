import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// You (IOS-050): every setting persists and is read back at once, the export is the engine's (Android's) document,
/// and "Delete all data" leaves no rows, files, preferences or secrets.
@MainActor
@Suite("You")
struct YouTests {
    // MARK: - Settings

    @Test("Units, the route trim and the sync window persist and read back without a relaunch")
    func settingsPersist() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let model = YouModel(services: harness.services)
        await model.load()
        #expect(model.state?.units == .metric)
        #expect(model.state?.syncWindowDays == SyncPreferences.defaultWindowDays)

        let trim = try #require(RouteTrimSetting.choices.last).metres
        model.setUnits(.imperial)
        model.setRouteTrim(trim)
        model.setSyncWindow(YouSyncWindow.oneYear, sync: nil)

        // What every other screen reads: the same preferences, with no relaunch.
        #expect(UnitsSetting(defaults: harness.defaults).units == .imperial)
        #expect(RouteTrimSetting(defaults: harness.defaults).metres == trim)
        #expect(SyncPreferences(defaults: harness.defaults).windowDays == YouSyncWindow.oneYear)
        #expect(SyncPreferences(defaults: harness.defaults).profile.unitSystem == "IMPERIAL")
        let reread = harness.services.state()
        #expect(reread == model.state)
        #expect(reread.units == .imperial && reread.routeTrimMetres == trim)
    }

    @Test("Turning the coach off removes the Anthropic key")
    func coachOff() async throws {
        let secrets = InMemorySecretStore([.anthropicAPIKey: try #require(Secret("sk-test"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        CoachSetting(defaults: harness.defaults).isOn = true
        let model = YouModel(services: harness.services)
        await model.load()
        #expect(model.state?.coachOn == true)

        await model.turnOffCoach()
        #expect(secrets.secret(for: .anthropicAPIKey) == nil)
        #expect(!CoachSetting(defaults: harness.defaults).isOn)
        #expect(model.state?.coachOn == false)
    }

    @Test("Demo mode loads the season with its metrics, and leaving it deletes the demo file")
    func demoMode() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let model = YouModel(services: harness.services)
        await model.load()

        await model.enterDemo()
        #expect(model.message == YouText.demoLoaded)
        #expect(model.state?.demoOn == true)
        #expect(harness.holder.mode == .demo)
        let counts = try harness.rowCounts()
        #expect((counts["activity"] ?? 0) > 0)
        #expect((counts["activity_metrics"] ?? 0) > 0)
        #expect((counts["daily_load"] ?? 0) > 0)

        await model.exitDemo()
        #expect(model.message == YouText.demoRemoved)
        #expect(model.state?.demoOn == false)
        #expect(harness.holder.mode == .real)
        #expect(!(try harness.files()).contains(StoreMode.demo.fileName))
    }

    // MARK: - Export

    @Test("The export is the engine's document: it reads back with the schema and holds every row")
    func exportMatchesTheSchema() throws {
        let secret = "garmin-secret-value"
        let harness = try YouHarness(secrets: InMemorySecretStore([.garminAPIKey: try #require(Secret(secret))]))
        defer { harness.remove() }
        try harness.fillRealStore()
        let raced = try harness.holder.current.read { db in try ActivityRecord.fetchOne(db) }
        let activityId = try #require(raced).id
        try harness.holder.current.write { db in
            try RaceOverrideRecord(activityId: activityId, verdict: "confirmed", setAt: "2026-12-10T09:00:00Z").save(db)
        }
        var profile = RunnerProfile()
        profile.name = "Ada"
        harness.services.syncPreferences.profile = profile

        let json = try YouDataExporter.json(services: harness.services)
        let summary = try StrideEngine.shared.readDataExport(json)
        let counts = try harness.rowCounts()
        #expect(summary.format == "stride-export")
        #expect(summary.version == 1)
        #expect(!summary.demo)
        #expect(summary.activityCount == counts["activity"])
        #expect(summary.lapCount == counts["lap"])
        #expect(summary.wellnessCount == counts["daily_wellness"])
        #expect(summary.dailyLoadCount == counts["daily_load"])
        #expect(summary.raceOverrideCount == 1)
        #expect(json.contains("\"name\": \"Ada\""))
        #expect(!json.contains(secret))
        #expect(YouDataExporter.fileName(day: YouHarness.today) == "stride-export-2026-12-10.json")
    }

    // MARK: - Profile race day

    @Test(
        "The race day's Gregorian key reads back as the same day on a Buddhist or Japanese calendar (#925)",
        arguments: [Calendar.Identifier.buddhist, .japanese, .gregorian])
    func raceDayKeyIsGregorian(identifier: Calendar.Identifier) throws {
        var calendar = Calendar(identifier: identifier)
        calendar.timeZone = Calendar.current.timeZone
        let date = try #require(YouDays.date("2026-12-14", calendar: calendar))
        #expect(StoreDates.day(of: date, in: calendar.timeZone) == "2026-12-14")
        #expect(YouDays.key(date) == "2026-12-14")
    }

    // MARK: - Delete all data

    @Test("Deleting everything leaves no rows, no demo file, no preferences and no secrets")
    func deleteEverything() async throws {
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        try harness.fillRealStore()
        let services = harness.services
        try DemoMode(holder: harness.holder, preferences: services.demoPreferences, clock: services.clock).enter()
        harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        UnitsSetting(defaults: harness.defaults).units = .imperial
        CoachSetting(defaults: harness.defaults).isOn = true
        #expect(try harness.files().contains(StoreMode.demo.fileName))

        let model = YouModel(services: harness.services)
        await model.load()
        model.confirmDelete = true
        await model.deleteEverything()

        #expect(model.message == nil)
        #expect(!model.confirmDelete)
        #expect(harness.scheduler.cancelCount == 1)
        #expect(harness.holder.mode == .real)
        #expect(try harness.rowCounts().values.allSatisfy { $0 == 0 })
        let files = try harness.files()
        #expect(!files.contains(StoreMode.demo.fileName))
        #expect(files.allSatisfy { $0.hasPrefix(StoreMode.real.fileName) })
        #expect(harness.defaults.persistentDomain(forName: harness.suiteName)?.isEmpty ?? true)
        #expect(!harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        for key in SecretKey.allCases {
            #expect(secrets.secret(for: key) == nil)
        }
        #expect(model.state?.demoOn == false)
    }

    @Test("Deleting everything waits for a running sync instead of racing it")
    func deleteWaitsForSync() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.fillRealStore()
        #expect(harness.services.lock.tryAcquire())
        defer { harness.services.lock.release() }

        await #expect(throws: YouError.syncRunning) {
            try await YouDataEraser.wipeEverything(services: harness.services)
        }
        #expect((try harness.rowCounts()["activity"] ?? 0) > 0)
        // Nothing was deleted, so background sync stays scheduled (#924).
        #expect(harness.scheduler.cancelCount == 0)
        let model = YouModel(services: harness.services)
        await model.deleteEverything()
        #expect(harness.scheduler.cancelCount == 0)
        #expect(model.message == YouText.syncRunning)
    }

    // MARK: - Profile

    @Test("The profile form uses onboarding's engine rules and saves the profile and units")
    func profileEdit() throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let model = YouProfileModel(services: harness.services)
        model.load()
        #expect(model.form.name.isEmpty)

        #expect(!model.save())
        #expect(model.error(.name) == "Enter your name")
        #expect(model.error(.birthYear) == "Enter your birth year")

        model.form.name = "Ada"
        model.form.birthYear = "1990"
        model.form.maxHr = "300"
        model.changed()
        #expect(model.error(.name) == nil)
        #expect(model.error(.maxHr) == "Enter 120–230 bpm, or leave blank")

        model.form.maxHr = "190"
        model.form.unitSystem = .imperial
        model.form.raceDistance = "10k"
        model.form.raceDate = "2027-03-14"
        #expect(model.save())
        let saved = SyncPreferences(defaults: harness.defaults).profile
        #expect(saved.name == "Ada" && saved.birthYear == 1990 && saved.maxHr == 190)
        #expect(saved.raceGoal?.date == "2027-03-14")
        #expect(UnitsSetting(defaults: harness.defaults).units == .imperial)
    }

    @Test("The profile card's summary, as Android words it")
    func profileSummary() {
        var profile = RunnerProfile()
        #expect(YouText.profileTitle(profile) == "Your profile")
        profile.name = "Ada"
        profile.birthYear = 1990
        profile.maxHr = 190
        profile.raceGoal = ProfileRaceGoal(distanceM: 10_000, date: "2027-03-14")
        let summary = YouText.profileSummary(profile, units: .imperial, locale: Locale(identifier: "en_GB"))
        #expect(YouText.profileTitle(profile) == "Ada")
        #expect(summary.hasPrefix("Born 1990 · Miles · Max HR 190 · Race "))
        #expect(summary.hasSuffix("2027"))
        #expect(YouText.syncWindow(YouSyncWindow.oneYear) == "1 year")
        #expect(YouText.syncWindow(90) == "90 days")
    }

    @Test("The licences list what the iOS app ships")
    func licences() {
        let names = YouLicences.all.map(\.name)
        for expected in ["Garmin FIT SDK", "swift-collections", "GRDB", "Inter", "Barlow Condensed", "Phosphor Icons"] {
            #expect(names.contains { $0.contains(expected) }, "missing \(expected)")
        }
        #expect(YouLicences.all.allSatisfy { URL(string: $0.url) != nil })
    }
}

extension KeychainSecretStoreTests {
    /// In the Keychain suite, which runs one test at a time: deleting everything empties the real Keychain.
    @Test("Deleting all data in You leaves no Keychain items")
    func youDeletesEveryKeychainItem() async throws {
        let keychain = KeychainSecretStore()
        let harness = try YouHarness(secrets: keychain)
        defer { harness.remove() }
        for key in SecretKey.allCases {
            try keychain.setSecret(try #require(Secret("v")), for: key)
        }

        try await YouDataEraser.wipeEverything(services: harness.services)

        for key in SecretKey.allCases {
            #expect(try keychain.secret(for: key) == nil)
        }
    }
}
