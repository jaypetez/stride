import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The FIT parser (IOS-031): Garmin's FIT Swift SDK reads the messages, the engine maps them, and the result must
/// match what Android's parser (the FIT Java SDK + the same mapper) wrote to contracts/fit-golden for the same files.
@Suite("FIT parser")
struct FitParserTests {
    // MARK: Parity with Android

    @Test("Every golden case is reproduced from its fixture", arguments: FitGolden.files)
    func goldenParity(file: String) throws {
        let cases = try FitGolden.cases(file)
        #expect(!cases.isEmpty)
        for golden in cases {
            let input = try #require(golden["input"] as? [String: Any])
            let label = "\(file) / \(golden["name"] as? String ?? "?")"
            let bytes = try FitGolden.bytes(input)
            let activityId = try #require((input["activityId"] as? NSNumber)?.int64Value)
            let fallbackIsRun = try #require(input["fallbackIsRun"] as? Bool)
            switch FitParser.parse(bytes, activityId: activityId, fallbackIsRun: fallbackIsRun) {
            case .success(let activity):
                let output = try #require(golden["output"] as? [String: Any], "\(label): Android failed, iOS decoded")
                FitGolden.expectMatches(activity, output, label)
            case .failure(let error):
                #expect(FitGolden.name(error) == golden["error"] as? String, "\(label): \(error)")
            }
        }
    }

    @Test("The goldens cover every committed FIT fixture, and only the files this suite knows")
    func goldensCoverEveryFixture() throws {
        let onDisk = try FileManager.default.contentsOfDirectory(atPath: FitGolden.directory.path)
            .filter { $0.hasSuffix(".json") }
        #expect(Set(onDisk) == Set(FitGolden.files))
        var used = Set<String>()
        for file in FitGolden.files {
            for golden in try FitGolden.cases(file) {
                if let fixture = (golden["input"] as? [String: Any])?["fixture"] as? String { used.insert(fixture) }
            }
        }
        let fixtures = try FileManager.default.contentsOfDirectory(
            atPath: GarminFixtures.resources.appendingPathComponent("fit").path)
        #expect(Set(fixtures.filter { $0.hasSuffix(".fit") }) == used)
    }

    // MARK: Reading messages

    @Test("The reader copies the record, lap and session fields as the SDK decodes them")
    func readerCopiesFields() throws {
        let file = try FitReader.read(GarminFixtures.data("fit/easy-run-30min.fit")).get()
        #expect(file.records.count == 1_800)
        #expect(file.sport == 1)
        #expect(file.laps.count == 6)
        let first = try #require(file.records.first)
        #expect(first.heartRate == 140)
        #expect(first.cadence == 86)
        #expect(first.speed != nil || first.enhancedSpeed != nil)
        #expect(first.positionLat == nil && first.positionLong == nil)
        let lap = try #require(file.laps.first)
        // avg_running_cadence is a sub-field the SDK only reads on a running lap; the engine falls back to avg_cadence.
        #expect((lap.avgRunningCadence ?? lap.avgCadence) == 86)
        #expect(lap.totalAscent == 5)
        #expect(lap.startTime == first.timestamp)
    }

    @Test("Timestampless records are kept for the engine to drop; a file without a session has no sport")
    func readerKeepsFileOrder() throws {
        let unordered = try FitReader.read(GarminFixtures.data("fit/unordered-records.fit")).get()
        #expect(unordered.records.map(\.heartRate) == [100, 101, 102, 103, 104])
        #expect(unordered.records.filter { $0.timestamp == nil }.count == 2)
        let noSession = try FitReader.read(GarminFixtures.data("fit/no-session.fit")).get()
        #expect(noSession.sport == nil)
        #expect(noSession.laps.isEmpty)
    }

    @Test("GPS fixes are read in semicircles, one per record, absent in a dropout")
    func readerReadsPositions() throws {
        let file = try FitReader.read(GarminFixtures.data("fit/gps-dropouts-2min.fit")).get()
        #expect(file.records.count == 120)
        for (index, record) in file.records.enumerated() {
            let dropout = [0, 40, 41, 42, 119].contains(index)
            #expect((record.positionLat == nil) == dropout, "record \(index)")
            #expect((record.positionLong == nil) == dropout, "record \(index)")
        }
        #expect(file.records.allSatisfy { $0.heartRate == nil })
    }

    // MARK: Errors

    @Test("Empty, foreign, truncated and corrupted files are typed errors")
    func typedErrors() throws {
        let fit = try GarminFixtures.data("fit/easy-run-30min.fit")
        #expect(FitParser.parse(Data(), activityId: 1) == .failure(.empty))
        #expect(FitParser.parse(Data("not a fit file at all".utf8), activityId: 1) == .failure(.notFit))
        #expect(FitParser.parse(fit.prefix(fit.count / 2), activityId: 1) == .failure(FitReader.integrityFailed))
        var flipped = [UInt8](fit)
        flipped[flipped.count / 2] &+= 1
        #expect(FitParser.parse(Data(flipped), activityId: 1) == .failure(FitReader.integrityFailed))
        // A header that claims a FIT file but is too short to hold one.
        #expect(FitReader.read(Data([14, 0x20, 0, 0])) == .failure(.notFit))
        let noTimestamps = try GarminFixtures.data("fit/no-timestamps.fit")
        #expect(FitParser.parse(noTimestamps, activityId: 1) == .failure(.noRecords))
    }

    /// As Android's `corruptedFilesWithValidCrcNeverThrow` (AUD-028): random bytes are changed and the FIT CRC is
    /// recomputed, so the decoder itself meets the damage. Every outcome must be a typed result, never a crash.
    @Test("Corrupted files with a valid CRC never crash the decoder")
    func corruptedFilesNeverCrash() throws {
        let good = [UInt8](try GarminFixtures.data("fit/gps-dropouts-2min.fit"))
        var random = SeededRandom(seed: 42)
        var outcomes: [String: Int] = [:]
        for _ in 0..<300 {
            var bad = good
            for _ in 0...random.next(below: 8) {
                let index = FitCRC.headerSize + random.next(below: bad.count - FitCRC.headerSize - 2)
                bad[index] = UInt8(random.next(below: 256))
            }
            switch FitParser.parse(Data(FitCRC.withValidCRC(bad)), activityId: 1) {
            case .success:
                outcomes["ok", default: 0] += 1
            case .failure(let error):
                outcomes[FitGolden.name(error), default: 0] += 1
            }
        }
        #expect(outcomes.values.reduce(0, +) == 300)
        // The CRC fix-up means the decoder itself rejects some mutations, not the integrity check.
        #expect((outcomes["corrupt"] ?? 0) > 0, "\(outcomes)")
    }

    // MARK: The download archive

    @Test("A multi-file download unzips to its first FIT entry, which then parses")
    func multiFileArchive() throws {
        let archive = try GarminFixtures.data("fixtures/activity-file-multi.zip")
        let fit = try FitArchive.fitFile(from: archive).get()
        #expect(try fit == GarminFixtures.data("fit/gps-dropouts-2min.fit"))
        let activity = try FitParser.parse(fit, activityId: 3, fallbackIsRun: true).get()
        #expect(activity.streams.timeSec.count == 120)
        #expect(activity.positions?.latDeg.count == 120)
    }

    @Test("A single-file download unzips to the FIT file Android parses")
    func singleFileArchive() throws {
        let archive = try GarminFixtures.data("fixtures/activity-file.zip")
        let fit = try FitArchive.fitFile(from: archive).get()
        let activity = try FitParser.parse(fit, activityId: 7).get()
        #expect(activity.streams.timeSec.count == 1_800)
        #expect(activity.laps.count == 6)
    }
}

/// The FIT file CRC (FIT protocol, section 3.3.2), to re-seal a corrupted test file.
enum FitCRC {
    static let headerSize = 14
    private static let table: [UInt16] = [
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    ]

    static func checksum(_ bytes: ArraySlice<UInt8>) -> UInt16 {
        bytes.reduce(UInt16(0)) { crc, byte in
            let low = ((crc >> 4) & 0x0FFF) ^ table[Int(crc & 0xF)] ^ table[Int(byte & 0xF)]
            return ((low >> 4) & 0x0FFF) ^ table[Int(low & 0xF)] ^ table[Int(byte >> 4)]
        }
    }

    static func withValidCRC(_ bytes: [UInt8]) -> [UInt8] {
        var sealed = bytes
        let crc = checksum(bytes[0..<(bytes.count - 2)])
        sealed[bytes.count - 2] = UInt8(crc & 0xFF)
        sealed[bytes.count - 1] = UInt8(crc >> 8)
        return sealed
    }
}

/// A deterministic generator (SplitMix64), so the corruption run is the same on every machine.
struct SeededRandom {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next(below bound: Int) -> Int {
        state &+= 0x9E37_79B9_7F4A_7C15
        var mixed = state
        mixed = (mixed ^ (mixed >> 30)) &* 0xBF58_476D_1CE4_E5B9
        mixed = (mixed ^ (mixed >> 27)) &* 0x94D0_49BB_1331_11EB
        mixed ^= mixed >> 31
        return Int(mixed % UInt64(bound))
    }
}
