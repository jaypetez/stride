import Foundation
import StrideEngine
import Testing

/// The Garmin decoding entry points (IOS-030): Android's recorded Garmin fixtures
/// (android/core/garmin/src/test/resources/fixtures) decode through the engine to the same core:model values
/// core:garmin's tests expect on the JVM.
@Suite struct GarminBridgeTests {
    let engine = StrideEngine.shared

    static let fixtures: URL = Golden.directory
        .deletingLastPathComponent()  // contracts
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("android/core/garmin/src/test/resources/fixtures")

    private func fixture(_ name: String) throws -> String {
        try String(contentsOf: Self.fixtures.appendingPathComponent(name), encoding: .utf8)
    }

    @Test func activityPageDecodesTheFixture() throws {
        let page = try engine.garminActivityPage(fixture("activities.json"))
        #expect(page.itemCount == 6)
        #expect(page.skipped == 0)
        #expect(page.activities.count == 6)
        let race = try #require(page.activities.first { $0.isRaceFlagged })
        #expect(race.id == 900_000_001)
        #expect(race.sport == "RUN")
        #expect(race.source == "GARMIN")
        #expect(page.activities.filter(\.isRaceFlagged).count == 1)
    }

    @Test func malformedItemsAreSkippedAndTheRecordedOffsetIsKept() throws {
        let page = try engine.garminActivityPage(fixture("activities-malformed.json"))
        #expect(page.itemCount == 6)
        #expect(page.skipped == 4)
        let abroad = try #require(page.activities.first { $0.id == 910_000_001 })
        #expect(abroad.timeZone == "+09:00")
        let iso = try #require(page.activities.first { $0.id == 910_000_006 })
        #expect(iso.timeZone == "+01:00")
    }

    @Test func blankPageIsEmptyAndANonArrayThrows() throws {
        #expect(try engine.garminActivityPage("").itemCount == 0)
        #expect(throws: EngineError.self) { try engine.garminActivityPage(fixture("error-400.json")) }
    }

    @Test func detailCarriesItsIanaZone() throws {
        let activity = try #require(try engine.garminActivityDetail(fixture("activity-detail.json")))
        #expect(activity.id == 900_000_006)
        #expect(activity.timeZone == "Europe/Berlin")
        #expect(try engine.garminActivityDetail(#"{"activityId": 1}"#) == nil)
        #expect(throws: EngineError.self) { try engine.garminActivityDetail("[]") }
    }

    @Test func wellnessMergesEveryEndpoint() throws {
        let merged = try engine.garminWellness(
            GarminWellnessBodies(
                dailies: [fixture("dailies.json")], sleeps: [fixture("sleeps.json")], hrv: [fixture("hrv.json")],
                stress: [fixture("stress.json")], weights: [fixture("body-comps.json")]))
        #expect(merged.skipped.isEmpty)
        #expect(!merged.days.isEmpty)
        #expect(merged.days.map(\.date) == merged.days.map(\.date).sorted())
        #expect(merged.days.contains { $0.restingHr != nil })
        #expect(merged.days.contains { $0.weightKg != nil })
        #expect(merged.days.allSatisfy { $0.source == "GARMIN" })

        let skipped = try engine.garminWellness(GarminWellnessBodies(sleeps: ["{not json"]))
        #expect(skipped.skipped == ["sleep"])
        #expect(skipped.days.isEmpty)
    }
}
