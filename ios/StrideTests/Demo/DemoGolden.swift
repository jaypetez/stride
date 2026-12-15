import Foundation
import Testing

@testable import Stride

/// `contracts/science-golden/demo-season.json`, read from the repository (the
/// simulator runs on the Mac's file system), and the comparison rules of the
/// engine's golden tests: strings and booleans exactly, numbers within a
/// tolerance, absent == null.
enum DemoGolden {
    static let url = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Demo
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repository root
        .appending(path: "contracts/science-golden/demo-season.json")

    struct Season {
        let today: String
        let activities: [[String: Any]]
        let wellness: [[String: Any]]
    }

    static func load() throws -> Season {
        let root = try #require(
            try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        // The default-seed case: the one both apps load (the facade's nil seed).
        let first = try #require(cases.first)
        let input = try #require(first["input"] as? [String: Any])
        let output = try #require(first["output"] as? [String: Any])
        return Season(
            today: try #require(input["today"] as? String),
            activities: try #require(output["activities"] as? [[String: Any]]),
            wellness: try #require(output["wellness"] as? [[String: Any]]))
    }

    /// Mismatches between the golden's values and `actual` for every key of `actual`.
    static func diff(
        _ golden: [String: Any], _ actual: [String: Any?], _ label: String, tolerance: Double = 0
    ) -> [String] {
        actual.sorted { $0.key < $1.key }.compactMap { key, value in
            let expected = golden[key]
            return same(expected, value, tolerance: tolerance)
                ? nil : "\(label).\(key): expected \(String(describing: expected)), got \(String(describing: value))"
        }
    }

    private static func same(_ expected: Any?, _ actual: Any?, tolerance: Double) -> Bool {
        if expected == nil || expected is NSNull { return actual == nil }
        guard let actual else { return false }
        if let text = expected as? String { return (actual as? String) == text }
        guard let number = expected as? NSNumber else { return false }
        switch actual {
        case let flag as Bool:
            return number.boolValue == flag
        case let int as Int64:
            return number.int64Value == int
        case let int as Int:
            return number.intValue == int
        case let double as Double:
            let gap = abs(number.doubleValue - double)
            return gap <= tolerance * max(1, abs(double))
        default:
            return false
        }
    }
}
