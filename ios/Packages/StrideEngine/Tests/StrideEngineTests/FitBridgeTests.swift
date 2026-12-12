import Foundation
import StrideEngine
import Testing

/// The FIT mapping entry point (IOS-031): decoded FIT messages cross as JSON and come back as laps and streams from
/// core:shared's FitActivityMapper, the mapper Android's core:garmin runs. The end-to-end parity with real files is
/// the app's FitParserTests against contracts/fit-golden.
@Suite struct FitBridgeTests {
    let engine = StrideEngine.shared

    /// 2026-11-01T07:00:00Z in FIT seconds (since 1989-12-31T00:00:00Z).
    let t0: Int64 = 1_793_516_400 - 631_065_600

    @Test func mapsRecordsLapsAndPositions() throws {
        let file = FitDecodedFile(
            records: [
                FitDecodedRecord(
                    timestamp: t0 + 1, heartRate: 151, speed: 3.0, distance: 3, enhancedAltitude: 12, cadence: 86,
                    positionLat: 1 << 30, positionLong: -(1 << 29)),
                FitDecodedRecord(timestamp: t0, heartRate: 150, enhancedSpeed: 3.2, distance: 0, altitude: 11),
                FitDecodedRecord(heartRate: 99),
            ],
            laps: [
                FitDecodedLap(
                    startTime: t0, totalElapsedTime: 2, totalDistance: 3, avgHeartRate: 150, maxHeartRate: 151,
                    avgSpeed: 3.1, totalAscent: 1, avgCadence: 86)
            ],
            sport: 1)
        let activity = try #require(try engine.fitActivity(file, activityId: 42))
        #expect(activity.startEpochSec == 1_793_516_400)
        #expect(activity.sport == 1)
        // The timestampless record is dropped and the rest sorted by time.
        #expect(activity.streams.activityId == 42)
        #expect(activity.streams.timeSec == [0, 1])
        #expect(activity.streams.heartRate == [150, 151])
        #expect(activity.streams.speedMps == [3.2, 3.0])
        #expect(activity.streams.altitudeM == [11, 12])
        // Running cadence: strides to steps per minute; a record without one is NaN.
        let cadence = try #require(activity.streams.cadenceSpm)
        #expect(cadence[0].isNaN && cadence[1] == 172)
        let positions = try #require(activity.positions)
        #expect(positions.latDeg[0].isNaN && positions.lngDeg[0].isNaN)
        #expect(positions.latDeg[1] == 90 && positions.lngDeg[1] == -45)
        let lap = try #require(activity.laps.first)
        #expect(lap.activityId == 42 && lap.index == 0 && lap.startOffsetSec == 0)
        #expect(lap.durationSec == 2 && lap.distanceM == 3)
        #expect(lap.avgHr == 150 && lap.maxHr == 151 && lap.avgSpeedMps == 3.1)
        #expect(lap.elevationGainM == 1 && lap.avgCadenceSpm == 172)
    }

    @Test func missingChannelsAreNilAndCadenceFollowsTheFallback() throws {
        let file = FitDecodedFile(records: [FitDecodedRecord(timestamp: t0, cadence: 80)])
        let asRun = try #require(try engine.fitActivity(file, activityId: 1, fallbackIsRun: true))
        #expect(asRun.streams.cadenceSpm == [160])
        #expect(asRun.sport == nil)
        #expect(asRun.streams.heartRate == nil && asRun.streams.speedMps == nil && asRun.streams.distanceM == nil)
        #expect(asRun.positions == nil)
        #expect(asRun.laps.isEmpty)
        let notRun = try #require(try engine.fitActivity(file, activityId: 1))
        #expect(notRun.streams.cadenceSpm == [80])
    }

    @Test func noTimestampedRecordIsNil() throws {
        #expect(try engine.fitActivity(FitDecodedFile(), activityId: 1) == nil)
        #expect(
            try engine.fitActivity(FitDecodedFile(records: [FitDecodedRecord(heartRate: 140)]), activityId: 1) == nil)
    }
}
