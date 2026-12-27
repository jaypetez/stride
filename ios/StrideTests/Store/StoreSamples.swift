import Foundation

@testable import Stride

/// One row per table with every optional column filled, so a missing or extra
/// column in a record type shows up. The values are arbitrary stored data, not
/// computed: the engine writes the real ones.
enum StoreSamples {
    static let activity = ActivityRecord(
        id: 100, name: "Tempo Tuesday", sport: "running", startEpochSec: 1_764_662_400, localDate: "2026-12-02",
        timeZone: "Europe/London", durationSec: 2_400.5, movingTimeSec: 2_350.25, distanceM: 8_000.5,
        elevationGainM: 45.5, avgHr: 152.5, maxHr: 171.5, avgSpeedMps: 3.25, maxSpeedMps: 4.5,
        avgCadenceSpm: 172.5, calories: 610.5, source: "garmin", hasStreams: true, isRaceFlagged: true)

    static let lap = LapRecord(
        activityId: 100, lapIndex: 2, startOffsetSec: 600.5, durationSec: 300.25, distanceM: 1_000.5, avgHr: 160.5,
        maxHr: 168.5, avgSpeedMps: 3.5, elevationGainM: 4.5, avgCadenceSpm: 175.5)

    static let stream = StreamRecord(
        activityId: 100, sampleCount: 2, timeSec: Data([0, 0, 0, 0, 0, 0, 128, 63]), heartRate: Data([11, 12]),
        speedMps: Data([13, 14]), distanceM: Data([15, 16]), altitudeM: Data([17, 18]), cadenceSpm: Data([19, 20]))

    static let route = RouteRecord(
        activityId: 100, polyline: "_p~iF~ps|U_ulLnnqC_mqNvxq`@", pointCount: 3, timeSec: Data([21, 22]),
        distanceM: Data([23, 24]))

    static let wellness = DailyWellnessRecord(
        date: "2026-12-02", restingHr: 48, hrvLastNightMs: 62.5, hrvWeeklyAvgMs: 60.25, hrvStatus: "BALANCED",
        sleepSec: 27_000, sleepScore: 81, stressAvg: 24, bodyBatteryHigh: 90, bodyBatteryLow: 20, steps: 12_000,
        weightKg: 68.5, source: "garmin", healthConnectFields: "restingHr")

    static let metrics = ActivityMetricsRecord(
        activityId: 100, load: 88.5, loadMethod: "hr_trimp", ngpMps: 3.3, intensityFactor: 0.875, trimp: 91.5,
        hrZoneSeconds: "[0,600,1200,600,0]", efficiencyFactor: 1.25, decouplingPct: 3.5, vdot: 49.5,
        engineVersion: 3, anchorsHash: "abc123", easySec: 1800.5, moderateSec: 420, hardSec: 180)

    static let dailyLoad = DailyLoadRecord(
        date: "2026-12-02", load: 88.5, ctl: 50.5, atl: 60.25, tsb: 5.5, acuteLoad: 400.5, chronicLoad: 380.25,
        acwr: 1.05)

    static let syncState = SyncStateRecord(
        id: 1, backfillTargetDate: "2026-06-01", backfillCursorDate: "2026-11-01", backfillComplete: true,
        lastSuccessEpochSec: 1_764_662_400)

    static let raceResult = RaceResultRecord(
        activityId: 100, date: "2026-12-02", startDate: "2026-12-02T08:00:00Z", startEpochSec: 1_764_662_400,
        name: "Tempo Tuesday", sport: "running", distanceM: 8_000.5, movingTimeSec: 2_350.25,
        elapsedTimeSec: 2_400.5, vdot: 49.5, score: 0.25, isRace: true, reasons: "[\"title\"]",
        detectedAt: "2026-12-02T09:00:00Z")

    static let raceOverride = RaceOverrideRecord(activityId: 100, verdict: "confirm", setAt: "2026-12-03")

    static let bestEffort = BestEffortRecord(
        activityId: 100, distance: "5k", meters: 5_000, timeSec: 1_400.5, activityName: "Tempo Tuesday",
        date: "2026-12-02", startDate: "2026-12-02T08:00:00Z", startOffsetSec: 300.5)

    static let planProgress = PlanProgressRecord(
        planId: "plan-a", sessionKey: "2026-12-02#0", date: "2026-12-02", sessionIndex: 0, status: "completed",
        activityId: "100", actualDistanceM: 8_000.5, actualDurationSec: 2_400.5, actualPaceSecPerKm: 300.25,
        matchedAt: "2026-12-02T09:00:00Z", overridden: true)

    static let planProgressOverride = PlanProgressOverrideRecord(
        planId: "plan-a", sessionKey: "2026-12-02#0", action: "done", setAt: "2026-12-02T10:00:00Z")

    static let savedPlan = SavedPlanRecord(
        slot: .current, planId: "plan-a", planJson: #"{"id":"plan-a"}"#, stateJson: #"{"context":{}}"#)

    /// Every table's sample, parents before children (foreign keys).
    static let all: [any StoreRecord] =
        [
            activity, lap, stream, route, wellness, metrics, dailyLoad, syncState, raceResult, raceOverride, bestEffort,
            planProgress, planProgressOverride, savedPlan,
        ] + entered
}
