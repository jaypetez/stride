import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// A page that comes back on the screen reads again when what it shows was read under something else (#1244).
@MainActor
@Suite("Progress coming back on the screen")
struct ProgressReloadTests {
    private let engine = StrideEngine.shared

    @Test("Other units reach a page that was left open, and nothing new reads nothing")
    func newUnits() async throws {
        let season = try FitnessFixture.synced.get()
        let profile = Mutex(season.profile)
        let source = FitnessSource(
            store: { season.store }, profile: { profile.withLock { $0 } }, kept: { _ in KeptCheckIns(stored: nil) },
            clock: FitnessFixture.clock)
        let model = ProgressModel(source: source)
        await model.loadIfOld()
        await model.loadIfOld()
        #expect(model.reads == 1 && model.formatter.units == .metric)
        let metres = try #require(model.page(.weeklyVolume)).headline

        profile.withLock { $0.unitSystem = "IMPERIAL" }
        await model.loadIfOld()
        #expect(model.reads == 2 && model.formatter.units == .imperial)
        let miles = try #require(model.page(.weeklyVolume)).headline
        #expect(miles != metres && miles.value?.unit == engine.distanceUnit(.imperial))
    }

    @Test("Entering the demo, and leaving it, reads the other rows")
    func otherRows() async throws {
        let season = try FitnessFixture.synced.get()
        let demo = try StrideStore.inMemory(.demo)
        let isDemo = Mutex(false)
        let source = FitnessSource(
            store: { isDemo.withLock { $0 } ? demo : season.store }, profile: { season.profile },
            kept: { _ in KeptCheckIns(stored: nil) }, clock: FitnessFixture.clock)
        let model = ProgressModel(source: source)
        await model.loadIfOld()
        #expect(model.tile(.fitness)?.value != nil)

        isDemo.withLock { $0 = true }
        await model.loadIfOld()
        #expect(model.reads == 2 && model.phase == .ready && model.tile(.fitness)?.value == nil)

        isDemo.withLock { $0 = false }
        await model.loadIfOld()
        #expect(model.reads == 3 && model.tile(.fitness)?.value != nil)
    }
}
