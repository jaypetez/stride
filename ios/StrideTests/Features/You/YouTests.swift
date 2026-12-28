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

    @Test("Units, the theme, the route trim and the sync window persist and read back without a relaunch")
    func settingsPersist() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let model = YouModel(services: harness.services)
        await model.load()
        #expect(model.state?.units == .metric)
        #expect(model.state?.syncWindowDays == SyncPreferences.defaultWindowDays)

        let trim = try #require(RouteTrimSetting.choices.last).metres
        model.setUnits(.imperial)
        model.setTheme(.dark)
        model.setRouteTrim(trim)
        model.setSyncWindow(YouSyncWindow.oneYear, sync: nil)

        // What every other screen reads: the same preferences, with no relaunch.
        #expect(UnitsSetting(defaults: harness.defaults).units == .imperial)
        #expect(ThemeSetting(defaults: harness.defaults).theme == .dark)
        #expect(RouteTrimSetting(defaults: harness.defaults).metres == trim)
        #expect(SyncPreferences(defaults: harness.defaults).windowDays == YouSyncWindow.oneYear)
        #expect(SyncPreferences(defaults: harness.defaults).profile.unitSystem == "IMPERIAL")
        let reread = harness.services.state()
        #expect(reread == model.state)
        #expect(reread.units == .imperial && reread.routeTrimMetres == trim && reread.theme == .dark)
    }

    @Test("Turning the coach off withdraws the permission and removes the Anthropic key, but not in the demo")
    func coachOff() async throws {
        let secrets = InMemorySecretStore([.anthropicAPIKey: try #require(Secret("sk-test"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        let coach = CoachPreferences(defaults: harness.defaults)
        coach.isEnabled = true
        coach.hasAIConsent = true
        let model = YouModel(services: harness.services)
        await model.load()
        #expect(model.state?.coachOn == true)

        // In the demo the key is still the runner's own.
        harness.services.demoPreferences.isOn = true
        await model.turnOffCoach()
        #expect(model.message == YouText.demoLocked)
        #expect(secrets.secret(for: .anthropicAPIKey) != nil && coach.isEnabled && coach.hasAIConsent)
        harness.services.demoPreferences.isOn = false

        await model.turnOffCoach()
        #expect(secrets.secret(for: .anthropicAPIKey) == nil)
        #expect(!coach.hasAIConsent, "an open coach screen hears of it and cancels its request")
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
        // The runner's own runs and key are behind the demo: nothing goes.
        await model.deleteEverything()
        #expect(model.message == YouText.demoLocked)
        #expect(secrets.secret(for: .garminAPIKey) != nil && harness.scheduler.cancelCount == 0)
        #expect(harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        await model.exitDemo()
        #expect((try harness.rowCounts()["activity"] ?? 0) > 0, "their runs are still there")

        model.clearMessage()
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

    @Test("The first page's words, as Android's")
    func hubWords() {
        var profile = RunnerProfile()
        #expect(YouText.profileTitle(profile) == "Your profile")
        #expect(YouText.profileSummary(profile) == "Edit profile")
        profile.name = "Ada"
        profile.birthYear = 1990
        #expect(YouText.profileSummary(profile) == "Edit profile · Born 1990")
        profile.maxHr = 190
        #expect(YouText.profileTitle(profile) == "Ada")
        #expect(YouText.profileSummary(profile) == "Edit profile · Max HR 190")
        #expect(YouText.syncWindow(YouSyncWindow.oneYear) == "1 year")
        #expect(YouText.syncWindow(90) == "90 days")
        let locale = Locale(identifier: "en_GB")
        #expect(YouText.morningOn(390, locale: locale) == "Morning report at 06:30")
        let sync = YouText.lastSync(Date(timeIntervalSince1970: 1_796_904_000), locale: locale, zone: .gmt)
        #expect(sync.hasPrefix("Last sync: 10 Dec") && sync.hasSuffix("12:00"))
    }

    @Test("The Garmin key that needs the runner most, as Android's You")
    func attention() {
        func attention(_ connection: GarminConnection) -> YouAttention? {
            YouAttention(connection: connection, today: YouHarness.today)
        }
        var connection = GarminConnection(hasKey: true, keyExpiry: "2026-12-25", keyRejected: false, keyLost: false)
        #expect(attention(connection) == nil)
        #expect(attention(.disconnected) == nil)
        connection.keyExpiry = "2026-12-24"
        #expect(attention(connection) == .keyExpiring)
        connection.keyExpiry = YouHarness.today
        #expect(attention(connection) == .keyExpiring)
        connection.keyExpiry = "2026-12-09"
        #expect(attention(connection) == .keyExpired)
        connection.keyRejected = true
        #expect(attention(connection) == .keyRejected)
        let lost = GarminConnection(hasKey: false, keyExpiry: nil, keyRejected: false, keyLost: true)
        #expect(attention(lost) == .keyLost)
    }

    @Test("The data page says that pain and illness answers stay here and are not in the export")
    func dataPageSaysWhatStaysHere() {
        #expect(YouText.storedHealthText.contains("pain or illness stays on this device only"))
        #expect(YouText.storedHealthText.contains("not in the export"))
        // The coach's card names what its consent page names (#1175).
        for text in [YouText.coachAllowed, YouText.coachNotAllowed] {
            #expect(text.contains("resting heart rate, HRV and sleep"))
        }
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
