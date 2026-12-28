import Foundation
import HealthKit
import StrideEngine
import Testing
import WorkoutKit

@testable import Stride

/// A Watch workout scheduler that records what the app asked of it.
final class FakeWatchScheduler: WatchWorkoutScheduling, @unchecked Sendable {
    private let lock = NSLock()
    private var state: WatchAuthorization
    private let grants: Bool
    private var requests = 0
    private var scheduled: [ScheduledWorkoutPlan] = []
    private var removals = 0
    let isSupported: Bool
    /// How long each look at the schedule and each change takes.
    private let pause: Duration

    init(_ state: WatchAuthorization, grants: Bool = true, supported: Bool = true, pause: Duration = .zero) {
        self.state = state
        self.pause = pause
        self.grants = grants
        isSupported = supported
    }

    var requestCount: Int { lock.withLock { requests } }
    var removeCount: Int { lock.withLock { removals } }
    var plans: [ScheduledWorkoutPlan] { lock.withLock { scheduled } }

    func authorization() async -> WatchAuthorization { lock.withLock { state } }

    func requestAuthorization() async -> WatchAuthorization {
        lock.withLock {
            requests += 1
            state = grants ? .authorized : .denied
            return state
        }
    }

    func scheduledWorkouts() async -> [ScheduledWorkoutPlan] {
        try? await Task.sleep(for: pause)
        return lock.withLock { scheduled }
    }

    func schedule(_ plan: WorkoutPlan, at date: DateComponents) async {
        try? await Task.sleep(for: pause)
        lock.withLock { scheduled.append(ScheduledWorkoutPlan(plan, date: date)) }
    }

    func remove(_ plan: WorkoutPlan, at date: DateComponents) async {
        try? await Task.sleep(for: pause)
        lock.withLock {
            removals += 1
            scheduled.removeAll { $0.plan == plan && $0.date == date }
        }
    }
}

/// IOS-091: the engine's watch workouts become WorkoutKit workouts the system accepts, for every workout of
/// workouts.json and every fallback shape (watch-workouts.json), and "Send to Apple Watch" asks for permission only
/// when used, handles a refusal and replaces what it sent before.
@MainActor
@Suite("Send to Apple Watch")
struct WatchWorkoutTests {
    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Watch
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repository root
        .appendingPathComponent("contracts/science-golden/watch-workouts.json")

    /// One `watchWorkout` case: the session as engine JSON, and whether a workout is expected.
    private struct WorkoutCase {
        let name: String
        let session: String
        let expected: Bool
    }

    private static func workoutCases() throws -> [WorkoutCase] {
        let root = try #require(
            try JSONSerialization.jsonObject(with: try Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        return try cases.filter { ($0["fn"] as? String) == "watchWorkout" }.map { golden in
            let input = try #require(golden["input"] as? [String: Any])
            let session = try JSONSerialization.data(withJSONObject: try #require(input["session"]))
            return WorkoutCase(
                name: try #require(golden["name"] as? String),
                session: try #require(String(bytes: session, encoding: .utf8)),
                expected: !(golden["output"] is NSNull))
        }
    }

    private static func expectedGoal(_ step: WatchStep) -> WorkoutGoal {
        switch step.goal {
        case .distance: .distance(step.distanceM ?? 0, .meters)
        case .time: .time(step.durationSec ?? 0, .seconds)
        case .open: .open
        }
    }

    /// The step's goal and alert are the engine's numbers and the system supports both for an outdoor run.
    private static func check(_ built: WorkoutStep, _ step: WatchStep, _ name: String) -> [String] {
        var problems: [String] = []
        if built.goal != expectedGoal(step) { problems.append("\(name): goal \(built.goal)") }
        if !CustomWorkout.supportsGoal(built.goal, activity: .running, location: .outdoor) {
            problems.append("\(name): unsupported goal \(built.goal)")
        }
        if let alert = built.alert {
            if !CustomWorkout.supportsAlert(alert, activity: .running, location: .outdoor) {
                problems.append("\(name): unsupported alert \(alert)")
            }
            if let range = (alert as? SpeedRangeAlert)?.target {
                if range.lowerBound.converted(to: .metersPerSecond).value != step.speedLowMps
                    || range.upperBound.converted(to: .metersPerSecond).value != step.speedHighMps
                {
                    problems.append("\(name): alert \(range)")
                }
            } else if let target = (alert as? SpeedThresholdAlert)?.target {
                if target.converted(to: .metersPerSecond).value != step.speedTargetMps {
                    problems.append("\(name): target \(target)")
                }
            } else {
                problems.append("\(name): not a speed alert")
            }
        } else if step.speedLowMps != nil || step.speedTargetMps != nil {
            problems.append("\(name): the pace has no alert")
        }
        return problems
    }

    /// The blocks have the engine's iterations, purposes, goals and alerts.
    private static func check(_ blocks: [IntervalBlock], _ planned: [WatchBlock], _ name: String) -> [String] {
        guard blocks.count == planned.count else { return ["\(name): \(blocks.count) blocks"] }
        var problems: [String] = []
        for (block, plannedBlock) in zip(blocks, planned) {
            if block.iterations != plannedBlock.iterations { problems.append("\(name): iterations") }
            guard block.steps.count == plannedBlock.steps.count else {
                problems.append("\(name): steps")
                continue
            }
            for (step, plannedStep) in zip(block.steps, plannedBlock.steps) {
                let purpose: IntervalStep.Purpose = plannedStep.purpose == .work ? .work : .recovery
                if step.purpose != purpose { problems.append("\(name): purpose") }
                problems += check(step.step, plannedStep.step, name)
            }
        }
        return problems
    }

    /// The custom workout is the engine's workout, step for step, and every fallback has its words.
    private static func check(_ built: CustomWorkout, _ workout: WatchWorkoutPlan, _ name: String) -> [String] {
        var problems: [String] = []
        if built.displayName != workout.displayName { problems.append("\(name): name") }
        if built.activity != .running || built.location != .outdoor { problems.append("\(name): activity") }
        if (built.warmup == nil) != (workout.warmup == nil) { problems.append("\(name): warm-up") }
        if (built.cooldown == nil) != (workout.cooldown == nil) { problems.append("\(name): cool-down") }
        if let step = built.warmup, let planned = workout.warmup {
            problems += check(step, planned, "\(name) warm-up")
        }
        if let step = built.cooldown, let planned = workout.cooldown {
            problems += check(step, planned, "\(name) cool-down")
        }
        problems += check(built.blocks, workout.blocks, name)
        for fallback in workout.fallbacks where WatchText.fallback(fallback).isEmpty {
            problems.append("\(name): \(fallback.reason) has no text")
        }
        return problems
    }

    @Test("Every workout in workouts.json and every fallback shape becomes a WorkoutKit workout")
    func everyWorkoutMaps() throws {
        let cases = try Self.workoutCases()
        #expect(cases.count >= 90)
        var problems: [String] = []
        for golden in cases {
            guard let workout = try StrideEngine.shared.watchWorkout(sessionJson: golden.session) else {
                if golden.expected { problems.append("\(golden.name): no workout") }
                continue
            }
            problems += Self.check(WatchWorkoutBuilder.customWorkout(workout), workout, golden.name)
        }
        #expect(problems.isEmpty, "\(problems.count) problems:\n\(problems.prefix(30).joined(separator: "\n"))")
    }

    @Test("A session's day is its date components")
    func dateComponents() throws {
        let store = try PlanFixture.storeWithPlan()
        let sessions = try WatchWeekLoader.sessions(context: PlanFixture.context(store, at: PlanFixture.midPlan))
        let first = try #require(sessions.first)
        let date = WatchWorkoutBuilder.dateComponents(first)
        #expect(first.date >= "2027-01-20" && first.date <= "2027-01-26")
        #expect(date.year == first.year && date.month == first.month && date.day == first.day)
        #expect(date.hour == nil)
    }

    @Test("Without a saved plan there is nothing to send")
    func noPlanNoSessions() throws {
        #expect(try WatchWeekLoader.sessions(context: PlanFixture.context(try PlanFixture.store())).isEmpty)
    }

    private func makeModel(
        _ scheduler: FakeWatchScheduler, _ name: String
    ) throws -> (WatchSendModel, WatchSendMemory) {
        let store = try PlanFixture.storeWithPlan()
        let context = PlanFixture.context(store, at: PlanFixture.midPlan)
        let defaults = try #require(UserDefaults(suiteName: "watch-\(name)"))
        defaults.removePersistentDomain(forName: "watch-\(name)")
        let memory = WatchSendMemory(defaults: defaults)
        return (WatchSendModel(context: context, scheduler: scheduler, memory: memory), memory)
    }

    @Test("Preparing the week never asks for permission")
    func preparingDoesNotAsk() async throws {
        let scheduler = FakeWatchScheduler(.notDetermined)
        let (model, _) = try makeModel(scheduler, "prepare")
        await model.prepare()
        #expect(!model.sessions.isEmpty)
        #expect(scheduler.requestCount == 0)
        #expect(scheduler.plans.isEmpty)
        #expect(model.step == .idle)
    }

    @Test("Send asks once, then schedules every session of the week on its day")
    func sendAsksThenSchedules() async throws {
        let scheduler = FakeWatchScheduler(.notDetermined)
        let (model, memory) = try makeModel(scheduler, "send")
        await model.prepare()
        await model.send(key: "plan#1@2027-01-20")
        let sessions = model.sessions
        #expect(scheduler.requestCount == 1)
        #expect(model.step == .sent(count: sessions.count))
        // ScheduledWorkoutPlan fills in the rest of the components (calendar, midnight): the day is what was sent.
        #expect(
            scheduler.plans.map { [$0.date.year, $0.date.month, $0.date.day] }
                == sessions.map { [$0.year, $0.month, $0.day] })
        #expect(scheduler.plans.count == sessions.count)
        for (scheduled, session) in zip(scheduler.plans, sessions) {
            #expect(scheduled.plan == WatchWorkoutBuilder.workoutPlan(session.workout, id: scheduled.plan.id))
        }
        #expect(memory.sentKey == "plan#1@2027-01-20")
        model.dismiss()
        #expect(model.step == .idle)
    }

    @Test("Sending again replaces the workouts sent before instead of adding to them")
    func sendingAgainReplaces() async throws {
        let scheduler = FakeWatchScheduler(.authorized)
        let (model, _) = try makeModel(scheduler, "again")
        await model.send(key: "plan#1@2027-01-20")
        let count = scheduler.plans.count
        #expect(count > 0)
        await model.send(key: "plan#1@2027-01-20")
        #expect(scheduler.plans.count == count)
        #expect(scheduler.removeCount == count)
        #expect(scheduler.requestCount == 0, "permission already given: no prompt")
    }

    @Test("A re-plan sends the week again, replacing it, only after the user sent it and never with a prompt")
    func aReplanResends() async throws {
        let scheduler = FakeWatchScheduler(.authorized)
        let (model, memory) = try makeModel(scheduler, "replan")
        await model.resendIfNeeded(key: "plan#2@2027-01-20")
        #expect(scheduler.plans.isEmpty, "never sent: nothing is sent on its own")

        await model.send(key: "plan#1@2027-01-20")
        let count = scheduler.plans.count
        await model.resendIfNeeded(key: "plan#1@2027-01-20")
        #expect(scheduler.removeCount == 0, "the same revision and day: nothing to do")
        await model.resendIfNeeded(key: "plan#2@2027-01-20")
        #expect(scheduler.plans.count == count)
        #expect(scheduler.removeCount == count)
        #expect(memory.sentKey == "plan#2@2027-01-20")

        let asks = FakeWatchScheduler(.notDetermined)
        let (other, otherMemory) = try makeModel(asks, "replan-ask")
        otherMemory.sentKey = "plan#1@2027-01-20"
        await other.resendIfNeeded(key: "plan#2@2027-01-20")
        #expect(asks.requestCount == 0)
        #expect(asks.plans.isEmpty)
    }

    @Test("A refusal, now or earlier, points to Settings and schedules nothing")
    func refusalIsHandled() async throws {
        let refuses = FakeWatchScheduler(.notDetermined, grants: false)
        let (model, memory) = try makeModel(refuses, "refuse")
        await model.send(key: "plan#1@2027-01-20")
        #expect(refuses.requestCount == 1)
        #expect(model.step == .denied)
        #expect(refuses.plans.isEmpty)
        #expect(memory.sentKey == nil)

        let off = FakeWatchScheduler(.denied)
        let (earlier, _) = try makeModel(off, "refused-earlier")
        await earlier.send(key: "plan#1@2027-01-20")
        #expect(off.requestCount == 0, "a refused prompt is not shown again")
        #expect(earlier.step == .denied)
        #expect(off.plans.isEmpty)
    }

    @Test("A device that cannot schedule workouts says so and asks nothing")
    func unsupportedDevice() async throws {
        let scheduler = FakeWatchScheduler(.notDetermined, supported: false)
        let (model, _) = try makeModel(scheduler, "unsupported")
        await model.send(key: "plan#1@2027-01-20")
        #expect(model.step == .unsupported)
        #expect(scheduler.requestCount == 0)
        #expect(scheduler.plans.isEmpty)
    }

    @Test("Restricted scheduling reads as denied")
    func restrictedIsDenied() {
        #expect(SystemWatchScheduler.authorization(.restricted) == .denied)
        #expect(SystemWatchScheduler.authorization(.denied) == .denied)
        #expect(SystemWatchScheduler.authorization(.authorized) == .authorized)
        #expect(SystemWatchScheduler.authorization(.notDetermined) == .notDetermined)
    }
}
