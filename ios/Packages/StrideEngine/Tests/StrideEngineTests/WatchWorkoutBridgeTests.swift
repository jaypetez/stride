import Foundation
import StrideEngine
import Testing

/// Apple Watch workouts (IOS-091): every case of watch-workouts.json through the facade. The file is Kotlin-generated
/// from core:shared's `WatchWorkouts`: every Daniels library workout of workouts.json, the fallback shapes and the
/// coming week of a demo-season plan.
@Suite struct WatchWorkoutBridgeTests {
    let engine = StrideEngine.shared

    @Test func watchWorkoutsGoldenMatches() throws {
        try Golden.replay(
            "watch-workouts.json",
            [
                "watchWorkout": { golden in
                    guard let workout = try engine.watchWorkout(sessionJson: try golden.json("session")) else {
                        return NSNull()
                    }
                    return try Golden.tree(workout)
                },
                "watchWeek": { golden in
                    let plan = try TrainingPlan(json: try golden.json("plan"))
                    return try Golden.tree(try engine.watchWeek(plan, today: try #require(golden.string("today"))))
                },
            ])
    }

    @Test func aRestDayHasNoWorkout() throws {
        let rest = #"{"type":"rest","title":"Rest","description":"Rest","rationale":""}"#
        #expect(try engine.watchWorkout(sessionJson: rest) == nil)
    }

    @Test func aBrokenSessionThrows() {
        #expect(throws: EngineError.self) { try engine.watchWorkout(sessionJson: "{}") }
    }
}
