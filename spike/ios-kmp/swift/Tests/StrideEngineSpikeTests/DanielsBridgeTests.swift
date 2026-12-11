// THROWAWAY spike (ADR 0012): Swift on the iOS simulator calls the Kotlin `danielsPaces(50.0)` and
// checks it against contracts/science-golden/daniels-paces.json ("vdot 50") and Table 5.2.
import Foundation
import StrideEngineSpike
import StrideEngineSpikeKit
import XCTest

final class DanielsBridgeTests: XCTestCase {
    private func golden() throws -> [String: Any] {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "daniels-paces", withExtension: "json"))
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try XCTUnwrap(root["cases"] as? [[String: Any]])
        let hit = try XCTUnwrap(cases.first { ($0["fn"] as? String) == "danielsPaces" && ($0["name"] as? String) == "vdot 50" })
        return try XCTUnwrap(hit["output"] as? [String: Any])
    }

    private func near(_ expected: Double, _ actual: Double, _ what: String) {
        let tol = max(1e-9, 1e-6 * abs(expected))
        XCTAssertLessThanOrEqual(abs(expected - actual), tol, "\(what): expected \(expected), got \(actual)")
        print("[spike] \(what) golden=\(expected) kotlin=\(actual) |diff|=\(abs(expected - actual))")
    }

    private func pace(_ out: [String: Any], _ path: String...) -> [String: Double] {
        var node: Any = out
        for key in path { node = (node as! [String: Any])[key]! }
        return (node as! [String: Any]).mapValues { ($0 as! NSNumber).doubleValue }
    }

    /// Option A, raw Objective-C-header interop: the top-level Kotlin function as Swift sees it.
    func testRawInteropMatchesGolden() throws {
        let out = try golden()
        let p = DanielsKt.danielsPaces(vdot: 50.0)
        XCTAssertEqual(p.vdot, 50.0)
        XCTAssertFalse(p.outOfTable)
        near(pace(out, "easy", "fast")["secPerKm"]!, p.easy.fast.secPerKm, "raw E fast s/km")
        near(pace(out, "easy", "slow")["secPerKm"]!, p.easy.slow.secPerKm, "raw E slow s/km")
        near(pace(out, "marathon")["secPerKm"]!, p.marathon.secPerKm, "raw M s/km")
        near(pace(out, "threshold")["secPerKm"]!, p.threshold.secPerKm, "raw T s/km")
        near(pace(out, "interval")["secPerKm"]!, p.interval.secPerKm, "raw I s/km")
        near(pace(out, "interval")["secPer400"]!, p.interval.secPer400, "raw I s/400")
        near(pace(out, "repetition")["secPerKm"]!, p.repetition.secPerKm, "raw R s/km")
        // Table 5.2, VDOT 50: T 1:42 / 4:15 / 6:51, I 1:34 / 3:55 / 4:41, R 44 / 66 / 88.
        XCTAssertEqual(p.splits.threshold.m400, 102)
        XCTAssertEqual(p.splits.threshold.m1000, 255)
        XCTAssertEqual(p.splits.threshold.mile, 411)
        XCTAssertEqual(p.splits.interval.m400, 94)
        // Nullable Kotlin Int arrives boxed as KotlinInt?: the ergonomic cost of raw interop.
        XCTAssertEqual(p.splits.interval.m1000?.int32Value, 235)
        XCTAssertEqual(p.splits.interval.m1200?.int32Value, 281)
        XCTAssertNil(p.splits.interval.mile)
        XCTAssertEqual(p.splits.repetition.m200, 44)
        XCTAssertEqual(p.splits.repetition.m300, 66)
        XCTAssertEqual(p.splits.repetition.m400?.int32Value, 88)
        XCTAssertNil(p.splits.repetition.m600)
    }

    /// Option A with the Swift-friendly facade (the shape ADR 0012 chooses): plain Swift types only.
    func testFacadeMatchesGolden() throws {
        let out = try golden()
        let r = try Engine.paces(vdot: 50.0)
        XCTAssertEqual(r.vdot, 50.0)
        let byZone = Dictionary(uniqueKeysWithValues: r.paces.map { ($0.zone, $0) })
        near(pace(out, "easy", "fast")["secPerKm"]!, byZone["E-fast"]!.secPerKm, "facade E fast s/km")
        near(pace(out, "marathon")["secPerMile"]!, byZone["M"]!.secPerMile, "facade M s/mile")
        near(pace(out, "threshold")["secPer400"]!, byZone["T"]!.secPer400, "facade T s/400")
        near(pace(out, "interval")["secPer400"]!, byZone["I"]!.secPer400, "facade I s/400")
        near(pace(out, "repetition")["secPerKm"]!, byZone["R"]!.secPerKm, "facade R s/km")
        let splits = Dictionary(uniqueKeysWithValues: r.splits.map { ("\($0.zone) \($0.distance)", $0.seconds) })
        XCTAssertEqual(splits["T 400m"], 102)
        XCTAssertEqual(splits["T 1000m"], 255)
        XCTAssertEqual(splits["I 1200m"], 281)
        XCTAssertEqual(splits["R 400m"], 88)
        XCTAssertNil(splits["I mile"], "blank book splits are omitted, not null")
    }

    /// Kotlin `require` failures become a Swift `throws` through the facade's @Throws, not a crash.
    func testFacadeThrowsOnNaN() {
        XCTAssertThrowsError(try Engine.paces(vdot: .nan))
    }

    func testCallCost() throws {
        let start = Date()
        for v in stride(from: 30.0, through: 85.0, by: 0.05) { _ = try Engine.paces(vdot: v) }
        print("[spike] 1101 facade calls took \(Int(Date().timeIntervalSince(start) * 1000)) ms")
    }
}
