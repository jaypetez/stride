import BackgroundTasks
import Foundation
import SwiftUI
import Testing

@testable import Stride

/// Records submitted requests instead of calling `BGTaskScheduler`; optionally refuses them.
final class RecordingScheduler: BackgroundTaskSubmitting, @unchecked Sendable {
    private let lock = NSLock()
    private var submitted: [BGTaskRequest] = []
    let refuses: Bool

    init(refuses: Bool = false) {
        self.refuses = refuses
    }

    var requests: [BGTaskRequest] { lock.withLock { submitted } }

    func submit(_ request: BGTaskRequest) throws {
        if refuses { throw URLError(.cannotConnectToHost) }
        lock.withLock { submitted.append(request) }
    }
}

/// The daily background refresh (IOS-032): registered in Info.plist, scheduled about a day ahead, and its handler
/// (driven directly here, as iOS would) schedules the next refresh and syncs.
@MainActor
@Suite("Background sync")
struct BackgroundSyncTests {
    @Test("The refresh task is permitted in Info.plist with the fetch background mode")
    func registeredInInfoPlist() throws {
        let url = try #require(Bundle.main.url(forResource: "Info", withExtension: "plist"))
        let plist = try PropertyListSerialization.propertyList(from: Data(contentsOf: url), format: nil)
        let info = try #require(plist as? [String: Any])
        let identifiers = try #require(info["BGTaskSchedulerPermittedIdentifiers"] as? [String])
        #expect(identifiers.contains(BackgroundSync.taskIdentifier))
        let modes = try #require(info["UIBackgroundModes"] as? [String])
        #expect(modes.contains("fetch"))
    }

    @Test("The handler schedules the next refresh about a day ahead, then syncs")
    func handlerSchedulesAndSyncs() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let scheduler = RecordingScheduler()
        let background = BackgroundSync(syncer: harness.syncer, scheduler: scheduler, clock: harness.clock)

        let outcome = await background.handleAppRefresh()
        guard case .success(let added) = outcome else {
            Issue.record("the background sync failed: \(outcome)")
            return
        }
        #expect(added > 0)
        let request = try #require(scheduler.requests.first as? BGAppRefreshTaskRequest)
        #expect(scheduler.requests.count == 1)
        #expect(request.identifier == BackgroundSync.taskIdentifier)
        #expect(request.earliestBeginDate == SyncHarness.now.addingTimeInterval(BackgroundSync.interval))
    }

    @Test("A refused schedule still syncs")
    func refusedSchedule() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let background = BackgroundSync(
            syncer: harness.syncer, scheduler: RecordingScheduler(refuses: true), clock: harness.clock)
        #expect(!background.schedule())
        await harness.client.set(failure: .keyMissing)
        #expect(await background.handleAppRefresh() == .stop(.keyMissing))
    }

    @Test("The controller syncs on launch, on pull and in the background, and shows the stored failure")
    func controller() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let scheduler = RecordingScheduler()
        let controller = SyncController(
            status: harness.status, syncer: harness.syncer,
            background: BackgroundSync(syncer: harness.syncer, scheduler: scheduler, clock: harness.clock),
            preferences: harness.preferences)

        await harness.client.set(failure: .network(reason: "URLError(-1009)"))
        #expect(await controller.syncOnLaunch() == .retry(.offline))
        #expect(scheduler.requests.count == 1)
        #expect(controller.progress == .failed(.offline))
        #expect(controller.lastSyncEpochSec == nil)

        await harness.client.set(failure: nil)
        guard case .success = await controller.syncNow() else {
            Issue.record("pull-to-refresh should sync")
            return
        }
        #expect(controller.lastSyncEpochSec == 1_796_904_000)
        #expect(await controller.handleAppRefresh() == .success(newActivities: 0))
        #expect(scheduler.requests.count == 2)
    }

    @Test("The sync status card renders for a live controller")
    func statusCardRenders() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let controller = SyncController(
            status: harness.status, syncer: harness.syncer,
            background: BackgroundSync(syncer: harness.syncer, scheduler: RecordingScheduler(), clock: harness.clock),
            preferences: harness.preferences)
        let renderer = ImageRenderer(
            content: SyncStatusBanner(progress: controller.progress, lastSync: nil).frame(width: 390, height: 200))
        #expect(renderer.uiImage != nil)
        #expect(AppServices.isTestHost)
        #expect(AppServices.liveSync() == nil, "the unit-test host never syncs")
    }
}
