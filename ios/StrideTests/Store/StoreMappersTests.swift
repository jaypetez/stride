import Foundation
import Testing

@testable import Stride

/// The engine-to-row mapping the demo season and Garmin sync share: stream
/// channels pack byte for byte as Android's `StreamCodec`, and an activity's
/// local date follows Android's `Activity.localDate`.
@Suite("StoreMappers")
struct StoreMappersTests {
    @Test("Streams pack as little-endian float32 with NaN gaps, as on Android")
    func streamCodecMatchesAndroid() {
        let data = StreamCodec.encode([0, 1, .nan, -2.5])
        #expect([UInt8](data) == [0, 0, 0, 0, 0, 0, 128, 63, 0, 0, 192, 127, 0, 0, 32, 192])

        let decoded = StreamCodec.decode(data)
        #expect(decoded.count == 4)
        #expect(decoded[0] == 0)
        #expect(decoded[1] == 1)
        #expect(decoded[2].isNaN)
        #expect(decoded[3] == -2.5)
        // Bytes short of a whole sample are ignored.
        #expect(StreamCodec.decode(data + Data([1, 2])).count == 4)
        #expect(StreamCodec.decode(Data()).isEmpty)
    }

    @Test("An activity's local date is its start in its own zone, else the fallback zone")
    func localDateUsesActivityTimeZone() throws {
        // 23:30 UTC on 31 Oct is 00:30 on 1 Nov in Berlin (CET, UTC+1): Android's DaoTest case.
        let late: Int64 = 1_793_489_400
        let utc = try #require(TimeZone(identifier: "UTC"))
        #expect(StoreDates.localDate(startEpochSec: late, timeZone: "Europe/Berlin", fallback: utc) == "2026-11-01")
        #expect(StoreDates.localDate(startEpochSec: late, timeZone: nil, fallback: utc) == "2026-10-31")
        #expect(StoreDates.localDate(startEpochSec: late, timeZone: "Not/AZone", fallback: utc) == "2026-10-31")
        #expect(StoreDates.localDate(startEpochSec: late, timeZone: "+01:00", fallback: utc) == "2026-11-01")
        let auckland = try #require(TimeZone(identifier: "Pacific/Auckland"))
        #expect(StoreDates.localDate(startEpochSec: late, timeZone: nil, fallback: auckland) == "2026-11-01")
    }

    @Test("Zone ids parse as java.time.ZoneId.of reads them")
    func zoneParsing() {
        #expect(StoreDates.zone("Europe/London")?.identifier == "Europe/London")
        #expect(StoreDates.zone("Z")?.secondsFromGMT() == 0)
        #expect(StoreDates.zone("+09:00")?.secondsFromGMT() == 32_400)
        #expect(StoreDates.zone("-0530")?.secondsFromGMT() == -19_800)
        #expect(StoreDates.zone("+02")?.secondsFromGMT() == 7_200)
        #expect(StoreDates.zone("+9") == nil)
        #expect(StoreDates.zone("+19:00") == nil)
        #expect(StoreDates.zone("+09:60") == nil)
        #expect(StoreDates.zone("Mars/Olympus") == nil)
    }
}
