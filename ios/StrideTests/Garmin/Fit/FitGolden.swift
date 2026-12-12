import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The FIT parity goldens (contracts/fit-golden, IOS-031), written by Android's `FitGoldenTest` from the FIT Java SDK
/// and the shared mapper. Read straight from the repository (the simulator runs on the Mac's file system) and compared
/// as the engine goldens are: numbers within 1e-6 relative (1e-9 absolute near 0), a missing sample (NaN) == null.
enum FitGolden {
    static let directory: URL = GarminFixtures.resources
        .deletingLastPathComponent()  // resources
        .deletingLastPathComponent()  // test
        .deletingLastPathComponent()  // src
        .deletingLastPathComponent()  // garmin
        .deletingLastPathComponent()  // core
        .deletingLastPathComponent()  // android
        .appendingPathComponent("contracts/fit-golden")

    /// Every golden file, one per fixture (and one for the error cases).
    static let files = [
        "easy-run-30min.json",
        "errors.json",
        "gps-dropouts-2min.json",
        "gps-run-10min.json",
        "no-session.json",
        "unordered-records.json",
    ]

    static func cases(_ file: String) throws -> [[String: Any]] {
        let data = try Data(contentsOf: directory.appendingPathComponent(file))
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try #require(root["cases"] as? [[String: Any]])
    }

    /// A case's file: a fixture under android/core/garmin/src/test/resources/fit, or a text's bytes, maybe cut short.
    static func bytes(_ input: [String: Any]) throws -> Data {
        var bytes = Data((input["text"] as? String ?? "").utf8)
        if let fixture = input["fixture"] as? String {
            bytes = try GarminFixtures.data("fit/\(fixture)")
        }
        if let prefix = input["prefixBytes"] as? Int {
            bytes = bytes.prefix(prefix)
        }
        return bytes
    }

    /// The golden's name for a parse error (Android's `FitError` kinds).
    static func name(_ error: FitParseError) -> String {
        switch error {
        case .empty:
            "empty"
        case .notFit:
            "notFit"
        case .corrupt:
            "corrupt"
        case .noRecords:
            "noRecords"
        }
    }

    static func expectMatches(_ activity: FitActivity, _ output: [String: Any], _ label: String) {
        expectClose(activity.startEpochSec.map { Double($0) }, output["startEpochSec"], "\(label) startEpochSec")
        expectClose(activity.sport.map { Double($0) }, output["sport"], "\(label) sport")
        let laps = output["laps"] as? [[String: Any]] ?? []
        #expect(activity.laps.count == laps.count, "\(label) laps")
        for (lap, expected) in zip(activity.laps, laps) {
            let fields: [(String, Double?)] = [
                ("activityId", Double(lap.activityId)), ("index", Double(lap.index)),
                ("startOffsetSec", lap.startOffsetSec), ("durationSec", lap.durationSec),
                ("distanceM", lap.distanceM), ("avgHr", lap.avgHr), ("maxHr", lap.maxHr),
                ("avgSpeedMps", lap.avgSpeedMps), ("elevationGainM", lap.elevationGainM),
                ("avgCadenceSpm", lap.avgCadenceSpm),
            ]
            for (key, value) in fields {
                expectClose(value, expected[key], "\(label) lap \(lap.index) \(key)")
            }
        }
        let streams = output["streams"] as? [String: Any] ?? [:]
        let channels: [(String, [Double]?)] = [
            ("timeSec", activity.streams.timeSec), ("heartRate", activity.streams.heartRate),
            ("speedMps", activity.streams.speedMps), ("distanceM", activity.streams.distanceM),
            ("altitudeM", activity.streams.altitudeM), ("cadenceSpm", activity.streams.cadenceSpm),
        ]
        expectClose(Double(activity.streams.activityId), streams["activityId"], "\(label) activityId")
        for (key, values) in channels {
            expectSeries(values, streams[key], "\(label) \(key)")
        }
        let positions = output["positions"] as? [String: Any]
        #expect((activity.positions == nil) == (positions == nil), "\(label) positions")
        if let actual = activity.positions, let positions {
            expectSeries(actual.latDeg, positions["latDeg"], "\(label) latDeg")
            expectSeries(actual.lngDeg, positions["lngDeg"], "\(label) lngDeg")
        }
    }

    /// One channel against its golden array; records only the first mismatching sample.
    static func expectSeries(_ actual: [Double]?, _ expected: Any?, _ label: String) {
        let golden = expected as? [Any]
        #expect((actual == nil) == (golden == nil), "\(label): channel presence")
        guard let actual, let golden else { return }
        #expect(actual.count == golden.count, "\(label): sample count")
        let mismatch = (0..<min(actual.count, golden.count)).first { !matches(actual[$0], golden[$0]) }
        if let mismatch {
            Issue.record("\(label)[\(mismatch)]: \(actual[mismatch]) vs \(golden[mismatch])")
        }
    }

    static func expectClose(_ actual: Double?, _ expected: Any?, _ label: String) {
        #expect(matches(actual, expected), "\(label): \(String(describing: actual)) vs \(String(describing: expected))")
    }

    /// NaN and nil match a JSON null; numbers match within 1e-6 relative (the Java SDK reads some fields as Float).
    static func matches(_ actual: Double?, _ expected: Any?) -> Bool {
        let golden = (expected as? NSNumber)?.doubleValue
        guard let actual, !actual.isNaN else { return golden == nil }
        guard let golden else { return false }
        return abs(actual - golden) <= max(1e-9, 1e-6 * abs(golden))
    }
}
