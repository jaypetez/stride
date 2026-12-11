import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The Garmin client's wellness, FIT download, secret handling and date windows (IOS-030), against Android's
/// recorded fixtures through a `URLProtocol` stub: no test touches the network.
@Suite("Garmin client data")
struct GarminDataTests {
    let bed: GarminTestbed
    var server: GarminStubServer { bed.server }
    var secrets: InMemorySecretStore { bed.secrets }
    var sleeps: GarminTestbed.Sleeps { bed.sleeps }

    init() throws {
        bed = try GarminTestbed()
    }

    private func client(_ tune: (inout GarminConfig) -> Void = { _ in }) -> URLSessionGarminClient {
        bed.client(tune)
    }

    private func day(_ text: String) throws -> GarminDay {
        try #require(GarminDay(text))
    }

    // MARK: Wellness

    @Test("Wellness merges the health endpoints per day")
    func wellnessMerges() async throws {
        server.route(GarminPath.dailies, .ok(try GarminFixtures.text("dailies.json")))
        server.route(GarminPath.sleep, .ok(try GarminFixtures.text("sleeps.json")))
        server.route(GarminPath.hrv, .ok(try GarminFixtures.text("hrv.json")))
        server.route(GarminPath.stress, .ok(try GarminFixtures.text("stress.json")))
        server.route(GarminPath.weight, .ok(try GarminFixtures.text("body-comps.json")))
        let days = try await client().wellness(from: day("2026-10-30"), to: day("2026-11-04"))
        let first = try #require(days.first { $0.date == "2026-10-30" })
        #expect(first.restingHr == 48)
        #expect(first.hrvLastNightMs == 61)
        #expect(first.hrvStatus == "BALANCED")
        #expect(first.sleepSec == 25_200)
        #expect(first.sleepScore == 72)
        #expect(first.stressAvg == 27)
        #expect(first.source == "GARMIN")
        let weighed = try #require(days.first { $0.date == "2026-11-04" })
        #expect(abs((weighed.weightKg ?? 0) - 70.2) < 1e-9)
        #expect(days.map(\.date) == days.map(\.date).sorted())

        let hrv = try #require(server.requests(containing: GarminPath.hrv).first)
        #expect(hrv.url?.path.hasSuffix("\(GarminPath.hrv)/2026-10-30/2026-11-04") == true)
        let weight = try #require(server.requests(containing: GarminPath.weight).first)
        #expect(GarminTestbed.query(weight, "includeAll") == "false")
        let dailies = try #require(server.requests(containing: GarminPath.dailies).first)
        #expect(GarminTestbed.query(dailies, "startDate") == "2026-10-30")
    }

    @Test("Failing optional wellness endpoints are skipped, not fatal")
    func optionalWellnessFailures() async throws {
        server.route(
            GarminPath.dailies, .ok(#"{"data":[{"calendarDate":"2026-11-04","heartRate":{"restingValue":48}}]}"#))
        server.route(GarminPath.sleep, .ok("[]"))
        server.route(GarminPath.hrv, .ok(#"{"hrvSummaries":"not-a-list"}"#))
        server.route(GarminPath.stress, .code(500))
        server.route(GarminPath.weight, .code(404))
        let days = try await client().wellness(from: day("2026-11-01"), to: day("2026-11-05"))
        #expect(days.first { $0.date == "2026-11-04" }?.restingHr == 48)
    }

    @Test("A rate limit on wellness still stops the sync")
    func wellnessRateLimitStops() async throws {
        server.route(GarminPath.dailies, .code(429))
        await #expect(throws: GarminError.rateLimited(retryAfterSec: nil)) {
            try await client().wellness(from: day("2026-11-01"), to: day("2026-11-05"))
        }
    }

    @Test("No content from HRV is empty, not an error")
    func hrvNoContent() async throws {
        server.route(GarminPath.dailies, .ok(#"{"data":[]}"#))
        server.route(GarminPath.sleep, .ok("[]"))
        server.route(GarminPath.hrv, StubResponse(status: 204, body: Data()))
        server.route(GarminPath.stress, .ok("[]"))
        server.route(GarminPath.weight, .ok("{}"))
        #expect(try await client().wellness(from: day("2026-11-01"), to: day("2026-11-04")).isEmpty)
    }

    // MARK: FIT files

    @Test("The FIT download is unzipped")
    func fitDownloadIsUnzipped() async throws {
        let fit = try GarminFixtures.data("fit/easy-run-30min.fit")
        server.route(GarminPath.fit, .ok(try GarminFixtures.data("fixtures/activity-file.zip")))
        let downloaded = try await client().fitFile(activityID: 900_000_006)
        #expect(downloaded == fit)
        let request = try #require(server.requests(containing: GarminPath.fit).last)
        #expect(request.value(forHTTPHeaderField: "Accept") == "application/x-zip-compressed")
        #expect(request.url?.path.hasSuffix("\(GarminPath.fit)/900000006") == true)
    }

    @Test("A bare FIT file passes through; corrupt, empty and oversized archives are parse errors")
    func fitArchiveEdges() throws {
        let fit = try GarminFixtures.data("fit/gps-run-10min.fit")
        #expect(try FitArchive.fitFile(from: fit).get() == fit)
        #expect(FitArchive.fitFile(from: fit, maxBytes: 1_024) == .failure(FitArchive.tooLarge))

        let zipped = try GarminFixtures.data("fixtures/activity-file.zip")
        #expect(FitArchive.fitFile(from: zipped, maxBytes: 1_024) == .failure(FitArchive.tooLarge))
        #expect(FitArchive.fitFile(from: zipped.prefix(zipped.count / 2)) == .failure(FitArchive.corrupt))
        #expect(FitArchive.fitFile(from: Data([0x50, 0x4B, 3, 4])) == .failure(FitArchive.corrupt))
        var flipped = [UInt8](zipped)
        for index in 200..<260 {
            flipped[index] ^= 0x5A
        }
        #expect(FitArchive.fitFile(from: Data(flipped)) == .failure(FitArchive.corrupt))
        // An empty archive: only the end-of-central-directory record.
        let empty = Data([0x50, 0x4B, 5, 6] + [UInt8](repeating: 0, count: 18))
        #expect(FitArchive.fitFile(from: empty) == .failure(FitArchive.noFitEntry))
    }

    @Test("CRC-32 matches the standard check value")
    func crc32() {
        #expect(CRC32.checksum(Array("123456789".utf8)) == 0xCBF4_3926)
    }

    // MARK: Secrets

    @Test("The key and token never appear in errors or descriptions")
    func secretsNeverLeak() async throws {
        let garmin = client()
        let token = try await garmin.exchangeToken(apiKey: nil)
        let raw = token.value.reveal()
        var texts = [String(describing: token), "\(token)", String(reflecting: token)]
        server.route(GarminPath.activities, .code(401))
        server.route(GarminPath.detail, .ok("{broken"))
        for call in 0..<2 {
            do {
                if call == 0 {
                    _ = try await garmin.activities(from: day("2026-11-01"), to: day("2026-11-02"))
                } else {
                    _ = try await garmin.activityDetail(id: 1)
                }
            } catch {
                texts += [String(describing: error), "\(error)", error.localizedDescription]
            }
        }
        for text in texts {
            #expect(!text.contains(GarminTestbed.apiKey))
            #expect(!text.contains(raw))
        }
    }

    // MARK: Date windows

    @Test("Ranges split into windows of at most maxDays, newest first")
    func dateWindows() throws {
        let windows = GarminDateWindow.split(from: try day("2026-10-01"), to: try day("2026-11-04"), maxDays: 28)
        #expect(windows.map { "\($0.start)..\($0.end)" } == ["2026-10-08..2026-11-04", "2026-10-01..2026-10-07"])
        #expect(GarminDateWindow.split(from: try day("2026-11-04"), to: try day("2026-11-01"), maxDays: 28).isEmpty)
        #expect(GarminDay("2026-02-30") == nil)
        #expect(GarminDay("04/11/2026") == nil)
    }
}
