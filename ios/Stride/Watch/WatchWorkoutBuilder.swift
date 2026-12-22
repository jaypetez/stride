import Foundation
import HealthKit
import StrideEngine
import WorkoutKit

/// Builds WorkoutKit values from the engine's watch workouts (IOS-091). The engine (core:shared `WatchWorkouts`)
/// decides the shape, the goals in metres or seconds and the pace bands as speeds in m/s; this only wraps those
/// numbers in WorkoutKit's types. No maths here (ADR 0012).
enum WatchWorkoutBuilder {
    static let activity: HKWorkoutActivityType = .running
    static let location: HKWorkoutSessionLocationType = .outdoor

    /// The session as a custom running workout: warm-up, blocks and cool-down, named after the session.
    static func customWorkout(_ plan: WatchWorkoutPlan) -> CustomWorkout {
        CustomWorkout(
            activity: activity, location: location, displayName: plan.displayName,
            warmup: plan.warmup.map(step), blocks: plan.blocks.map(block), cooldown: plan.cooldown.map(step))
    }

    /// The session as a plan the scheduler and `workoutPreview` take.
    static func workoutPlan(_ plan: WatchWorkoutPlan, id: UUID = UUID()) -> WorkoutPlan {
        WorkoutPlan(.custom(customWorkout(plan)), id: id)
    }

    /// The session's day, as the scheduler takes it.
    static func dateComponents(_ session: WatchSession) -> DateComponents {
        DateComponents(year: session.year, month: session.month, day: session.day)
    }

    static func block(_ block: WatchBlock) -> IntervalBlock {
        IntervalBlock(steps: block.steps.map(intervalStep), iterations: block.iterations)
    }

    static func intervalStep(_ interval: WatchIntervalStep) -> IntervalStep {
        switch interval.purpose {
        case .work: IntervalStep(.work, step: step(interval.step))
        case .recovery: IntervalStep(.recovery, step: step(interval.step))
        }
    }

    static func step(_ step: WatchStep) -> WorkoutStep {
        WorkoutStep(goal: goal(step), alert: alert(step))
    }

    /// The step's goal: its distance in metres, its time in seconds, or open.
    static func goal(_ step: WatchStep) -> WorkoutGoal {
        switch step.goal {
        case .distance: step.distanceM.map { WorkoutGoal.distance($0, .meters) } ?? .open
        case .time: step.durationSec.map { WorkoutGoal.time($0, .seconds) } ?? .open
        case .open: .open
        }
    }

    /// The step's pace band as a current-speed range alert; nil without a band.
    static func alert(_ step: WatchStep) -> SpeedRangeAlert? {
        guard let low = step.speedLowMps, let high = step.speedHighMps, low <= high else { return nil }
        let range =
            Measurement(
                value: low, unit: UnitSpeed.metersPerSecond)...Measurement(
                value: high, unit: UnitSpeed.metersPerSecond)
        return SpeedRangeAlert(target: range, metric: .current)
    }
}
