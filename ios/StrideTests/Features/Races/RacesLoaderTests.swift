import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The Records page's data (IOS-043, IOS-131): the demo season's races and personal records read from the store, sorted
/// and formatted by the engine (`recordsPage`, which Android's `RacesParityTest` holds to the Android screen), with the
/// same wording as Android's Races screen, and the user's verdicts stored so that a re-sync keeps them.
@Suite("Races loader")
struct RacesLoaderTests {
    private let engine = StrideEngine.shared

    @Test("The demo season's page is the engine's: every scored run and record once, in the engine's order")
    func demoSeasonComesFromTheEngine() throws {
        let store = try RacesFixture.store()
        let model = try RacesLoader.load(context: RacesFixture.context(store))
        let (results, efforts) = try store.read { db in
            (
                try RaceResultRecord.fetchAll(db).map(StoredRaceResult.init),
                try BestEffortRecord.fetchAll(db).map(StoredBestEffort.init)
            )
        }
        let table = try engine.personalRecords(efforts: efforts, results: results, overrides: [], asOf: "2026-12-10")
        let races = try engine.races(results: results, overrides: [])

        #expect(!model.toConfirm.isEmpty && !model.history.isEmpty && model.rejected.isEmpty)
        #expect(model.history.map(\.id) == races.filter(\.isRace).map(\.activityId))
        #expect(model.toConfirm.map(\.id) == races.filter { !$0.isRace }.map(\.activityId))
        let latest = try #require(model.latest)
        #expect(Set(model.records.map(\.id) + [latest.id]) == Set(table.records.map(\.distance)))
        #expect(!model.records.contains { $0.id == latest.id })
        for shown in model.records + [latest] {
            let record = try #require(table.records.first { $0.distance == shown.id })
            #expect(shown.time == engine.effortTime(record.best.timeSec))
            #expect(shown.activityId == record.best.activityId)
            #expect(shown.isNew == record.isNew)
        }
        #expect(model.missing == RacesText.missing(table.missing))
        #expect(model.attribution == "Synthetic demo data — not from Garmin")
        let race = try #require(races.first { $0.isRace })
        let shown = try #require(model.history.first)
        #expect(shown.stats[0].value == engine.distance(race.distanceM, units: .metric))
        #expect(shown.stats[1].value == engine.effortTime(race.raceTimeSec))
        #expect(!shown.isDecided)
    }

    @Test("Rejecting a race and confirming a near-miss persist and survive a re-sync; undo gives it back")
    func verdictsPersistAcrossAResync() throws {
        let store = try RacesFixture.store()
        let context = RacesFixture.context(store)
        let race = try #require(try RacesLoader.load(context: context).history.first)
        try RacesLoader.setVerdict(.rejected, activityId: race.id, context: context)
        var model = try RacesLoader.load(context: context)
        #expect(!model.history.contains { $0.id == race.id })
        let row = try #require(model.rejected.first { $0.id == race.id })
        #expect(row.isDecided)
        #expect(row.verdict == "You marked this as not a race")

        // A sync rewrites every race result; the verdict is kept and still wins.
        try RacesFixture.recompute(store)
        model = try RacesLoader.load(context: context)
        #expect(model.rejected.map(\.id) == [race.id])
        let overrides = try store.read { db in try RaceOverrideRecord.fetchAll(db) }
        #expect(overrides.map(\.verdict) == ["rejected"])
        #expect(overrides.first?.setAt == "2026-12-10T12:00:00Z")

        try RacesLoader.setVerdict(nil, activityId: race.id, context: context)
        model = try RacesLoader.load(context: context)
        #expect(model.history.contains { $0.id == race.id } && model.rejected.isEmpty)
        #expect(try store.read { db in try RaceOverrideRecord.fetchCount(db) } == 0)
    }

    @Test("The page asks about a near-miss; confirming it makes it a race with the user's verdict line")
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
        var model = try RacesLoader.load(context: context)
        let row = try #require(model.toConfirm.first)
        #expect(row.id == id && !row.isDecided)
        #expect(row.reasons == ["Near a standard distance", "Faster than usual", "Morning start"])
        #expect(row.stats.map(\.value) == ["5.02", "20:10", "52.3"])
        #expect(row.stats.map(\.unit) == ["km", nil, nil])
        #expect(row.day == "Sun, 6 Dec 2026")
        #expect(row.spoken == "Tempo loop, Sun, 6 Dec 2026, Distance 5.02 km, Time 20:10, VDOT (fitness) 52.3")

        try RacesLoader.setVerdict(.confirmed, activityId: id, context: context)
        model = try RacesLoader.load(context: context)
        #expect(model.toConfirm.isEmpty)
        #expect(model.history.map(\.id) == [id])
        #expect(model.history.first?.verdict == "You marked this as a race")
        // Its time is a record now, of a whole race.
        #expect(model.latest?.id == "5k")
        #expect(model.latest?.how == "race time")
    }

    @Test("Without a database or any scored run the screen is empty")
    func emptyStates() throws {
        #expect(try RacesLoader.load(context: RacesFixture.context(nil)).isEmpty)
        let model = try RacesLoader.load(context: RacesFixture.context(try RunsFixture.store()))
        #expect(model.isEmpty)
        #expect(model.missing == RacesText.missing(["400m", "1k", "1mi", "5k", "10k", "half", "marathon"]))
        try RacesLoader.setVerdict(.confirmed, activityId: 1, context: RacesFixture.context(nil))
    }

    @Test("In the next year the season's records show their year")
    func otherYear() throws {
        let store = try RacesFixture.store()
        var context = RacesFixture.context(store)
        let now = try RacesLoader.load(context: context)
        #expect((now.records.map(\.date) + [now.latest?.date ?? ""]).allSatisfy { !$0.contains("2026") })
        let later = try #require(ISO8601DateFormatter().date(from: "2027-01-15T12:00:00Z"))
        context.clock = StrideClock.pinned(at: later, zone: .gmt)
        let next = try RacesLoader.load(context: context)
        let latest = try #require(next.latest)
        #expect(!next.records.isEmpty && (next.records + [latest]).allSatisfy { $0.date.hasSuffix(" 2026") })
        #expect(latest.source.contains(latest.date))
    }

    @Test("Wording matches Android's strings")
    func wording() {
        #expect(RacesText.distance("half") == "Half marathon")
        #expect(RacesText.distance("1mi") == "1 mile")
        #expect(RacesText.missing(["400m", "marathon"]) == "Still to run: 400 m, Marathon")
        #expect(RacesText.missing([]) == nil)
        #expect(RacesText.toCheck(1) == "1 run to check")
        #expect(RacesText.toCheck(3) == "3 runs to check")
        #expect(RacesText.showRejected(1) == "Show 1 run you marked as not a race")
        #expect(RacesText.showRejected(3) == "Show 3 runs you marked as not a race")
        #expect(RacesText.day("2026-11-01", locale: RacesFixture.locale) == "Sun, 1 Nov 2026")
        #expect(RacesText.shortDate("2026-11-01", locale: RacesFixture.locale) == "1 Nov")
        #expect(RacesText.shortDate("not a day", locale: RacesFixture.locale) == "not a day")
    }
}
