// THROWAWAY spike (ADR 0012), option B: the raw Kotlin API through Swift export, no facade.
import Foundation
import StrideEngineSwift
import SwiftExportKit
import XCTest

final class SwiftExportTests: XCTestCase {
    private func golden() throws -> [String: Any] {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "daniels-paces", withExtension: "json"))
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try XCTUnwrap(root["cases"] as? [[String: Any]])
        let hit = try XCTUnwrap(cases.first { ($0["fn"] as? String) == "danielsPaces" && ($0["name"] as? String) == "vdot 50" })
        return try XCTUnwrap(hit["output"] as? [String: Any])
    }

    private func secPerKm(_ out: [String: Any], _ path: String...) -> Double {
        var node: Any = out
        for key in path { node = (node as! [String: Any])[key]! }
        return ((node as! [String: Any])["secPerKm"] as! NSNumber).doubleValue
    }

    private func near(_ expected: Double, _ actual: Double, _ what: String) {
        XCTAssertLessThanOrEqual(abs(expected - actual), max(1e-9, 1e-6 * abs(expected)), what)
        print("[spike-swift-export] \(what) golden=\(expected) kotlin=\(actual) |diff|=\(abs(expected - actual))")
    }

    func testSwiftExportMatchesGolden() throws {
        let out = try golden()
        // Top-level Kotlin function, called as a Swift global function.
        let p = danielsPaces(vdot: 50.0)
        XCTAssertEqual(p.vdot, 50.0)
        near(secPerKm(out, "easy", "fast"), p.easy.fast.secPerKm, "E fast s/km")
        near(secPerKm(out, "marathon"), p.marathon.secPerKm, "M s/km")
        near(secPerKm(out, "threshold"), p.threshold.secPerKm, "T s/km")
        near(secPerKm(out, "interval"), p.interval.secPerKm, "I s/km")
        near(secPerKm(out, "repetition"), p.repetition.secPerKm, "R s/km")
        XCTAssertEqual(SwiftExportKit.thresholdSecPerKm(vdot: 50.0), p.threshold.secPerKm)
        // Table 5.2, VDOT 50. Nullable Kotlin Int arrives as a plain Swift optional.
        XCTAssertEqual(p.splits.threshold.m400, 102)
        XCTAssertEqual(p.splits.threshold.mile, 411)
        XCTAssertEqual(p.splits.interval.m1000, 235)
        XCTAssertEqual(p.splits.interval.m1200, 281)
        XCTAssertNil(p.splits.interval.mile)
        XCTAssertEqual(p.splits.repetition.m400, 88)
        XCTAssertNil(p.splits.repetition.m600)
    }
}
