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

    /// An L-shaped run, a record a second 2.8 m apart (300 semicircles), north then east, with one dropout.
    private func lShapedRun(gap: Int) -> FitDecodedFile {
        let records = (0..<40).map { index -> FitDecodedRecord in
            let north = Int32(min(index, 20) * 300)
            let east = Int32(max(index - 20, 0) * 300)
            let fix = index != gap
            return FitDecodedRecord(
                timestamp: t0 + Int64(index), speed: 2.8, distance: Double(index) * 2.8,
                positionLat: fix ? 614_400_000 + north : nil, positionLong: fix ? -1_400_000 + east : nil)
        }
        return FitDecodedFile(records: records, sport: 1)
    }

    @Test func gpsFixesBecomeTheRouteToStore() throws {
        let activity = try #require(try engine.fitActivity(lShapedRun(gap: 0), activityId: 42))
        let route = try #require(activity.route)
        #expect(route.activityId == 42)
        let points = try engine.decodeRoute(route.polyline)
        #expect(points.count == route.pointCount)
        // The corner survives simplification; the dropout at the start does not become a point.
        #expect(route.pointCount == 3)
        #expect(route.timeSec == [1, 20, 39])
        let distances = try #require(route.distanceM)
        #expect(distances.count == 3)
        #expect(abs(distances[1] - 56) < 1e-9)
    }

    @Test func noUsableGpsMeansNoRoute() throws {
        let indoor = FitDecodedFile(records: [FitDecodedRecord(timestamp: t0), FitDecodedRecord(timestamp: t0 + 1)])
        #expect(try engine.fitActivity(indoor, activityId: 1)?.route == nil)
        let oneFix = FitDecodedFile(records: [FitDecodedRecord(timestamp: t0, positionLat: 1 << 29, positionLong: 0)])
        let activity = try #require(try engine.fitActivity(oneFix, activityId: 1))
        #expect(activity.positions != nil)
        #expect(activity.route == nil)
    }

    @Test func noTimestampedRecordIsNil() throws {
        #expect(try engine.fitActivity(FitDecodedFile(), activityId: 1) == nil)
        #expect(
            try engine.fitActivity(FitDecodedFile(records: [FitDecodedRecord(heartRate: 140)]), activityId: 1) == nil)
    }

    // MARK: - FIT import (IOS-034)

    private func importedRun(distance: Double = 2_000) throws -> FitImportedRun {
        let records = (0...100).map { index in
            FitDecodedRecord(
                timestamp: t0 + Int64(index), heartRate: 150, enhancedSpeed: 3,
                distance: distance * Double(index) / 100, cadence: 85)
        }
        return try #require(try engine.fitImport(FitDecodedFile(records: records, sport: 1)))
    }

    private func garminRun(id: Int64, start: Int64, distance: Double) -> RecordedActivity {
        RecordedActivity(
            id: id, name: "Morning run", sport: "RUN", startEpochSec: start, timeZone: "Europe/Berlin",
            durationSec: 600, movingTimeSec: 600, distanceM: distance, elevationGainM: nil, avgHr: nil, maxHr: nil,
            avgSpeedMps: nil, maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil, source: "GARMIN", hasStreams: false,
            isRaceFlagged: false)
    }

    @Test func anImportedFileIsARunUnderAnIdFromItsStart() throws {
        let run = try importedRun()
        #expect(run.activity.id == -1_793_516_400)
        #expect(run.activity.startEpochSec == 1_793_516_400)
        #expect(run.activity.source == "FIT_IMPORT" && run.activity.sport == "RUN")
        #expect(run.activity.name == "Imported run")
        #expect(run.activity.durationSec == 100 && run.activity.distanceM == 2_000)
        #expect(run.activity.maxHr == 150 && run.activity.avgCadenceSpm == 170)
        #expect(run.fit.streams.activityId == run.activity.id)
        #expect(try engine.fitImport(FitDecodedFile(records: [FitDecodedRecord(heartRate: 1)])) == nil)
    }

    @Test func dedupeFindsTheSameRunAndSyncedCopiesReplaceImports() throws {
        let run = try importedRun().activity
        let start = run.startEpochSec
        #expect(try engine.fitImportDuplicate(of: run, among: []) == nil)
        #expect(try engine.fitImportDuplicate(of: run, among: [run]) == run.id)
        let garmin = garminRun(id: 77, start: start + 60, distance: 2_050)
        #expect(try engine.fitImportDuplicate(of: run, among: [garmin]) == 77)
        let later = garminRun(id: 78, start: start + 600, distance: 2_000)
        #expect(try engine.fitImportDuplicate(of: run, among: [later]) == nil)
        let stored = [run, garminRun(id: 5, start: start, distance: 2_000)]
        #expect(try engine.fitImportsReplaced(by: [garmin], stored: stored) == [run.id])
        #expect(try engine.fitImportsReplaced(by: [], stored: [run]).isEmpty)
    }
}
