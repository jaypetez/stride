import Foundation
import Testing

@testable import Stride

/// Connect Garmin's model (IOS-033), as Android's `ConnectViewModelTest`: connecting, the rejected, expired,
/// expiring and lost-key states, and how each recovers. No network: the token exchange is stubbed.
@MainActor
@Suite("Connect Garmin model")
struct GarminConnectModelTests {
    @Test("Each lifetime gives its expiry day, and 90 days is the default")
    func lifetimes() throws {
        let harness = try GarminConnectHarness()
        let model = harness.model
        #expect(model.lifetime == .days90)
        #expect(model.expiry == "2027-03-10")
        let expected: [GarminKeyLifetime: String] = [
            .days30: "2027-01-09", .days90: "2027-03-10", .days180: "2027-06-08", .year1: "2027-12-10",
        ]
        for (lifetime, day) in expected {
            model.choose(lifetime)
            #expect(model.expiry == day)
        }
    }

    @Test("A picked expiry day is never before today")
    func pickClamps() throws {
        let model = try GarminConnectHarness().model
        model.pick(expiry: "2026-11-01")
        #expect(model.expiry == GarminConnectHarness.today)
        model.pick(expiry: "2027-02-02")
        #expect(model.expiry == "2027-02-02")
    }

    @Test("Without a key, Connect asks for one and calls nobody")
    func emptyKey() async throws {
        let harness = try GarminConnectHarness()
        harness.model.reload()
        harness.model.setKey("   \n")
        await harness.model.connect()
        #expect(harness.model.error == .emptyKey)
        #expect(await harness.client.exchangedKeys.isEmpty)
        #expect(!harness.model.isConnected)
    }

    @Test("A key Garmin rejects is not stored, and typing clears the error")
    func rejectedOnConnect() async throws {
        let harness = try GarminConnectHarness()
        harness.model.reload()
        await harness.client.refuse(with: .keyInvalid)
        harness.model.setKey("gpk-bad")
        await harness.model.connect()
        #expect(harness.model.error == .invalidKey)
        #expect(!harness.model.connecting)
        #expect(try harness.secrets.secret(for: .garminAPIKey) == nil)
        #expect(harness.syncs.started == 0)
        harness.model.setKey("gpk-better")
        #expect(harness.model.error == nil)
    }

    @Test("Connecting stores the trimmed key and its expiry, starts the first sync, and clears the form")
    func connects() async throws {
        let harness = try GarminConnectHarness()
        harness.preferences.lastFailure = .keyMissing
        harness.model.reload()
        harness.model.choose(.days30)
        harness.model.setKey("  gpk-good\n")
        harness.model.keyVisible = true
        await harness.model.connect()
        #expect(harness.model.error == nil)
        #expect(await harness.client.exchangedKeys == ["gpk-good"])
        #expect(try harness.secrets.secret(for: .garminAPIKey)?.reveal() == "gpk-good")
        #expect(try harness.secrets.secret(for: .garminAPIKeyExpiry)?.reveal() == "2027-01-09")
        #expect(await harness.client.clearCount == 1)
        #expect(harness.syncs.started == 1)
        #expect(harness.preferences.lastFailure == nil)
        #expect(harness.preferences.garminKeySaved)
        #expect(harness.model.keyInput.isEmpty)
        #expect(!harness.model.keyVisible)
        #expect(harness.model.isConnected)
        #expect(!harness.model.needsNewKey)
        #expect(harness.model.status == .connected)
    }

    @Test("The first start's Connect syncs a key that is there already, once; elsewhere it is only shown (IOS-135)")
    func keyAlreadyThere() async throws {
        for (found, started) in [(true, 1), (false, 0)] {
            let harness = try GarminConnectHarness(syncsKeyFound: found)
            harness.secrets.failReads(with: .keychain(operation: "read", status: -25_308))
            harness.model.reload()
            #expect(harness.syncs.started == 0, "nothing is known yet")
            harness.secrets.failReads(with: nil)
            try harness.connected(expiringIn: 40)
            harness.model.reload()
            #expect(harness.model.isConnected && harness.syncs.started == started)
        }
        // Without one, only the key that is pasted.
        let empty = try GarminConnectHarness(syncsKeyFound: true)
        empty.model.reload()
        #expect(empty.syncs.started == 0)
        empty.model.setKey("gpk-good")
        await empty.model.connect()
        #expect(empty.syncs.started == 1)
    }

    @Test("Connection errors map as on Android")
    func errorMapping() {
        #expect(GarminConnectError(.keyMissing) == .invalidKey)
        #expect(GarminConnectError(.keyInvalid) == .invalidKey)
        #expect(GarminConnectError(.network(reason: "offline")) == .network)
        #expect(GarminConnectError(.rateLimited(retryAfterSec: 30)) == .rateLimited)
        #expect(GarminConnectError(.server(code: 503)) == .server(code: 503))
        #expect(GarminConnectError(.http(code: 418)) == .http(code: 418))
        #expect(GarminConnectError(.parse(reason: "body")) == .parse)
        #expect(GarminConnectError.server(code: 503).message.contains("503"))
    }

    @Test("A key with time left reads as connected, with Done")
    func connectedState() throws {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: 40)
        let model = harness.model
        #expect(model.status == .connected)
        #expect(model.daysLeft == 40)
        #expect(!model.needsNewKey)
        #expect(model.expiryText.contains("40"))
    }

    @Test("Within 14 days the key is expiring soon and the form asks for a new one")
    func expiringSoon() throws {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: 14)
        #expect(harness.model.status == .expiringSoon)
        #expect(harness.model.needsNewKey)
        try harness.connected(expiringIn: 0)
        #expect(harness.model.status == .expiringSoon)
        #expect(harness.model.expiryText == GarminConnectText.expiresToday)
        try harness.connected(expiringIn: 15)
        #expect(harness.model.status == .connected)
    }

    @Test("An expired key reads as expired, and a new key recovers")
    func expired() async throws {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: -1)
        #expect(harness.model.status == .expired)
        #expect(harness.model.needsNewKey)
        #expect(harness.model.expiryText == GarminConnectText.expiredOn(GarminKeyDates.display("2026-12-09")))
        harness.model.setKey("gpk-new")
        await harness.model.connect()
        #expect(harness.model.status == .connected)
        #expect(!harness.model.needsNewKey)
    }

    @Test("A key Garmin rejected during sync shows the rejected state until a new key is connected")
    func rejectedBySync() async throws {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: 60)
        harness.preferences.garminKeyRejected = true
        harness.preferences.lastFailure = .keyInvalid
        harness.model.reload()
        #expect(harness.model.isRejected)
        #expect(harness.model.needsNewKey)
        harness.model.setKey("gpk-new")
        await harness.model.connect()
        #expect(!harness.model.isRejected)
        #expect(!harness.preferences.garminKeyRejected)
        #expect(harness.preferences.lastFailure == nil)
    }

    @Test("A saved key missing from the Keychain is reported lost, and pasting it again recovers")
    func lostKey() async throws {
        let harness = try GarminConnectHarness()
        harness.preferences.garminKeySaved = true
        harness.model.reload()
        #expect(harness.model.isKeyLost)
        #expect(harness.model.needsNewKey)
        harness.model.setKey("gpk-again")
        await harness.model.connect()
        #expect(!harness.model.isKeyLost)
        #expect(harness.model.isConnected)
    }

    @Test("A key the Keychain cannot read is removed and reported lost")
    func undecodableKey() throws {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: 60)
        harness.secrets.failReads(with: .undecodable(.garminAPIKey))
        harness.model.reload()
        #expect(harness.model.isKeyLost)
        #expect(!harness.model.isConnected)
        #expect(try harness.secrets.secret(for: .garminAPIKeyExpiry) == nil)
    }

    @Test("A Keychain failure shows the load error, and Try again recovers")
    func loadFailure() throws {
        let harness = try GarminConnectHarness()
        harness.secrets.failReads(with: .keychain(operation: "read", status: -25_308))
        harness.model.reload()
        #expect(harness.model.load == .failed)
        harness.secrets.failReads(with: nil)
        harness.model.reload()
        #expect(harness.model.load == .loaded(.disconnected))
    }

    @Test("Disconnecting removes the key and the cached token and clears the flags")
    func disconnects() async throws {
        let harness = try GarminConnectHarness()
        try harness.connected(expiringIn: 60)
        harness.preferences.garminKeyRejected = true
        harness.model.showDisconnect = true
        await harness.model.disconnect()
        #expect(!harness.model.isConnected)
        #expect(!harness.model.isKeyLost)
        #expect(!harness.model.showDisconnect)
        #expect(await harness.client.clearCount == 1)
        for key in GarminConnectionStore.keys {
            #expect(try harness.secrets.secret(for: key) == nil)
        }
        #expect(!harness.preferences.garminKeySaved)
        #expect(!harness.preferences.garminKeyRejected)
    }
}

/// Today's expiry banner (IOS-033): it appears 7 days before the key expires and stays once it has expired.
@Suite("Garmin key reminder")
struct GarminKeyReminderTests {
    private static func reminder(expiry: String?, hasKey: Bool = true) -> GarminKeyReminder? {
        let connection = GarminConnection(hasKey: hasKey, keyExpiry: expiry, keyRejected: false, keyLost: false)
        return GarminKeyReminder(connection: connection, today: "2026-12-10")
    }

    @Test("The banner appears 7 days before expiry, not 8")
    func leadTime() throws {
        #expect(Self.reminder(expiry: "2026-12-18") == nil)
        let reminder = try #require(Self.reminder(expiry: "2026-12-17"))
        #expect(reminder.daysLeft == 7)
        #expect(!reminder.isExpired)
        #expect(reminder.title == GarminConnectText.bannerSoonTitle(days: 7))
    }

    @Test("Tomorrow, today and expired each say so")
    func wording() throws {
        let tomorrow = try #require(Self.reminder(expiry: "2026-12-11"))
        #expect(tomorrow.title == GarminConnectText.bannerSoonTitle(days: 1))
        let today = try #require(Self.reminder(expiry: "2026-12-10"))
        #expect(today.title == GarminConnectText.bannerTodayTitle)
        let expired = try #require(Self.reminder(expiry: "2026-12-01"))
        #expect(expired.isExpired)
        #expect(expired.title == GarminConnectText.bannerExpiredTitle)
    }

    @Test("No key or no expiry: no banner")
    func nothingToRemind() {
        #expect(Self.reminder(expiry: "2026-12-12", hasKey: false) == nil)
        #expect(Self.reminder(expiry: nil) == nil)
        #expect(Self.reminder(expiry: "not a day") == nil)
    }

    @Test("Key days parse strictly and count whole days")
    func dates() {
        #expect(GarminKeyDates.days(from: "2026-12-10", to: "2027-12-10") == 365)
        #expect(GarminKeyDates.days(from: "2026-12-10", to: "2026-12-03") == -7)
        #expect(GarminKeyDates.date("2026-02-30") == nil)
        #expect(GarminKeyDates.adding(.year, 1, to: "2028-02-29") == "2029-02-28")
    }
}
