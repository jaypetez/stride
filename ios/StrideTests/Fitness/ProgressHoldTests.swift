import Foundation
import StrideEngine
import SwiftUI
import Synchronization
import Testing
import UIKit

@testable import Stride

/// The kept "How do you feel?" answer on Progress (#1244): a stop takes the training paces and the race times for as
/// long as the engine says, in every window, whenever it was given.
@MainActor
@Suite("Progress under a check-in")
struct ProgressHoldTests {
    private let engine = StrideEngine.shared

    @Test("A stop takes the training paces and the race times, and leaves what was measured")
    func aStopHidesPacesAndRaceTimes() throws {
        let plain = try ProgressScreenTests.model(nil)
        for kept in [try ProgressScreenTests.answer(.cardiac), "not an answer", ""] {
            let model = try ProgressScreenTests.model(kept)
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
        let kept = try ProgressScreenTests.answer(symptom, on: "2026-12-10")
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

    @Test("An answer given while a load runs holds in what that load shows")
    func anAnswerDuringALoad() async throws {
        let store = CheckInStore()
        let isAnswered = Mutex(false)
        let source = try FitnessFixture.syncedSource(checkIn: { mode in
            let before = store.text(mode)
            // The runner answers right after the load, off the main thread, has read the answer.
            let isFirst = isAnswered.withLock { answered in
                defer { answered = !Thread.isMainThread || answered }
                return !answered && !Thread.isMainThread
            }
            if isFirst {
                try? store.answer(.cardiac, mode, clock: FitnessFixture.clock)
            }
            return before
        })
        let model = ProgressModel(source: source)
        await model.load()
        #expect(model.phase == .ready && model.isStopped && model.reads == 2)
        #expect(model.tile(.trainingPaces)?.value == nil && model.tile(.racePrediction)?.value == nil)
    }

    @Test("The hub and a pushed page ask for a load at the same answer, and one load runs")
    func oneAnswerGivesOneLoad() async throws {
        let store = CheckInStore()
        let model = ProgressModel(source: try FitnessFixture.syncedSource(checkIn: { store.text($0) }))
        await model.load()
        #expect(model.reads == 1)

        try store.answer(.cardiac, .real, clock: FitnessFixture.clock)
        async let hub: Void = model.load()
        async let page: Void = model.load()
        _ = await (hub, page)
        #expect(model.reads == 2 && model.phase == .ready && model.isStopped)

        // With no load running, a pull to refresh always reads.
        await model.load()
        #expect(model.reads == 3)
    }

    @Test("An answer or new rows during a load give a second one", arguments: [true, false])
    func aChangeDuringALoadLoadsAgain(isAnswer: Bool) async throws {
        let answers = CheckInStore()
        let rows = try StrideStore.inMemory(.real)
        // The first read waits after it has taken the answer, so the change comes while it runs.
        let isReading = Mutex(false)
        let release = DispatchSemaphore(value: 0)
        let source = FitnessFixture.source(
            rows,
            checkIn: { mode in
                let kept = answers.text(mode)
                guard !Thread.isMainThread else { return kept }
                let isFirst = isReading.withLock { reading in
                    defer { reading = true }
                    return !reading
                }
                if isFirst { release.wait() }
                return kept
            })
        let model = ProgressModel(source: source)
        let first = Task { await model.load() }
        while !isReading.withLock({ $0 }) { try await Task.sleep(for: .milliseconds(5)) }

        if isAnswer {
            try answers.answer(.cardiac, .real, clock: FitnessFixture.clock)
        } else {
            // As a sync does.
            try rows.write { db in
                try DailyLoadRecord(
                    date: "2026-12-09", load: 40, ctl: 30, atl: 35, tsb: -2, acuteLoad: nil, chronicLoad: nil,
                    acwr: nil
                ).save(db)
            }
        }
        async let hub: Void = model.load()
        async let page: Void = model.load()
        _ = await (hub, page)
        release.signal()
        await first.value
        #expect(model.reads == 2 && model.phase == .ready)
        #expect(model.isStopped == isAnswer)
        #expect((model.tile(.form)?.value != nil) == !isAnswer)
    }

    @Test("An answer in one window reaches the page on screen in another")
    func anAnswerInAnotherWindow() async throws {
        let store = CheckInStore()
        let model = ProgressModel(source: try FitnessFixture.syncedSource(checkIn: { store.text($0) }))
        await model.load()
        #expect(!model.isStopped)
        let page = Text(verbatim: "Progress")
            .modifier(ReloadOnDataChange(checkIns: store) { await model.load() })
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = UIHostingController(rootView: page)
        window.isHidden = false
        defer { window.isHidden = true }
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(200))

        // The other window writes to the store alone.
        try store.answer(.cardiac, .real, clock: FitnessFixture.clock)
        for _ in 0..<200 where !(model.phase == .ready && model.isStopped) {
            try await Task.sleep(for: .milliseconds(50))
        }
        #expect(model.phase == .ready && model.isStopped && model.tile(.trainingPaces)?.value == nil)
    }
}
