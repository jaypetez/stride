import Foundation
import StrideEngine

/// Why a FIT file could not be decoded, as Android's `FitError` (core:garmin). Returned, never thrown.
enum FitParseError: Error, Equatable, Sendable {
    case empty
    case notFit
    /// Bad CRC, a truncated file or a decoder failure. `reason` names the failure only, never file content.
    case corrupt(reason: String)
    /// The file decoded but no record has a timestamp.
    case noRecords
}

/// Decodes a FIT file into Stride's laps and streams: ``FitReader`` reads the messages, the engine maps them.
enum FitParser {
    /// Never throws. `fallbackIsRun` is the Garmin summary's sport, used for cadence when the file has no session.
    static func parse(
        _ data: Data, activityId: Int64, fallbackIsRun: Bool = false, engine: StrideEngine = .shared
    ) -> Result<FitActivity, FitParseError> {
        switch FitReader.read(data) {
        case .failure(let error):
            return .failure(error)
        case .success(let file):
            do {
                let activity = try engine.fitActivity(file, activityId: activityId, fallbackIsRun: fallbackIsRun)
                return activity.map { .success($0) } ?? .failure(.noRecords)
            } catch {
                return .failure(.corrupt(reason: "engine: \(error)"))
            }
        }
    }
}
