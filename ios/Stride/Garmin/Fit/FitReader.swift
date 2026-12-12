import FITSwiftSDK
import Foundation
import StrideEngine

/// Reads the record, lap and session messages of a FIT file with Garmin's FIT Swift SDK, as Android's `FitParser`
/// does with the FIT Java SDK (IOS-031).
///
/// Platform I/O only: every field is copied as the SDK decodes it (already scaled to metres, m/s and bpm). Which
/// field wins, the unit conversions and the rules for missing data are the engine's
/// (``StrideEngine/fitActivity(_:activityId:fallbackIsRun:)``, the mapper Android runs too).
enum FitReader {
    static let integrityFailed = FitParseError.corrupt(reason: "integrity check failed (truncated or bad CRC)")

    /// The messages of `data`, or why it is not a readable FIT file. Never throws.
    static func read(_ data: Data) -> Result<FitDecodedFile, FitParseError> {
        if data.isEmpty { return .failure(.empty) }
        do {
            // A fresh decoder per pass, as Android: the integrity checks leave a stream mid-file.
            guard try FITSwiftSDK.Decoder(stream: FITSwiftSDK.InputStream(data: data)).isFIT() else {
                return .failure(.notFit)
            }
            guard try FITSwiftSDK.Decoder(stream: FITSwiftSDK.InputStream(data: data)).checkIntegrity() else {
                return .failure(integrityFailed)
            }
            let decoder = FITSwiftSDK.Decoder(stream: FITSwiftSDK.InputStream(data: data))
            let listener = FitListener()
            decoder.addMesgListener(listener)
            try decoder.read()
            let messages = listener.fitMessages
            return .success(
                FitDecodedFile(
                    records: messages.recordMesgs.map(record),
                    laps: messages.lapMesgs.map(lap),
                    sport: messages.sessionMesgs.first?.getSport().map { Int($0.rawValue) }))
        } catch {
            return .failure(.corrupt(reason: String(describing: type(of: error))))
        }
    }

    static func record(_ mesg: RecordMesg) -> FitDecodedRecord {
        FitDecodedRecord(
            timestamp: mesg.getTimestamp().map { Int64($0.timestamp) },
            heartRate: mesg.getHeartRate().map { Double($0) },
            speed: mesg.getSpeed(),
            enhancedSpeed: mesg.getEnhancedSpeed(),
            distance: mesg.getDistance(),
            altitude: mesg.getAltitude(),
            enhancedAltitude: mesg.getEnhancedAltitude(),
            cadence: mesg.getCadence().map { Double($0) },
            fractionalCadence: mesg.getFractionalCadence(),
            positionLat: mesg.getPositionLat(),
            positionLong: mesg.getPositionLong())
    }

    static func lap(_ mesg: LapMesg) -> FitDecodedLap {
        FitDecodedLap(
            startTime: mesg.getStartTime().map { Int64($0.timestamp) },
            totalTimerTime: mesg.getTotalTimerTime(),
            totalElapsedTime: mesg.getTotalElapsedTime(),
            totalDistance: mesg.getTotalDistance(),
            avgHeartRate: mesg.getAvgHeartRate().map { Double($0) },
            maxHeartRate: mesg.getMaxHeartRate().map { Double($0) },
            avgSpeed: mesg.getAvgSpeed(),
            enhancedAvgSpeed: mesg.getEnhancedAvgSpeed(),
            totalAscent: mesg.getTotalAscent().map { Double($0) },
            // A sub-field of avg_cadence, readable only on a running lap.
            avgRunningCadence: (try? mesg.getAvgRunningCadence()).map { Double($0) },
            avgCadence: mesg.getAvgCadence().map { Double($0) })
    }
}
