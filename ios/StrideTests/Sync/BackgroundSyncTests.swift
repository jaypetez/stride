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

    @Test("Before the first start is finished nothing syncs or reports by itself (IOS-135)")
    func beforeTheFirstStartIsFinished() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let store = MorningFixture.Defaults()
        defer { store.remove() }
        store.setting.isOn = true
        store.setting.minuteOfDay = 11 * 60
        let notifier = FakeMorningNotifier()
        func controller(_ gate: SyncGate, _ scheduler: RecordingScheduler) -> SyncController {
            SyncController(
                status: harness.status, syncer: harness.syncer,
                background: BackgroundSync(
                    syncer: harness.syncer, scheduler: scheduler, clock: harness.clock,
                    morning: MorningReporter(
                        setting: store.setting, notifier: notifier,
                        reports: FakeMorningReports(MorningFixture.report(sleep: true)), clock: harness.clock),
                    gate: gate),
                preferences: harness.preferences)
        }

        let scheduler = RecordingScheduler()
        let closed = controller(SyncGate(maySync: { false }, maySuggest: { false }), scheduler)
        await closed.appLaunched()
        await closed.checkMorningReportOnResume()
        #expect(await closed.handleAppRefresh() == nil)
        #expect(closed.lastSyncEpochSec == nil && closed.progress == .idle)
        #expect(scheduler.requests.isEmpty && notifier.posts.isEmpty)

        // Connected on its last step: runs come in, but nothing suggests a run yet.
        let connected = controller(SyncGate(maySuggest: { false }), RecordingScheduler())
        await connected.appLaunched()
        #expect(connected.lastSyncEpochSec != nil && notifier.posts.isEmpty)
        // Finished: as always.
        await controller(SyncGate(), RecordingScheduler()).appLaunched()
        #expect(notifier.posts.count == 1)
    }

    @Test("The end of the first start asks for the daily refresh and syncs, which its launch did not (IOS-135)")
    func theFirstStartEnds() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let fixture = MorningFixture.Defaults()
        defer { fixture.remove() }
        let store = OnboardingStore(defaults: fixture.defaults)
        let scheduler = RecordingScheduler()
        let controller = SyncController(
            status: harness.status, syncer: harness.syncer,
            background: BackgroundSync(
                syncer: harness.syncer, scheduler: scheduler, clock: harness.clock,
                gate: SyncGate(maySync: { store.onboardingComplete }, maySuggest: { false })),
            preferences: harness.preferences)
        await controller.appLaunched()
        #expect(scheduler.requests.isEmpty && controller.lastSyncEpochSec == nil)
        store.complete(profileJSON: "{}", parqFlagged: false)
        await controller.appLaunched()
        #expect(scheduler.requests.count == 1 && controller.lastSyncEpochSec != nil)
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
