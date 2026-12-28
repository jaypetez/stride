import Foundation
import StrideEngine
import Testing
import UIKit

@testable import Stride

/// The words of the pages opened from Progress, and the picture of a week that leaves the phone (ADR 0011).
@MainActor
@Suite("Week review: words and picture")
struct WeekShareTests {
    @Test("The picture says nothing about the body, an answer, the plan's changes or a place")
    func thePictureNamesNoHealth() throws {
        let words = [
            "pain", "knee", "hurts?", "injur\\w*", "ill", "illness", "sick", "fever", "chest", "cardiac", "symptoms?",
            "clinician", "paused", "stopped", "slept", "sleep", "heart", "load", "changed",
        ]
        let forbidden = try Regex("(?i)\\b(\(words.joined(separator: "|")))\\b")
        let symptoms: [CheckInSymptom?] = [nil, .systemic, .cardiac]
        let mondays: [String?] = [nil, ReviewFixture.lastWeek]
        for symptom in symptoms {
            for monday in mondays {
                let page = try #require(try ReviewFixture.week(monday, checkIn: symptom).page?.page)
                let spoken = WeekText.spoken(page.share)
                #expect(!spoken.contains(forbidden), "\(spoken)")
                for figure in page.share.figures {
                    #expect(spoken.contains("\(figure.label) \(figure.valueText)"))
                }
                #expect(!page.share.fileName.contains(forbidden))
            }
        }
    }

    @Test("The picture is drawn at three pixels a point, whatever is on it")
    func thePictureIsDrawn() throws {
        let share = try #require(try ReviewFixture.week().page?.page.share)
        let picture = try #require(WeekPicture.draw(share))
        #expect(picture.size.width == WeekPicture.width && picture.scale == 3)
        #expect(picture.size.height > 200 && picture.size.height < 900)
    }

    @Test("The file is the only one in its folder, and gone after the share")
    func theFileIsRemoved() throws {
        let files = FileManager.default
        let folder = files.temporaryDirectory.appendingPathComponent("WeekShareTests-\(UUID().uuidString)")
        defer { try? files.removeItem(at: folder) }
        _ = try WeekPictureFile.write(Data([1]), name: "stride-week-2026-11-23.png", in: folder)
        let file = try WeekPictureFile.write(Data([2]), name: "stride-week-2026-11-30.png", in: folder)
        let names = try files.contentsOfDirectory(atPath: folder.path)
        #expect(names == ["stride-week-2026-11-30.png"])
        let written = try Data(contentsOf: file.url)
        #expect(written == Data([2]))
        try WeekPictureFile.remove(folder)
        #expect(!files.fileExists(atPath: folder.path))
        // Nothing to remove is no error.
        try WeekPictureFile.remove(folder)
    }

    @Test("A change of the plan is said in plain words, with its date as the phone writes dates")
    func planChangesInPlainWords() {
        let day = PlanDates.day("2026-11-14")
        #expect(
            WeekText.change("Low readiness on 2026-11-14: moved (deferral 1 of 2).")
                == "Low readiness on \(day): moved.")
        #expect(WeekText.change("VDOT waits for now.") == "Your fitness score waits for now.")
    }

    @Test("A session's key names its day and place, and opens nothing the app has not got")
    func sessionKeys() {
        #expect(WeekSessionKey.page("soon") == nil && WeekSessionKey.page("2026-12-14.x") == nil)
        #expect(WeekSessionKey.page("2026-12-14.1") == BuiltPage.session(date: "2026-12-14", index: 1))
    }

    @Test("Running load: the last 7 days, or the week picked on the chart")
    func runningLoadHeadline() throws {
        let page = try #require(try ReviewFixture.load().page?.ranges[.threeMonths])
        let headline = try #require(page.headline)
        let now = RunningLoadHeadlineWords(headline, week: nil)
        #expect(now.value == headline.valueText && now.detail == "of \(headline.totalText) total in 7 days")
        #expect(now.spoken.hasPrefix("Running load, \(headline.valueText), "))
        let week = try #require(page.weeks.first)
        let picked = RunningLoadHeadlineWords(headline, week: week)
        #expect(picked.value == week.runningText && picked.detail == "of \(week.totalText) total that week")
        #expect(picked.status == RunningLoadText.dates(week.from, week.to))
    }

    @Test("The hub's tiles speak in full, and durability says how many runs a trend still needs")
    func hubTiles() throws {
        let hub = try ReviewFixture.hub()
        let page = try #require(hub.page)
        let load = try #require(hub.tile(in: .formLoad))
        #expect(load.page == .runningLoad && load.values.count == page.load.weeks.count)
        #expect(load.spoken.hasPrefix("Running load, "))
        let durability = try #require(hub.tile(in: .performance))
        #expect(durability.page == .durability && durability.isInverted)
        #expect(durability.spoken.contains(page.durability.points.isEmpty ? page.durability.text : "percent"))
        #expect(hub.weekText == page.weekHeadline)
        let waiting = HubReviews.loader(try ReviewFixture.source())
        #expect(waiting.weekText == "Looking at your week…")
        #expect(waiting.tile(in: .performance)?.words.empty == "Reading your long runs…")
    }

    @Test("Both extra pages have a screen, and so has the week")
    func pagesAreReachable() {
        #expect(Set(ExtraPage.allCases.map(\.rawValue)) == Route.extraMetricPages)
        for page in ExtraPage.allCases {
            #expect(Route.metric(id: page.rawValue).hasScreen)
        }
        #expect(Route.week().hasScreen && Route.week(weekStart: ReviewFixture.lastWeek).hasScreen)
    }
}
