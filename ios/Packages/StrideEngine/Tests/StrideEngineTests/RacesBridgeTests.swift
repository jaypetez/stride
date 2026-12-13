import Foundation
import StrideEngine
import Testing

/// The Races & records screen's engine calls through the facade (IOS-043): the values of core:shared's
/// `RacesViewTest`, which Android's `RacesParityTest` holds to the Android Races screen.
@Suite struct RacesBridgeTests {
    let engine = StrideEngine.shared

    private func result(_ id: Int64, date: String, isRace: Bool, elapsed: Double = 1250) -> StoredRaceResult {
        StoredRaceResult(
            activityId: id, date: date, startDate: "\(date)T08:00:00Z", startEpochSec: id * 1000, name: "Run \(id)",
            sport: "RUN", distanceM: 5000, movingTimeSec: elapsed - 10, elapsedTimeSec: elapsed, vdot: 40,
            score: isRace ? 0.8 : 0.35, isRace: isRace, reasons: "Watch marked it as a race\nNear a standard distance",
            detectedAt: "2026-11-01T00:00:00Z")
    }

    private func effort(_ id: Int64, distance: String, timeSec: Double, date: String) -> StoredBestEffort {
        StoredBestEffort(
            activityId: id, distance: distance, meters: 0, timeSec: timeSec, activityName: "Run \(id)", date: date,
            startDate: "\(date)T08:00:00Z", startOffsetSec: nil)
    }

    @Test func theUsersVerdictAlwaysWins() throws {
        let races = try engine.races(
            results: [
                result(1, date: "2026-10-01", isRace: true), result(2, date: "2026-10-08", isRace: false),
                result(3, date: "2026-10-15", isRace: true),
            ],
            overrides: [
                RaceVerdict(activityId: 2, verdict: "confirmed"), RaceVerdict(activityId: 3, verdict: "rejected"),
            ])
        #expect(races.map(\.activityId) == [3, 2, 1])
        #expect(races.map(\.isRace) == [false, true, true])
        #expect(races.map(\.verdict) == ["rejected", "confirmed", nil])
        #expect(races.map(\.decidedByUser) == [true, true, false])
        #expect(races[0].reasons == ["Watch marked it as a race", "Near a standard distance"])
        #expect(races[0].raceTimeSec == 1250)
    }

    @Test func foldsEffortsAndConfirmedRacesIntoRecords() throws {
        let table = try engine.personalRecords(
            efforts: [
                effort(1, distance: "5k", timeSec: 1300, date: "2026-10-01"),
                effort(2, distance: "5k", timeSec: 1280, date: "2026-10-20"),
                effort(2, distance: "1k", timeSec: 240, date: "2026-10-20"),
            ],
            results: [result(3, date: "2026-10-28", isRace: false)],
            overrides: [RaceVerdict(activityId: 3, verdict: "confirmed")], asOf: "2026-10-30")
        #expect(table.records.map(\.distance) == ["1k", "5k"])
        let fiveK = table.records[1]
        #expect(fiveK.best.timeSec == 1250)
        #expect(fiveK.best.isRace)
        #expect(fiveK.history.map(\.activityId) == [1, 2, 3])
        #expect(fiveK.isNew)
        #expect(fiveK.gainSec == 30)
        #expect(table.records[0].gainSec == nil)
        #expect(table.missing == ["400m", "1mi", "10k", "half", "marathon"])
    }

    @Test func formatsEffortTimes() {
        #expect(engine.effortTime(1235) == "20:35")
        #expect(engine.effortTime(5765) == "1:36:05")
    }
}
