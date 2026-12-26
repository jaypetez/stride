import Foundation
import StrideEngine
import SwiftUI
import Testing

@testable import Stride

/// The sync's status, words, preferences, lock and change tracking (IOS-032).
@MainActor
@Suite("Sync status")
struct SyncStatusTests {
    @Test("Garmin errors map to Android's failures, with Android's words")
    func failures() {
        #expect(SyncFailure(.keyMissing) == .keyMissing)
        #expect(SyncFailure(.keyInvalid) == .keyInvalid)
        #expect(SyncFailure(.network(reason: "x")) == .offline)
        #expect(SyncFailure(.rateLimited(retryAfterSec: nil)) == .rateLimited)
        #expect(SyncFailure(.server(code: 502)) == .server)
        #expect(SyncFailure(.http(code: 418)) == .unexpected)
        #expect(SyncFailure(.parse(reason: "x")) == .unexpected)
        #expect(SyncFailure.allCases.allSatisfy { !$0.message.isEmpty })
        #expect(SyncFailure.allCases.filter(\.needsUser) == [.keyMissing, .keyInvalid])
        #expect(SyncFailure(rawValue: "KEY_INVALID") == .keyInvalid, "stored by Android's name")
        #expect(SyncPhase.allCases.map(\.label).allSatisfy { !$0.isEmpty })
    }

    @Test("Live progress wins over the stored failure")
    func orLastFailure() {
        #expect(SyncProgress.idle.orLastFailure(nil) == .idle)
        #expect(SyncProgress.idle.orLastFailure(.server) == .failed(.server))
        let running = SyncProgress.running(.details, done: 1, total: 3)
        #expect(running.orLastFailure(.server) == running)
        #expect(running.isRunning)
        #expect(!SyncProgress.idle.isRunning)
    }

    @Test("The status card says what is happening, without promising a background time")
    func statusText() {
        func detail(_ progress: SyncProgress, _ lastSync: Date? = nil) -> String {
            SyncStatusText(progress: progress, lastSync: lastSync).detail
        }
        let running = SyncStatusText(progress: .running(.importing, done: 1, total: 4), lastSync: nil)
        let expected = SyncStatusText(
            title: "Syncing", detail: "Importing history (2 of 4)", systemImage: "arrow.triangle.2.circlepath",
            tone: .working)
        #expect(running == expected)
        #expect(detail(.running(.computing, done: 0, total: 1)) == "Computing your fitness")
        let failed = SyncStatusText(progress: .failed(.keyInvalid), lastSync: nil)
        #expect(failed.tone == .problem)
        #expect(failed.detail == SyncFailure.keyInvalid.message)
        #expect(detail(.succeeded(atEpochSec: 0, newActivities: 0)) == "No new runs.")
        #expect(detail(.succeeded(atEpochSec: 0, newActivities: 1)) == "1 new run.")
        #expect(detail(.succeeded(atEpochSec: 0, newActivities: 5)) == "5 new runs.")
        #expect(detail(.idle) == "Not synced yet.")
        #expect(detail(.idle, .now) == "Synced before.")
        #expect(SyncStatusText.backgroundNote.contains("iOS decides"))
    }

    @Test("The status card renders in every state")
    func bannerRenders() {
        let states: [SyncProgress] = [
            .idle, .running(.checking, done: 0, total: 1), .succeeded(atEpochSec: 0, newActivities: 2),
            .failed(.offline),
        ]
        for progress in states {
            let banner = SyncStatusBanner(progress: progress, lastSync: .now.addingTimeInterval(-60)) {}
            let renderer = ImageRenderer(content: banner.frame(width: 390))
            #expect(renderer.uiImage != nil)
        }
        let plain = ImageRenderer(content: SyncStatusBanner(progress: .idle, lastSync: nil).frame(width: 390))
        #expect(plain.uiImage != nil)
    }

    @Test("Sync preferences persist, clamp the window and default sensibly")
    func preferences() throws {
        let suite = "SyncStatusTests-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let defaults = try #require(UserDefaults(suiteName: suite))
        let preferences = SyncPreferences(defaults: defaults)
        #expect(preferences.windowDays == SyncPreferences.defaultWindowDays)
        preferences.windowDays = 5
        #expect(preferences.windowDays == 28)
        preferences.windowDays = 5_000
        #expect(preferences.windowDays == 730)
        preferences.windowDays = 90
        #expect(SyncPreferences(defaults: defaults).windowDays == 90)

        #expect(preferences.lastSyncEpochSec == nil)
        preferences.lastSyncEpochSec = 1_796_904_000
        #expect(preferences.lastSyncEpochSec == 1_796_904_000)
        preferences.lastSyncEpochSec = nil
        #expect(preferences.lastSyncEpochSec == nil)

        preferences.lastFailure = .rateLimited
        #expect(SyncPreferences(defaults: defaults).lastFailure == .rateLimited)
        preferences.lastFailure = nil
        #expect(preferences.lastFailure == nil)
        defaults.set("SOMETHING_NEWER", forKey: "lastSyncFailure")
        #expect(preferences.lastFailure == nil, "an unknown stored failure reads as none")

        preferences.garminKeyRejected = true
        #expect(preferences.garminKeyRejected)

        #expect(preferences.profile == RunnerProfile())
        var profile = RunnerProfile()
        profile.name = "Ada"
        profile.maxHr = 188
        preferences.profile = profile
        #expect(SyncPreferences(defaults: defaults).profile == profile)
        defaults.set(Data("not json".utf8), forKey: "runnerProfile")
        #expect(preferences.profile == RunnerProfile(), "an unreadable profile reads as empty")
    }

    @Test("The lock refuses a second holder until released")
    func lock() {
        let lock = SyncLock()
        #expect(lock.tryAcquire())
        #expect(lock.isHeld)
        #expect(!lock.tryAcquire())
        lock.release()
        #expect(!lock.isHeld)
        #expect(lock.tryAcquire())
    }

    @Test("Changes track new ids and the earliest changed day until drained")
    func changeTracker() {
        var changes = ChangeTracker()
        #expect(!changes.dirty)
        changes.note(dates: ["2026-12-05", "2026-12-01", "2026-12-09"], newIds: [1, 2])
        #expect(changes.dirty)
        changes.note(dates: ["2026-12-03"], newIds: [3])
        let (ids, from) = changes.drain()
        #expect(ids == [1, 2, 3])
        #expect(from == "2026-12-01")
        #expect(!changes.dirty)
        #expect(changes.newIds == [1, 2, 3], "new ids are kept for the outcome")
        let (none, noDate) = changes.drain()
        #expect(none.isEmpty && noDate == nil)
        // An edited activity is computed again but is not new (#934).
        changes.note(dates: ["2026-12-08"], newIds: [], changedIds: [4])
        let (edited, editedFrom) = changes.drain()
        #expect(edited == [4] && editedFrom == "2026-12-08")
        #expect(changes.newIds == [1, 2, 3])
    }

    @Test("Only the key and throttling stop the FIT downloads")
    func fitStops() {
        #expect(GarminError.keyMissing.stopsFitDownloads)
        #expect(GarminError.keyInvalid.stopsFitDownloads)
        #expect(GarminError.rateLimited(retryAfterSec: 1).stopsFitDownloads)
        #expect(!GarminError.network(reason: "x").stopsFitDownloads)
        #expect(!GarminError.server(code: 500).stopsFitDownloads)
        #expect(!GarminError.http(code: 404).stopsFitDownloads)
        #expect(!GarminError.parse(reason: "x").stopsFitDownloads)
    }

    @Test("The clock's instant reads as ISO-8601 in UTC")
    func nowISO() {
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        #expect(clock.nowISO == "2026-12-10T12:00:00Z")
        #expect(clock.nowLocalISO == clock.nowISO)
    }
}
