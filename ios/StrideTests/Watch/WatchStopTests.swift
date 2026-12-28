import Foundation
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

        let saved = try #require(try store.savedPlan())
        try store.savePlan(id: saved.planId, json: "{", state: saved.stateJson, keepingPrevious: false)
        try context.checkIns.answer(.cardiac, store.mode, clock: context.clock)
        let model = PlanModel(context: context)
        await model.load()
        let stop = context.checkIns.summary(store.mode, clock: context.clock)
        await model.watchFollows(stop, scheduler: scheduler, memory: memory)
        #expect(scheduler.plans.isEmpty)

        try store.savePlan(id: saved.planId, json: saved.planJson, state: saved.stateJson, keepingPrevious: false)
        try context.checkIns.clinicianCleared(store.mode, clock: context.clock)
        await model.load()
        let clear = context.checkIns.summary(store.mode, clock: context.clock)
        await model.watchFollows(clear, scheduler: scheduler, memory: memory)
        #expect(scheduler.plans.count == sent)
        #expect(scheduler.requestCount == 0)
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
