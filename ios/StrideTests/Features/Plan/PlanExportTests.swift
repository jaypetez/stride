import Foundation
import StrideEngine
import Testing

@testable import Stride

/// A calendar store that records what the export asked of it.
final class FakePlanCalendarAccess: PlanCalendarAccess, @unchecked Sendable {
    private let lock = NSLock()
    private var state: PlanCalendarAuthorization
    private let grants: Bool
    private let calendars: [PlanCalendarChoice]
    private var requests = 0
    private var added: [(events: [PlanCalendarEvent], calendar: PlanCalendarChoice)] = []

    init(_ state: PlanCalendarAuthorization, grants: Bool = true, calendars: [PlanCalendarChoice] = [.home]) {
        self.state = state
        self.grants = grants
        self.calendars = calendars
    }

    var requestCount: Int { lock.withLock { requests } }
    var addedEvents: [PlanCalendarEvent] { lock.withLock { added.flatMap(\.events) } }
    var addedCalendars: [PlanCalendarChoice] { lock.withLock { added.map(\.calendar) } }

    func authorization() -> PlanCalendarAuthorization { lock.withLock { state } }

    func requestAccess() async throws -> Bool {
        lock.withLock {
            requests += 1
            state = grants ? .granted : .denied
            return grants
        }
    }

    func writableCalendars() -> [PlanCalendarChoice] {
        lock.withLock { state == .granted ? calendars : [] }
    }

    func add(_ events: [PlanCalendarEvent], to calendar: PlanCalendarChoice, zone: TimeZone) throws -> Int {
        lock.withLock {
            added.append((events, calendar))
            return events.count
        }
    }
}

extension PlanCalendarChoice {
    static let home = PlanCalendarChoice(id: "home", title: "Home")
}

/// The calendar export (IOS-049): the `.ics` is Android's, byte for byte, for the demo plan on a pinned clock, and
/// "Add to a calendar" asks for access only when used and handles a refusal.
@MainActor
@Suite("Plan calendar export")
struct PlanExportTests {
    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Plan
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repository root
        .appendingPathComponent("contracts/science-golden/plan-calendar.json")

    /// The golden case Android's `PlanBuilderParityTest` also exports: the 10K plan, km, London, at 12:00 UTC on
    /// Thursday 10 December 2026.
    private static func londonCase() throws -> [String: Any] {
        let root = try #require(
            try JSONSerialization.jsonObject(with: try Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        return try #require(cases.first { ($0["name"] as? String) == "10K plan, km, London" })
    }

    /// The demo store with the golden 10K plan saved through the app's own "Create plan".
    private static func londonContext() throws -> PlanContext {
        let store = try PlanFixture.store()
        let request = PlanFormRequest(kind: .race, distance: .tenK, raceDate: "2027-03-07", goalTimeSec: 2_700)
        #expect(try PlanLoader.create(request, context: PlanFixture.context(store)) == .created(repairs: []))
        let london = try #require(TimeZone(identifier: "Europe/London"))
        return PlanContext(store: { store }, clock: .pinned(at: PlanFixture.now, zone: london), units: { .metric })
    }

    @Test("The exported .ics is Android's, byte for byte, for the demo plan and a pinned clock")
    func theIcsIsAndroids() throws {
        let golden = try Self.londonCase()
        let output = try #require(golden["output"] as? [String: Any])
        let expected = try #require(output["ics"] as? String)
        let file = try #require(try PlanExportLoader.file(context: try Self.londonContext()))
        #expect(Data(file.ics.utf8) == Data(expected.utf8))
        #expect(file.fileName == "stride-plan.ics")
        #expect(file.ics.contains("Steps:"))
        let events = try PlanExportLoader.events(context: try Self.londonContext())
        let expectedEvents = try #require(output["events"] as? [[String: Any]])
        #expect(events.map(\.key) == expectedEvents.compactMap { $0["key"] as? String })
        #expect(events.map(\.title) == expectedEvents.compactMap { $0["title"] as? String })
    }

    @Test("Without a saved plan there is nothing to export")
    func noPlanNoFile() throws {
        let context = PlanFixture.context(try PlanFixture.store())
        #expect(try PlanExportLoader.file(context: context) == nil)
        #expect(try PlanExportLoader.events(context: context).isEmpty)
    }

    @Test("Preparing the file never asks for calendar access")
    func preparingDoesNotAsk() async throws {
        let access = FakePlanCalendarAccess(.notDetermined)
        let model = PlanExportModel(context: try Self.londonContext(), access: access)
        await model.prepare()
        #expect(model.file != nil)
        #expect(access.requestCount == 0)
        #expect(model.step == .idle)
    }

    @Test("Add asks once, offers the calendars and adds every session")
    func addAsksThenAdds() async throws {
        let access = FakePlanCalendarAccess(.notDetermined)
        let model = PlanExportModel(context: try Self.londonContext(), access: access)
        await model.startAdding()
        #expect(access.requestCount == 1)
        #expect(model.step == .choosing([.home]))
        await model.add(to: .home)
        let count = access.addedEvents.count
        #expect(count > 0)
        #expect(access.addedCalendars == [.home])
        #expect(model.step == .added(count: count, calendar: "Home"))
        model.dismiss()
        #expect(model.step == .idle)
        await model.startAdding()
        #expect(access.requestCount == 1, "access already granted: no second prompt")
    }

    @Test("A refusal, now or earlier, points to Settings and adds nothing")
    func refusalIsHandled() async throws {
        let refuses = FakePlanCalendarAccess(.notDetermined, grants: false)
        let model = PlanExportModel(context: try Self.londonContext(), access: refuses)
        await model.startAdding()
        #expect(refuses.requestCount == 1)
        #expect(model.step == .denied)
        #expect(refuses.addedEvents.isEmpty)

        let off = FakePlanCalendarAccess(.denied)
        let earlier = PlanExportModel(context: try Self.londonContext(), access: off)
        await earlier.startAdding()
        #expect(off.requestCount == 0, "a refused prompt is not shown again")
        #expect(earlier.step == .denied)
    }

    @Test("No writable calendar is a message, not an empty chooser")
    func noWritableCalendar() async throws {
        let access = FakePlanCalendarAccess(.granted, calendars: [])
        let model = PlanExportModel(context: try Self.londonContext(), access: access)
        await model.startAdding()
        #expect(model.step == .failed(PlanExportText.noCalendars))
    }

    @Test("Events land on their day in the phone's zone and link back to the plan")
    func eventDaysAndLinks() throws {
        let tokyo = try #require(TimeZone(identifier: "Asia/Tokyo"))
        let start = try #require(PlanCalendarDays.start(of: "2026-12-20", in: tokyo))
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = tokyo
        let parts = calendar.dateComponents([.year, .month, .day, .hour], from: start)
        #expect(parts.year == 2026 && parts.month == 12 && parts.day == 20 && parts.hour == 0)
        #expect(PlanCalendarDays.dayAfter(start, in: tokyo) > start)
        let link = try #require(PlanCalendarDays.link(for: "2026-12-20"))
        #expect(link.absoluteString == "stride://plan/day/2026-12-20")
        #expect(PlanCalendarDays.isPlanLink(link))
        #expect(!PlanCalendarDays.isPlanLink(URL(string: "https://example.com")))
        #expect(!PlanCalendarDays.isPlanLink(nil))
        // The link opens the plan: there is no plan-day screen to push yet (#928).
        #expect(DeepLink.target(for: link) == NavigationTarget(destination: .plan))
    }
}
