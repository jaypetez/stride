import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The session page's Move and Shorten.
extension PlanEditTests {
    @Test("A moved session takes the page with it, and undo brings both back")
    func sessionMoves() async throws {
        let fixture = try await Self.fixture("session")
        let page = SessionPageModel(date: fixture.from, index: 0, context: fixture.context)
        await page.load()
        guard case .loaded(let content) = page.state, let session = content.page.model else {
            Issue.record("no session")
            return
        }
        #expect(session.moveDays.contains { $0.date == fixture.target && !$0.taken })
        page.openEdit(.move)
        await page.previewMove(to: fixture.target)
        #expect(page.date == fixture.from && page.edit == .move && page.change.shown?.preview.canApply == true)
        await page.applyEdit()
        #expect(page.date == fixture.target && page.edit == nil)
        guard case .loaded(let moved) = page.state else {
            Issue.record("the page did not follow")
            return
        }
        #expect(moved.page.kind == .session && moved.page.model?.date == fixture.target)
        await page.undoEdit()
        #expect(page.date == fixture.from && page.change.notice == .undone(message: PlanAdaptText.undone))
        #expect(page.state == .loaded(content))
    }

    @Test("A session is cut to the length that was picked, and a stop closes the sheet")
    func sessionShortens() async throws {
        let fixture = try await Self.fixture("shorten")
        let page = SessionPageModel(date: fixture.from, index: 0, context: fixture.context)
        await page.load()
        guard case .loaded(let content) = page.state, let minutes = content.page.model?.shorterMinutes.first else {
            Issue.record("nothing to shorten")
            return
        }
        page.openEdit(.shorten)
        await page.previewShorter(minutes)
        #expect(page.change.shown?.request == .shorten(date: fixture.from, minutes: Double(minutes)))
        let before = try fixture.seconds(on: fixture.from)
        await page.applyEdit()
        let after = try fixture.seconds(on: fixture.from)
        #expect(page.change.successes == 1 && page.edit == nil)
        #expect(after > 0 && after < before && after <= Double(minutes * 60) + 30)

        page.openEdit(.shorten)
        await page.previewShorter(minutes)
        #expect(page.edit == .shorten)
        try fixture.context.checkIns.answer(.cardiac, fixture.store.mode, clock: fixture.context.clock)
        await page.load()
        #expect(page.edit == nil && !page.change.isOpen && page.change.shown == nil)
    }

    @Test("The sheet closes when its session is gone from the day, and is never without one")
    func sessionGone() async throws {
        let fixture = try await Self.fixture("session-gone")
        let page = SessionPageModel(date: fixture.from, index: 0, context: fixture.context)
        page.openEdit(.move)
        #expect(page.edit == nil, "nothing to move yet")
        await page.load()
        page.openEdit(.move)
        #expect(page.edit == .move && page.editing?.date == fixture.from)
        // Another window moves it away.
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        #expect(fixture.model.change.successes == 1)
        await page.load()
        #expect(page.edit == nil && !page.change.isOpen)
    }

    @Test(
        "An open sheet closes when a fever holds its day, and the session stays on the page",
        arguments: ["move", "shorten"])
    func sessionHeld(_ name: String) async throws {
        let kind = try #require(SessionEditKind(rawValue: name))
        let fixture = try await Self.fixture("session-held-\(name)")
        // Two days on: the fever makes that run easier, and does not take it out.
        let friday = "2027-01-15"
        let page = SessionPageModel(date: friday, index: 0, context: fixture.context)
        await page.load()
        #expect(page.editing?.allows(kind) == true)
        page.openEdit(kind)
        #expect(page.edit == kind)
        try fixture.context.checkIns.answer(.systemic, fixture.store.mode, clock: fixture.context.clock)
        await page.load()
        #expect(page.editing?.date == friday && page.editing?.allows(kind) == false)
        #expect(page.edit == nil && !page.change.isOpen)
        page.openEdit(kind)
        #expect(page.edit == nil, "nor does it open again")
    }
}
