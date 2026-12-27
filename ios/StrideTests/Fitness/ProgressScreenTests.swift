import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The redesigned hub and metric pages (#1244): the iOS database path gives the lines, hero days, trends and charts
/// core:shared pins for the demo season (progress-screen.json, the ones Android draws), a kept check-in answer holds
/// them for as long as the engine says, and picking a day moves the numbers and nothing else.
@MainActor
@Suite("Progress screen")
struct ProgressScreenTests {
    private let engine = StrideEngine.shared

    private static func answer(_ symptom: CheckInSymptom, on day: String = FitnessFixture.today) throws -> String {
        try #require(try StrideEngine.shared.checkInAnswered(nil, symptom: symptom, today: day))
    }

    private static func model(_ checkIn: String?) throws -> ProgressModel {
        let model = ProgressModel(source: try FitnessFixture.syncedSource(checkIn: { _ in checkIn }))
        model.loadNow()
        return model
    }

    private static func goldenCases() throws -> [[String: Any]] {
        let url = FitnessGolden.url.deletingLastPathComponent().appendingPathComponent("progress-screen.json")
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        return try #require(root["cases"] as? [[String: Any]])
    }

    // MARK: - The same numbers as Android

    @Test("The hub and every page, trends shown or left out included, are the ones progress-screen.json pins")
    func screensMatchTheGolden() throws {
        let cases = try Self.goldenCases()
        #expect(cases.count == 7)
        for golden in cases {
            let input = try #require(golden["input"] as? [String: Any])
            let symptom = (input["symptom"] as? String).flatMap(CheckInSymptom.init(rawValue:))
            let model = try Self.model(try symptom.map { try Self.answer($0) })
            let output = golden["output"] ?? NSNull()
            let actual: Any
            if golden["fn"] as? String == "progressHub" {
                actual = try MetricTilesGolden.tree(try #require(model.hub))
            } else {
                let range = try #require((input["range"] as? String).flatMap(MetricRange.init(rawValue:)))
                let imperial = input["imperial"] as? Bool == true
                actual = try Self.pages(model, range: range, imperial: imperial, checkIn: symptom)
            }
            let mismatches = SyncGolden.diff(output, actual)
            #expect(mismatches.isEmpty, "\(golden["name"] ?? ""): \(mismatches.prefix(20).joined(separator: "\n"))")
        }
    }

    private static func pages(
        _ metric: ProgressModel, range: MetricRange, imperial: Bool, checkIn: CheckInSymptom?
    ) throws -> [[String: Any]] {
        var model = metric
        if imperial {
            let kept = try checkIn.map { try answer($0) }
            model = ProgressModel(source: try FitnessFixture.syncedSource(imperial: true, checkIn: { _ in kept }))
            model.loadNow()
        }
        return try MetricId.allCases.map { id in
            model.select(range, for: id)
            let page = try #require(model.page(id)).page
            var tree = try #require(try MetricTilesGolden.tree(page) as? [String: Any])
            tree["detail"] = nil
            tree["id"] = id.rawValue
            return tree
        }
    }

    // MARK: - While a check-in holds training

    @Test("A stop takes the training paces and the race times, and leaves what was measured")
    func aStopHidesPacesAndRaceTimes() throws {
        let plain = try Self.model(nil)
        for kept in [try Self.answer(.cardiac), "not an answer", ""] {
            let model = try Self.model(kept)
            #expect(model.isStopped && model.isResting && model.season == plain.season)
            for id in [MetricId.trainingPaces, .racePrediction] {
                let text = model.formatter.tileText(try #require(model.tile(id)))
                #expect(text.value == nil && text.empty == engine.trainingPaused && text.isStopped)
                #expect(text.spoken == "\(text.name), \(engine.trainingPaused)")
                let page = try #require(model.page(id))
                #expect(page.isStopped && page.page.chart == nil && page.headline.empty == engine.trainingPaused)
                #expect(page.cards?.zones?.pace.isEmpty ?? true)
            }
            for id in MetricId.allCases where id != .trainingPaces && id != .racePrediction {
                #expect(model.tile(id) == plain.tile(id), "\(id)")
                let page = try #require(model.page(id))
                #expect(page.detail == plain.page(id)?.detail && !page.isStopped && page.page.explanation == nil)
                #expect(page.cards?.vdot?.predictions.isEmpty ?? true)
            }
        }
        #expect(!plain.isStopped && !plain.isResting && plain.page(.form)?.page.explanation != nil)
    }

    @Test(
        "The hold is the engine's on every day after, and a restart does not end it",
        arguments: [CheckInSymptom.aboveNeck, .systemic, .cardiac])
    func theHoldIsTheEngines(_ symptom: CheckInSymptom) throws {
        let kept = try Self.answer(symptom, on: "2026-12-10")
        // Every load reads the whole season, so not each day of the two weeks.
        for offset in [0, 1, 2, 3, 7, 14] {
            let instant = Date(timeIntervalSince1970: 1_796_904_000 + Double(offset) * 86_400)
            let clock = StrideClock.pinned(at: instant, zone: .gmt)
            let state = engine.checkInState(kept, today: clock.today)
            // A model of its own each day, as after a restart.
            let model = ProgressModel(source: try FitnessFixture.syncedSource(checkIn: { _ in kept }, clock: clock))
            model.loadNow()
            #expect(model.phase == .ready)
            #expect(model.isStopped == state.stopped, "\(clock.today)")
            #expect(model.isResting == (state.phase == .stopped || state.phase == .rest), "\(clock.today)")
            #expect(symptom != .cardiac || model.isStopped)
        }
    }

    @Test("A cardiac or unreadable answer cannot be deleted; clearance or a new answer ends the stop")
    func onlyTheRunnersWordEndsAStop() async throws {
        let store = CheckInStore()
        let clock = FitnessFixture.clock
        let model = ProgressModel(source: try FitnessFixture.syncedSource(checkIn: { store.text($0) }))
        await model.load()
        #expect(!model.isStopped && model.tile(.trainingPaces)?.value != nil)

        try store.answer(.cardiac, .real, clock: clock)
        // The answer is newer than what is loaded: coming back to a page loads again.
        await model.loadIfOld()
        #expect(model.isStopped && model.tile(.trainingPaces)?.value == nil)

        try store.delete(.real, clock: clock)
        await model.loadIfOld()
        #expect(model.isStopped)

        try store.clinicianCleared(.real, clock: clock)
        await model.loadIfOld()
        #expect(!model.isStopped && model.tile(.trainingPaces)?.value != nil)
        #expect(!engine.checkInState("not an answer", today: clock.today).canDelete)
    }

    @Test("What was loaded before a new answer leaves the screen while the new state loads")
    func aNewAnswerHidesWhatWasLoaded() async throws {
        let store = CheckInStore()
        let model = ProgressModel(source: try FitnessFixture.syncedSource(checkIn: { store.text($0) }))
        await model.load()
        try store.answer(.cardiac, .real, clock: FitnessFixture.clock)
        let loading = Task { await model.load() }
        while model.phase == .ready && !model.isStopped { await Task.yield() }
        #expect(model.tile(.trainingPaces)?.value == nil, "no pace of before the answer")
        await loading.value
        #expect(model.phase == .ready && model.isStopped)
    }

    // MARK: - Picking a day

    @Test("Picking a day on the hero moves all three numbers to it, and only their words")
    func pickingADayMovesTheHerosNumbers() throws {
        let model = try Self.model(nil)
        #expect(model.heroTiles.map(\.id) == [.fitness, .fatigue, .form])
        let day = try #require(model.season.first)
        for tile in model.heroTiles {
            let today = HeroStatWords(tile: tile, day: nil, formatter: model.formatter)
            let picked = HeroStatWords(tile: tile, day: day, formatter: model.formatter)
            #expect(today.value == model.formatter.tileText(tile).value?.text && today.showsStatus)
            #expect(picked.value == model.formatter.value(tile.id, day.value(of: tile.id)).text)
            #expect(picked.value != today.value && !picked.showsStatus && picked.status == today.status)
            #expect(picked.spoken.hasSuffix(FitnessDates.shortDate(day.date)))
        }
        let chart = SeasonChart(season: model.season, formatter: model.formatter, scrubber: ChartScrubber())
        #expect(chart.summary.contains(FitnessDates.shortDate(day.date)))
    }

    @Test("Picking a day on a page moves the headline to it; a day without a reading says so")
    func pickingADayMovesTheHeadline() throws {
        let model = try Self.model(nil)
        let page = try #require(model.page(.hrv))
        let name = ProgressText.name(.hrv)
        func words(_ index: Int?) -> MetricHeadlineWords {
            MetricHeadlineWords(page: page, name: name, day: index, formatter: model.formatter)
        }
        let index = try #require(page.detail.series.firstIndex { $0.value != nil })
        let day = page.detail.series[index]
        let value = model.formatter.value(.hrv, try #require(day.value))
        #expect(words(nil).spoken == page.headline.spoken)
        #expect(words(index).value == value.text && words(index).status == FitnessDates.shortDate(day.date))
        #expect(words(index).spoken == [name, value.spoken, FitnessDates.shortDate(day.date)].joined(separator: ", "))
        if let gap = page.detail.series.firstIndex(where: { $0.value == nil }) {
            #expect(words(gap).value == HeroStatWords.noValue)
        }
    }

    // MARK: - Words

    @Test("Form has its sign, a minus is spoken, and a change has none")
    func signs() throws {
        let formatter = try Self.model(nil).formatter
        #expect(formatter.value(.form, 5.2).text == "+5.2")
        #expect(formatter.value(.form, -2.7).text == "−2.7")
        #expect(formatter.value(.form, -2.7).spoken == "minus 2.7")
        #expect(formatter.value(.fitness, 49.5).text == "49.5")
    }

    @Test("Each status of form has its sentence, and on a day of rest one without advice")
    func heroWords() {
        for key in ["fresh", "neutral", "optimal", "overreaching"] {
            let advice = HeroText.meaning(key, resting: false)
            let resting = HeroText.meaning(key, resting: true)
            #expect(advice?.title == resting?.title && advice?.sentence != resting?.sentence)
        }
        #expect(HeroText.meaning(nil, resting: false) == nil)
        #expect(HeroText.meaning("neutral", resting: true)?.sentence.contains("Train as planned") == false)
        #expect(FitnessHero.tone("overreaching", hasMeaning: true) == .caution)
        #expect(FitnessHero.tone("neutral", hasMeaning: true) == .go)
        #expect(FitnessHero.tone(nil, hasMeaning: false) == .calm)
    }

    // MARK: - Layout

    @Test("A short group takes fewer tiles to a row, and no tile is left alone where one column less shares better")
    func groupColumns() {
        #expect(ProgressTileGrid.groupColumns(1, available: 3) == 1)
        #expect(ProgressTileGrid.groupColumns(3, available: 3) == 3)
        #expect(ProgressTileGrid.groupColumns(3, available: 2) == 2)
        #expect(ProgressTileGrid.groupColumns(4, available: 3) == 2)
        #expect(ProgressTileGrid.groupColumns(5, available: 4) == 3)
        #expect(ProgressTileGrid.groupColumns(6, available: 4) == 4)
        #expect(ProgressTileGrid.groupColumns(0, available: 4) == 1)
        #expect(ProgressPage.contentWidth(390) == 358)
        #expect(ProgressPage.contentWidth(1_024) == FitnessLayout.maxContentWidth)
        #expect(ProgressPage.contentWidth(0) == 0)
    }

    @Test("Up to four dates stand under a page's chart")
    func chartDates() {
        #expect(MetricDetailChart.labelled(91) == [0, 30, 60, 90])
        #expect(MetricDetailChart.labelled(2) == [0, 1])
        #expect(MetricDetailChart.labelled(1) == [0])
        #expect(MetricDetailChart.labelled(0).isEmpty)
    }

    @Test("The space between the hero's lines goes to the one that leads, up to where they cross")
    func leadShape() {
        let rect = CGRect(x: 0, y: 0, width: 100, height: 100)
        // Fitness starts above fatigue and ends below it: they cross half way.
        let fitness = LeadShape(fitness: [0.2, 0.8], fatigue: [0.8, 0.2], isFitness: true).path(in: rect)
        let fatigue = LeadShape(fitness: [0.2, 0.8], fatigue: [0.8, 0.2], isFitness: false).path(in: rect)
        #expect(fitness.boundingRect.maxX == 50 && fatigue.boundingRect.minX == 50)
        #expect(LeadShape(fitness: [0.5, 0.5], fatigue: [0.5, 0.5], isFitness: true).path(in: rect).isEmpty)
    }
}
