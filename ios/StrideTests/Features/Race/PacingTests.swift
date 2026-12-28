import Foundation
import StrideEngine
import Testing
import UIKit

@testable import Stride

/// The pacing page (IOS-142; Android `PacingScreenTest`, `RaceViewModelsTest`): the splits, what is saved, the course
/// file, and what a stop and a held race leave.
@MainActor
@Suite("Race pacing")
struct PacingTests {
    // MARK: What is shown

    @Test("The splits add up to the target, and so do the shown splits and the band")
    func splitsAddUp() throws {
        for name in [PacingFixture.hilly, "a time of the runner's own, warm", "weeks before the race"] {
            let ahead = try PacingFixture.ahead(name)
            let model = try #require(ahead.splits)
            #expect(abs(model.splits.map(\.timeSec).reduce(0, +) - model.targetSec) < 0.5, "\(name)")
            #expect(model.splits.last?.cumulativeText == model.targetText, "\(name)")
            #expect(PacingHeroContent(ahead).number == model.targetText, "\(name)")
            #expect((ahead.brief ?? model.splits).last?.cumulativeText == model.targetText, "\(name)")
            #expect(ahead.band?.rows.last?.timeText == model.targetText, "\(name)")
        }
    }

    @Test("The hero says which time it is for, and a time that cannot be paced can be changed back")
    func hero() throws {
        let own = PacingHeroContent(try PacingFixture.ahead("a time of the runner's own, warm"))
        #expect(own.supporting.hasPrefix("Paced for the time you set.") && own.canChange)
        let hot = PacingHeroContent(try PacingFixture.ahead("too hot to pace"))
        #expect(hot.title == PacingText.tooHotTitle && hot.tone == .stop && hot.number == nil && !hot.canChange)
        let impossible = try PacingFixture.ahead("a time that cannot be run")
        let words = PacingHeroContent(impossible)
        #expect(words.number == nil && words.supporting == impossible.problem && words.canChange)
        #expect(impossible.toGoal != nil)
        let none = PacingHeroContent(
            try PacingFixture.ahead("weeks before the race") { ahead in
                ahead["target"] = nil
                ahead["splits"] = nil
            })
        #expect(none.title == PacingText.noTargetTitle && none.supporting == PacingText.noTarget && !none.canChange)
    }

    @Test("Too hot to race for a time: no split and no band to share")
    func tooHot() throws {
        let ahead = try PacingFixture.ahead("too hot to pace")
        #expect(ahead.splits?.byEffort == true && ahead.band == nil && ahead.weather != nil)
    }

    @Test("The band's picture is drawn in the same size whatever the phone's text size")
    func bandPicture() throws {
        let band = try #require(try PacingFixture.ahead(PacingFixture.hilly).band)
        let image = try #require(UIImage(data: try PaceBandPicture(band: band).png()))
        #expect(image.size.width * image.scale == PaceBandView.width * 3 && image.size.height > image.size.width)
    }

    // MARK: What is saved

    @Test("The target, the way to run it, the unit and the weather are kept, and the splits follow")
    func edits() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let model = PacingPageModel(context: SessionFixture.context(fixture))
        await model.load()
        let before = try #require(model.state.content?.ahead?.splits)
        // Two quick taps count from each other.
        async let first = model.save(.step(minutes: 1, shownSec: before.goalSec))
        async let second = model.save(.step(minutes: 1, shownSec: before.goalSec))
        #expect(await [first, second] == [true, true])
        let later = try #require(model.state.content?.ahead)
        #expect(later.splits?.goalSec == before.goalSec + 120 && later.target?.source == .chosen)
        await model.save(.negativeSplit(true))
        await model.save(.miles(true))
        await model.save(.conditions(later.firstConditions))
        let changed = try #require(model.state.content?.ahead)
        #expect(changed.negativeSplit && changed.perMile && changed.conditions == later.firstConditions)
        #expect(changed.splits?.splits.count == 14 && changed.weather != nil)
        await model.save(.conditions(nil))
        await model.save(.target(nil))
        let back = try #require(model.state.content?.ahead)
        #expect(back.conditions == nil && back.splits?.goalSec == before.goalSec)
    }

    @Test("Splits marked ready are ticked on the race-week list too")
    func ready() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let context = SessionFixture.context(fixture)
        func item() throws -> RaceChecklistRecord? {
            try fixture.store.raceChecklist(raceDate: PacingFixture.raceDate).first { $0.itemId == "pace_plan" }
        }
        try PacingEdit.ready(true).save(raceDate: PacingFixture.raceDate, context: context)
        #expect(try PacingFixture.content(fixture).ahead?.ready == true && item()?.doneAt != nil)
        let week = try #require(try RaceWeekLoader.load(context).content.ahead).week.week
        #expect(week.days.flatMap(\.items).first { $0.id == "pace_plan" }?.done == true)
        try PacingEdit.ready(false).save(raceDate: PacingFixture.raceDate, context: context)
        #expect(try PacingFixture.content(fixture).ahead?.ready == false && item()?.doneAt == nil)
    }

    @Test("A change that is not saved says so, and the page stays")
    func notSaved() async throws {
        let content = PacingContent(page: try PacingFixture.page("weeks before the race"))
        let model = PacingPageModel(
            source: { content }, saving: { _, _ in throw TodayLoader.NoDatabase() })
        await model.load()
        #expect(await !model.save(.negativeSplit(true)))
        #expect(model.saveFailed && model.failures == 1 && model.state == .loaded(content))
    }

    // MARK: The course

    /// A file in a folder of its own, as the Files app hands it over.
    private struct Picked {
        let folder: URL
        let url: URL

        init(_ data: Data, name: String = "city.gpx") throws {
            folder = FileManager.default.temporaryDirectory.appending(
                component: "course-\(UUID().uuidString)", directoryHint: .isDirectory)
            url = folder.appending(component: name)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try data.write(to: url)
        }

        func remove() { try? FileManager.default.removeItem(at: folder) }
    }

    @Test("A course for the race is used, and is removed again")
    func course() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let file = try Picked(Data(PacingFixture.gpx(metres: 21_100).utf8))
        defer { file.remove() }
        let model = PacingPageModel(context: SessionFixture.context(fixture))
        await model.load()
        await model.importCourse(file.url)
        let used = try #require(model.state.content?.ahead)
        #expect(model.courseProblem == nil && !model.isReadingCourse)
        #expect(used.hasCourse && used.courseName == "city.gpx" && used.splits?.course != nil)
        let picture = try #require(used.coursePicture)
        #expect(picture.hills.count > 200 && picture.pace.count == used.splits?.splits.count)
        // The file itself is not needed any more.
        file.remove()
        await model.load()
        #expect(model.state.content?.ahead?.hasCourse == true)
        await model.removeCourse()
        #expect(model.state.content?.ahead?.hasCourse == false && model.state.content?.ahead?.courseName == nil)
    }

    @Test("A broken, unrelated, missing or huge file is refused with a reason, and the course in use stays")
    func refusedCourses() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let model = PacingPageModel(context: SessionFixture.context(fixture))
        await model.load()
        let good = try Picked(Data(PacingFixture.gpx(metres: 21_100).utf8))
        defer { good.remove() }
        await model.importCourse(good.url)
        let kept = try fixture.store.racePlan(raceDate: PacingFixture.raceDate)?.course
        #expect(kept != nil)

        let huge = Data(count: StrideEngine.shared.maxCourseBytes + 1)
        for (why, data) in [
            ("not a course", Data("not a course".utf8)), ("not text", Data([0xFF, 0xD8, 0xFF, 0x00])),
            ("empty", Data()), ("cut off", Data(PacingFixture.gpx(metres: 21_100).utf8.prefix(3_000))),
            ("another race's", Data(PacingFixture.gpx(metres: 5_000).utf8)), ("huge", huge),
        ] {
            let file = try Picked(data)
            defer { file.remove() }
            await model.importCourse(file.url)
            #expect(model.courseProblem?.isEmpty == false && !model.isReadingCourse, "\(why)")
            #expect(try fixture.store.racePlan(raceDate: PacingFixture.raceDate)?.course == kept, "\(why)")
        }
        await model.importCourse(good.folder.appending(component: "gone.gpx"))
        #expect(model.courseProblem == PacingText.courseUnopened)
        await model.importCourse(good.url)
        #expect(model.courseProblem == nil, "the reason goes with the next file")
    }

    @Test("The course is in the export and goes with all data")
    func courseIsTheRunners() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        try harness.holder.current.updateRacePlan(raceDate: PacingFixture.raceDate) { row in
            row.course = "0.0,10.0 5000.0,42.5"
            row.courseName = "city.gpx"
            row.targetSec = 6_000
        }
        let json = try YouDataExporter.json(services: harness.services)
        #expect(json.contains("city.gpx") && json.contains("42.5"))
        await YouModel(services: harness.services).deleteEverything()
        #expect(try harness.holder.current.racePlan(raceDate: PacingFixture.raceDate) == nil)
    }
}
