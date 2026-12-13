import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// Races & records' data (IOS-043): the demo season's races and personal records read from the store, resolved and
/// folded by the engine (the values Android's `RacesParityTest` holds to the Android screen), with the same wording
/// as Android's Races screen, and the user's verdicts stored so that a re-sync keeps them.
@Suite("Races loader")
struct RacesLoaderTests {
    private let engine = StrideEngine.shared

    private struct Stored {
        let results: [StoredRaceResult]
        let overrides: [RaceVerdict]
        let efforts: [StoredBestEffort]
    }

    private func stored(_ store: StrideStore) throws -> Stored {
        try store.read { db in
            Stored(
                results: try RaceResultRecord.fetchAll(db).map(StoredRaceResult.init),
                overrides: try RaceOverrideRecord.fetchAll(db).map {
                    RaceVerdict(activityId: $0.activityId, verdict: $0.verdict)
                },
                efforts: try BestEffortRecord.fetchAll(db).map(StoredBestEffort.init))
        }
    }

    @Test("The demo season's records and races are the engine's, in the engine's order")
    func demoSeasonComesFromTheEngine() throws {
        let store = try RacesFixture.store()
        let model = try RacesLoader.load(context: RacesFixture.context(store))
        let rows = try stored(store)
        let table = try engine.personalRecords(
            efforts: rows.efforts, results: rows.results, overrides: rows.overrides, asOf: "2026-12-10")
        let races = try engine.races(results: rows.results, overrides: rows.overrides)

        #expect(!model.records.isEmpty)
        #expect(!model.races.isEmpty)
        #expect(model.records.map(\.id) == table.records.map(\.distance))
        #expect(model.records.map(\.time) == table.records.map { engine.effortTime($0.best.timeSec) })
        #expect(model.records.map(\.activityId) == table.records.map(\.best.activityId))
        #expect(model.records.map(\.history.count) == table.records.map { $0.history.count - 1 })
        #expect(model.races.map(\.id) == races.map(\.activityId))
        #expect(model.races.map(\.isRace) == races.map(\.isRace))
        #expect(model.missing == RacesText.missing(table.missing))
        #expect(model.attribution == "Synthetic demo data — not from Garmin")
        for (row, race) in zip(model.races, races) {
            #expect(row.metrics.first == engine.distanceWithUnit(race.distanceM, units: .metric))
            #expect(row.metrics[1] == engine.effortTime(race.raceTimeSec))
            #expect(row.reasons.count <= RacesLoader.maxReasons)
            #expect(row.action == (race.isRace ? .reject : .confirm))
        }
    }

    @Test("Rejecting a race and confirming a near-miss persist and survive a re-sync; undo gives it back")
    func verdictsPersistAcrossAResync() throws {
        let store = try RacesFixture.store()
        let context = RacesFixture.context(store)
        let before = try RacesLoader.load(context: context)
        let race = try #require(before.races.first { $0.isRace })
        try RacesLoader.setVerdict(.rejected, activityId: race.id, context: context)
        var model = try RacesLoader.load(context: context)
        var row = try #require(model.races.first { $0.id == race.id })
        #expect(!row.isRace)
        #expect(row.action == .undo)
        #expect(row.verdict == "You marked this as not a race")

        // A sync rewrites every race result; the verdict is kept and still wins.
        try RacesFixture.recompute(store)
        model = try RacesLoader.load(context: context)
        row = try #require(model.races.first { $0.id == race.id })
        #expect(!row.isRace)
        let overrides = try store.read { db in try RaceOverrideRecord.fetchAll(db) }
        #expect(overrides.map(\.verdict) == ["rejected"])
        #expect(overrides.first?.setAt == "2026-12-10T12:00:00Z")

        try RacesLoader.setVerdict(nil, activityId: race.id, context: context)
        model = try RacesLoader.load(context: context)
        #expect(model.races.first { $0.id == race.id }?.isRace == true)
        #expect(try store.read { db in try RaceOverrideRecord.fetchCount(db) } == 0)
    }

    @Test("Confirming a scored run makes it a race with the user's verdict line")
    func confirmingANearMiss() throws {
        // The season without a recompute, and one stored near-miss: the only scored run.
        let store = try RunsFixture.store()
        let context = RacesFixture.context(store)
        let id = try RunsFixture.routedRun(in: store).id
        try store.write { db in
            let row = RaceResultRecord(
                activityId: id, date: "2026-12-06", startDate: "2026-12-06T08:00:00Z",
                startEpochSec: 1_796_544_000, name: "Tempo loop", sport: "RUN", distanceM: 5_020,
                movingTimeSec: 1_200, elapsedTimeSec: 1_210, vdot: 52.3, score: 0.35, isRace: false,
                reasons: "Near a standard distance\nFaster than usual\nMorning start\nFlat course",
                detectedAt: "2026-12-10T12:00:00Z")
            try row.save(db)
        }
        var row = try #require(try RacesLoader.load(context: context).races.first { $0.id == id })
        #expect(row.isPossible)
        #expect(row.action == .confirm)
        #expect(row.verdict == "Possibly a race · 35% confidence")
        #expect(row.reasons == ["Near a standard distance", "Faster than usual", "Morning start"])
        #expect(row.metrics == ["5.02 km", "20:10", "VDOT 52.3"])
        #expect(row.day == "Sun 6 Dec")

        try RacesLoader.setVerdict(.confirmed, activityId: id, context: context)
        row = try #require(try RacesLoader.load(context: context).races.first { $0.id == id })
        #expect(row.isRace)
        #expect(!row.isPossible)
        #expect(row.verdict == "You marked this as a race")
        #expect(row.tone == .user)
    }

    @Test("Without a database or any scored run the screen is empty")
    func emptyStates() throws {
        #expect(try RacesLoader.load(context: RacesFixture.context(nil)).isEmpty)
        let model = try RacesLoader.load(context: RacesFixture.context(try RunsFixture.store()))
        #expect(model.isEmpty)
        #expect(model.missing == RacesText.missing(["400m", "1k", "1mi", "5k", "10k", "half", "marathon"]))
        try RacesLoader.setVerdict(.confirmed, activityId: 1, context: RacesFixture.context(nil))
    }

    @Test("Wording matches Android's strings")
    func wording() {
        #expect(RacesText.distance("half") == "Half marathon")
        #expect(RacesText.distance("1mi") == "1 mile")
        #expect(RacesText.missing(["400m", "marathon"]) == "Still to run: 400 m, Marathon")
        #expect(RacesText.missing([]) == nil)
        #expect(RacesText.showPossible(1) == "Show 1 possible race")
        #expect(RacesText.showPossible(3) == "Show 3 possible races")
        #expect(RacesText.label(.confirm) == "It was a race")
        #expect(RacesText.label(.reject) == "Not a race")
        #expect(RacesText.label(.undo) == "Undo my choice")
        #expect(RacesText.day("2026-11-01", locale: RacesFixture.locale) == "Sun 1 Nov")
        #expect(RacesText.shortDate("2026-11-01", locale: RacesFixture.locale) == "1 Nov")
        #expect(RacesText.shortDate("not a day", locale: RacesFixture.locale) == "not a day")
    }
}
