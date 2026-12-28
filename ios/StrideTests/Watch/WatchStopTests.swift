import Foundation
import GRDB
import StrideEngine
import Testing
import WorkoutKit

@testable import Stride

/// What a stop does to the week that was sent to the watch.
@MainActor
@Suite("The watch during a stop")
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
    @Test("The note on a run is followed like a check-in, also when its stop cannot be saved", arguments: [true, false])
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
        // A file where the folder should be: nothing can be written.
        if !saves { try Data().write(to: folder) }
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

        if !saves { try FileManager.default.removeItem(at: folder) }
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
        await model.clear()
        #expect(scheduler.removeCount == 0)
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
