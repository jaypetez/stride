import Foundation
import GRDB
import StrideEngine
import Testing
import WorkoutKit

@testable import Stride

/// What a stop does to the week that was sent to the watch.
@MainActor
@Suite("The watch during a stop", .appCheckInsStayEmpty)
struct WatchStopTests {
    @Test("A stop takes the sent week off the watch, also when the plan cannot be read, and it comes back after")
    func aStopClearsTheWatch() async throws {
        let (store, context) = try PlanFixture.adaptStore("watch-stop")
        let scheduler = FakeWatchScheduler(.authorized)
        let defaults = try #require(UserDefaults(suiteName: "watch-stop"))
        defaults.removePersistentDomain(forName: "watch-stop")
        let memory = WatchSendMemory(defaults: defaults)
        let key = "plan#1@\(PlanFixture.adaptToday)"
        await WatchSendModel(context: context, scheduler: scheduler, memory: memory).send(key: key)
        let sent = scheduler.plans.count
        #expect(sent > 0)

        let follower = CheckInFollower(context: context, scheduler: scheduler, memory: memory)
        follower.start()
        let saved = try #require(try store.savedPlan())
        try store.savePlan(id: saved.planId, json: "{", state: saved.stateJson, keepingPrevious: false)
        try context.checkIns.answer(.cardiac, store.mode, clock: context.clock)
        try await follower.settle(runs: 1)
        #expect(scheduler.plans.isEmpty)

        try store.savePlan(id: saved.planId, json: saved.planJson, state: saved.stateJson, keepingPrevious: false)
        try context.checkIns.clinicianCleared(store.mode, clock: context.clock)
        try await follower.settle(runs: 2)
        #expect(scheduler.plans.count == sent)
        #expect(scheduler.requestCount == 0)
    }

    /// #1313: the run's page knows nothing of the watch or the notification, and every answer is followed once.
    @Test("The note on a run is followed like a check-in, also when it cannot be saved", arguments: [true, false])
    func aRunsNoteIsFollowed(saves: Bool) async throws {
        let name = "watch-run-note-\(saves)"
        let (store, made) = try PlanFixture.adaptStore(name)
        var context = made
        let run = try RunsFixture.routedRun(in: store).id
        // Yesterday's, so that its note can stop training.
        try store.write { db in
            try db.execute(sql: "UPDATE activity SET local_date = '2027-01-12' WHERE id = ?", arguments: [run])
        }
        let folder = FileManager.default.temporaryDirectory.appending(component: "\(name)-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: folder) }
        // It can be read, but nothing can be written to it.
        try FileManager.default.createDirectory(
            at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: saves ? 0o700 : 0o500])
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.path()) }
        context.checkIns = CheckInStore(directory: folder)
        let notifier = FakeMorningNotifier()
        context.notifier = notifier
        let defaults = try #require(UserDefaults(suiteName: name))
        defaults.removePersistentDomain(forName: name)
        let memory = WatchSendMemory(defaults: defaults)
        let scheduler = FakeWatchScheduler(.authorized)
        await WatchSendModel(context: context, scheduler: scheduler, memory: memory).send(key: "before")
        let sent = scheduler.plans.count
        try #require(sent > 0)

        let follower = CheckInFollower(context: context, scheduler: scheduler, memory: memory)
        follower.start()
        let rows = store
        let model = RunFeelModel(
            store: RunFeelStore(store: { rows }, clock: context.clock, checkIns: context.checkIns))
        _ = await model.save(run, effort: nil, note: "I fainted")
        try await follower.settle(runs: 1)
        #expect(scheduler.plans.isEmpty && notifier.cancelCount == 1)

        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: folder.path())
        _ = await model.answerSign(had: false)
        try await follower.settle(runs: 2)
        #expect(scheduler.plans.count == sent && notifier.cancelCount == 1)
    }

    @Test("A stop leaves the watch alone when no week was ever sent")
    func aStopWithoutASentWeek() async throws {
        let scheduler = FakeWatchScheduler(.authorized)
        let (_, context) = try PlanFixture.adaptStore("watch-never-sent")
        let defaults = try #require(UserDefaults(suiteName: "watch-never-sent"))
        defaults.removePersistentDomain(forName: "watch-never-sent")
        let model = WatchSendModel(
            context: context, scheduler: scheduler, memory: WatchSendMemory(defaults: defaults))
        await model.prepare()
        let session = try #require(model.sessions.first)
        await scheduler.schedule(
            WatchWorkoutBuilder.workoutPlan(session.workout), at: WatchWorkoutBuilder.dateComponents(session))
        await model.resendAfterAnswer(key: nil)
        #expect(scheduler.removeCount == 0)
    }

    /// A week that was sent, and what follows the answers in `folder`.
    @MainActor
    private struct Sent {
        let context: PlanContext
        let scheduler: FakeWatchScheduler
        let memory: WatchSendMemory
        let folder: URL
        let workouts: Int

        init(_ name: String, pause: Duration = .zero) async throws {
            var context = try PlanFixture.adaptStore(name).1
            folder = FileManager.default.temporaryDirectory.appending(component: "\(name)-\(UUID().uuidString)")
            context.checkIns = CheckInStore(directory: folder)
            self.context = context
            let defaults = try #require(UserDefaults(suiteName: name))
            defaults.removePersistentDomain(forName: name)
            memory = WatchSendMemory(defaults: defaults)
            scheduler = FakeWatchScheduler(.authorized, pause: pause)
            await WatchSendModel(context: context, scheduler: scheduler, memory: memory).send(key: "before")
            workouts = scheduler.plans.count
            try #require(workouts > 0)
        }

        func follower() -> CheckInFollower {
            CheckInFollower(context: context, scheduler: scheduler, memory: memory)
        }

        func remove() { try? FileManager.default.removeItem(at: folder) }
    }

    @Test("A stop that was never followed is followed when the app opens; a normal start sends nothing")
    func atLaunch() async throws {
        let sent = try await Sent("watch-launch")
        defer { sent.remove() }
        let follower = sent.follower()
        await follower.checkForStop()
        try await follower.settle(runs: 0)
        #expect(sent.scheduler.removeCount == 0 && sent.memory.sentKey == "before")

        // The app ended between keeping the stop and following it.
        try CheckInStore(directory: sent.folder).answer(.cardiac, .real, clock: sent.context.clock)
        await follower.checkForStop()
        try await follower.settle(runs: 1)
        #expect(sent.scheduler.plans.isEmpty)
    }

    @Test("Answers that cannot be read any more are a stop, on the watch too")
    func unreadableAtLaunch() async throws {
        let sent = try await Sent("watch-unreadable")
        defer { sent.remove() }
        try FileManager.default.createDirectory(at: sent.folder, withIntermediateDirectories: true)
        try Data("{".utf8).write(to: sent.folder.appending(component: CheckInStore.fileName))
        let follower = sent.follower()
        await follower.checkForStop()
        try await follower.settle(runs: 1)
        #expect(sent.scheduler.plans.isEmpty)
    }

    @Test("A change to the plan and its undo reach the watch with no page open, but only a week that was sent before")
    func aChangeReachesTheWatch() async throws {
        let sent = try await Sent("watch-plan-change")
        defer { sent.remove() }
        let follower = sent.follower()
        follower.start()
        func days() -> [Int] { sent.scheduler.plans.compactMap(\.date.day).sorted() }
        let first = days()
        let session = try #require(try WatchWeekLoader.sessions(context: sent.context).last)
        let change = PlanChangeModel(store: PlanChangeStore(context: sent.context))
        await change.preview(.skip(date: session.date))
        await change.apply()
        try #require(change.successes == 1)
        try await follower.settle(runs: 1)
        #expect(days().count == first.count - 1)
        #expect(sent.memory.sentKey?.hasSuffix(PlanFixture.adaptToday) == true)

        await change.undo()
        try await follower.settle(runs: 2)
        #expect(days() == first)

        // The runner took the week off, or never sent one.
        sent.memory.sentKey = nil
        let removals = sent.scheduler.removeCount
        await change.preview(.skip(date: session.date))
        await change.apply()
        try await follower.settle(runs: 3)
        #expect(sent.scheduler.removeCount == removals && sent.scheduler.requestCount == 0)
    }

    @Test("A deleted plan leaves nothing on the watch, and its week comes back with it")
    func aDeletedPlan() async throws {
        let sent = try await Sent("watch-plan-deleted")
        defer { sent.remove() }
        let follower = sent.follower()
        follower.start()
        func days() -> [Int] { sent.scheduler.plans.compactMap(\.date.day).sorted() }
        let first = days()
        let plan = PlanModel(context: sent.context)
        await plan.load()
        await plan.delete()
        try await follower.settle(runs: 1)
        #expect(sent.scheduler.plans.isEmpty)

        await plan.restore()
        try await follower.settle(runs: 2)
        #expect(days() == first)

        // The runner never sent one.
        sent.memory.sentKey = nil
        let removals = sent.scheduler.removeCount
        await plan.delete()
        try await follower.settle(runs: 3)
        #expect(sent.scheduler.removeCount == removals && sent.scheduler.requestCount == 0)
    }

    @Test("The demo changes nothing on the runner's own watch")
    func demo() async throws {
        let sent = try await Sent("watch-demo")
        defer { sent.remove() }
        let demo = try StrideStore.inMemory(.demo)
        try DemoMode.load(into: demo, today: PlanFixture.adaptToday, fallbackZone: .gmt)
        let checkIns = CheckInStore()
        let notifier = FakeMorningNotifier()
        let context = PlanContext(
            store: { demo }, clock: sent.context.clock, units: { .metric }, preferences: sent.context.preferences,
            checkIns: checkIns, notifier: notifier)
        let follower = CheckInFollower(context: context, scheduler: sent.scheduler, memory: sent.memory)
        follower.start()
        try checkIns.answer(.cardiac, .demo, clock: context.clock)
        try await follower.settle(runs: 1)
        await follower.checkForStop()
        try await follower.settle(runs: 1)
        // As after a change to the demo's plan.
        checkIns.announce()
        try await follower.settle(runs: 2)
        let page = WatchSendModel(context: context, scheduler: sent.scheduler, memory: sent.memory)
        await page.resendIfNeeded(key: "demo")
        // The sheet shows the week and says why it has no button; nothing is sent by another way either.
        await page.prepare()
        #expect(page.isDemo)
        await page.send(key: "demo")
        #expect(page.step == .idle)
        #expect(sent.scheduler.removeCount == 0 && sent.scheduler.plans.count == sent.workouts)
        #expect(notifier.cancelCount == 0 && sent.memory.sentKey == "before")
    }

    @Test("A first send that is cut off is known, so that a stop finds its workouts")
    func aSendThatIsCutOff() async throws {
        let sent = try await Sent("watch-cut-off", pause: .milliseconds(20))
        defer { sent.remove() }
        sent.memory.sentKey = nil
        let page = WatchSendModel(context: sent.context, scheduler: sent.scheduler, memory: sent.memory)
        let sending = Task { await page.send(key: "first") }
        for _ in 0..<500 where sent.memory.sentKey == nil {
            try await Task.sleep(for: .milliseconds(2))
        }
        #expect(sent.memory.sentKey == WatchSendMemory.expired, "before the last workout is there")
        await sending.value
        #expect(sent.memory.sentKey == "first")
    }
}

extension WatchStopTests {
    @Test("Deleting all data takes the scheduled workouts off the watch")
    func deleteAllData() async throws {
        let harness = try YouHarness(watch: FakeWatchScheduler(.authorized))
        defer { harness.remove() }
        let context = try PlanFixture.adaptStore("watch-delete-all").1
        let memory = WatchSendMemory(defaults: harness.defaults)
        await WatchSendModel(context: context, scheduler: harness.watch, memory: memory).send(key: "week")
        try #require(!harness.watch.plans.isEmpty)
        try await YouDataEraser.wipeEverything(services: harness.services)
        #expect(harness.watch.plans.isEmpty && memory.sentKey == nil && harness.watch.requestCount == 0)
    }

    @Test("A session that is done does not go back on the watch when its plan comes back or its week is sent again")
    func aDoneSession() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let context = SessionFixture.context(fixture)
        let key = "\(context.clock.today).0"
        func week() throws -> [String] { try WatchWeekLoader.sessions(context: context).map(\.key) }
        func mark(_ action: PlanMarkAction) throws {
            try PlanAdaptLoader.mark(
                key, action: action, store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
        }
        // Today's run was matched to it.
        let rest = try week()
        #expect(!rest.isEmpty && !rest.contains(key))
        let plan = PlanModel(context: context)
        await plan.load()
        await plan.delete()
        #expect(try week().isEmpty)
        await plan.restore()
        #expect(try week() == rest)

        try mark(.unlink)
        #expect(try week().contains(key))
        // Also without a run, when the runner says so.
        try mark(.done)
        #expect(try !week().contains(key))
        // A skipped session can still be run.
        try mark(.skipped)
        #expect(try week().contains(key))
    }

    @Test("Whoever asks, one replacement ends before the next begins: no workout twice")
    func oneAtATime() async throws {
        let sent = try await Sent("watch-turns", pause: .milliseconds(5))
        defer { sent.remove() }
        let models = (0..<3).map { _ in
            WatchSendModel(context: sent.context, scheduler: sent.scheduler, memory: sent.memory)
        }
        let turns = models.enumerated().map { index, model in
            Task { await model.resendIfNeeded(key: "revision \(index)") }
        }
        for turn in turns { await turn.value }
        #expect(sent.scheduler.plans.count == sent.workouts)
    }

    @Test("A stop during another replacement still takes every workout away")
    func aStopDuringAResend() async throws {
        let sent = try await Sent("watch-stop-during", pause: .milliseconds(20))
        defer { sent.remove() }
        let follower = sent.follower()
        follower.start()
        let page = WatchSendModel(context: sent.context, scheduler: sent.scheduler, memory: sent.memory)
        let resend = Task { await page.resendIfNeeded(key: "after") }
        for _ in 0..<500 where sent.scheduler.removeCount == 0 {
            try await Task.sleep(for: .milliseconds(2))
        }
        try sent.context.checkIns.answer(.cardiac, .real, clock: sent.context.clock)
        await resend.value
        try await follower.settle(runs: 1)
        #expect(sent.scheduler.plans.isEmpty)
        // The page's next try finds the stop.
        await page.resendIfNeeded(key: "later")
        #expect(sent.scheduler.plans.isEmpty)
    }
}

extension CheckInFollower {
    /// Waits until the answers so far are followed, `runs` times in all and no more.
    func settle(runs expected: Int) async throws {
        for _ in 0..<500 where runs < expected || isRunning {
            try await Task.sleep(for: .milliseconds(10))
        }
        try await Task.sleep(for: .milliseconds(50))
        #expect(runs == expected && !isRunning)
    }
}
