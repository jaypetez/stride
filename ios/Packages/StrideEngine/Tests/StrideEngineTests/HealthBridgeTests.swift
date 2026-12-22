import Foundation
import StrideEngine
import Testing

/// The Apple Health entry points (IOS-090): a HealthKit workout crosses as JSON and comes back as the activity,
/// streams and route core:shared's AppleHealthImport stores, with the same-run rules of the Health Connect import.
/// The mapping itself is pinned by core:shared's AppleHealthImportTest on the JVM.
@Suite struct HealthBridgeTests {
    let engine = StrideEngine.shared

    /// 2026-11-01T07:00:00Z in milliseconds.
    let start: Int64 = 1_793_516_400_000

    private func workout(route: Bool = true) -> HealthWorkoutInput {
        let fixes = (0...180).map { i in
            HealthLocationInput(
                timeMs: start + Int64(i) * 10_000, latDeg: 52.5 + Double(i) * 0.000_27, lngDeg: 13.4, speedMps: 3)
        }
        return HealthWorkoutInput(
            uuid: "8C1F2A4B-0000-4000-8000-000000000001", sourceId: "com.apple.health.watch", startMs: start,
            endMs: start + 1_800_000, timeZone: "Europe/Berlin",
            distances: [
                HealthIntervalInput(startMs: start, endMs: start + 900_000, metres: 2_700),
                HealthIntervalInput(startMs: start + 900_000, endMs: start + 1_800_000, metres: 2_700),
            ],
            heartRate: [
                HealthSampleInput(timeMs: start, value: 120), HealthSampleInput(timeMs: start + 900_000, value: 150),
                HealthSampleInput(timeMs: start + 1_800_000, value: 150),
            ],
            route: route ? fixes : [])
    }

    @Test func aWorkoutComesBackAsARunWithStreamsAndARoute() throws {
        let run = try engine.healthRun(workout())
        let id = try engine.healthActivityId(uuid: "8C1F2A4B-0000-4000-8000-000000000001")
        #expect(run.activity.id == id && id < 0)
        #expect(run.activity.source == "APPLE_HEALTH" && run.activity.sport == "RUN")
        #expect(run.activity.startEpochSec == 1_793_516_400)
        #expect(run.activity.distanceM == 5_400 && run.activity.avgHr == 140 && run.activity.hasStreams)
        let streams = try #require(run.streams)
        #expect(streams.activityId == id && streams.timeSec.count == 181)
        let route = try #require(run.route)
        #expect(route.activityId == id && route.pointCount >= 2)
        #expect(route.timeSec?.first == 0 && route.timeSec?.last == 1_800)
        #expect(route.distanceM?.last == 5_400)
    }

    @Test func aWorkoutWithoutGpsHasNoRoute() throws {
        let run = try engine.healthRun(workout(route: false))
        #expect(run.route == nil)
        #expect(run.streams != nil)
    }

    @Test func garminWinsAndReplacesAHealthCopy() throws {
        let run = try engine.healthRun(workout())
        let garmin = RecordedActivity(
            id: 42, name: "Morning Run", sport: "RUN", startEpochSec: 1_793_516_430, timeZone: nil, durationSec: 1_800,
            movingTimeSec: nil, distanceM: 5_450, elevationGainM: nil, avgHr: nil, maxHr: nil, avgSpeedMps: nil,
            maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil, source: "GARMIN", hasStreams: false,
            isRaceFlagged: false)
        #expect(
            try engine.healthDecision(for: run.activity, among: [garmin])
                == HealthRunDecision(keptId: 42, replacedIds: []))
        #expect(
            try engine.healthDecision(for: run.activity, among: [run.activity])
                == HealthRunDecision(keptId: nil, replacedIds: []))
        #expect(try engine.healthRunsReplaced(by: [garmin], stored: [run.activity]) == [run.activity.id])
        #expect(try engine.healthRunsReplaced(by: [], stored: [run.activity]).isEmpty)
    }

    @Test func restingHeartRateIsEachDaysLastReading() throws {
        let days = try engine.healthRestingHr([
            HealthReadingInput(date: "2026-11-02", timeMs: start + 86_400_000, value: 51.6),
            HealthReadingInput(date: "2026-11-01", timeMs: start, value: 55),
            HealthReadingInput(date: "2026-11-02", timeMs: start + 86_000_000, value: 49),
        ])
        #expect(
            days == [
                HealthRestingHr(date: "2026-11-01", restingHr: 55), HealthRestingHr(date: "2026-11-02", restingHr: 52),
            ])
    }
}
