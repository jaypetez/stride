import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The Apple Health switch in You (IOS-090), on a fake HealthKit: turning it on asks for exactly the listed read
/// types and reads; turning it off stops reads and leaves the imported runs; a failed permission sheet, demo mode and
/// a device without HealthKit leave it off and say why.
@MainActor
@Suite("You: Apple Health")
struct YouHealthTests {
    private func model(_ harness: YouHarness, _ source: FakeHealthStore) async -> YouModel {
        var services = harness.services
        services.health = source
        let model = YouModel(services: services)
        await model.load()
        return model
    }

    @Test("Turning Apple Health on asks for exactly the listed read types, then reads the runs")
    func turnOn() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        let model = await model(harness, source)
        #expect(model.state?.healthOn == false && model.state?.canUseHealth == true)

        await model.setHealth(true)
        #expect(source.requested == [HealthReadType.all])
        #expect(HealthSetting(defaults: harness.defaults).isOn)
        #expect(model.state?.healthOn == true)
        #expect(model.message == YouText.healthTurnedOn)
        #expect(source.observing, "new workouts are watched for")
        let id = try StrideEngine.shared.healthActivityId(uuid: HealthFixtures.run().uuid)
        let row = try harness.holder.current.read { db in try ActivityRecord.fetchOne(db, key: id) }
        #expect(row?.source == StrideStore.healthSource)
    }

    @Test("Turning Apple Health off stops reads and leaves the imported runs")
    func turnOff() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        let model = await model(harness, source)
        await model.setHealth(true)
        let before = try harness.rowCounts()["activity"]
        #expect(before == 1)

        await model.setHealth(false)
        #expect(!HealthSetting(defaults: harness.defaults).isOn)
        #expect(model.state?.healthOn == false)
        #expect(model.message == YouText.healthTurnedOff)
        #expect(!source.observing)
        #expect(try harness.rowCounts()["activity"] == before, "imported runs stay")
        // A sync after that reads nothing.
        source.set(workouts: [HealthFixtures.run(uuid: "8C1F2A4B-0000-4000-8000-000000000002")])
        var services = harness.services
        services.health = source
        let syncer = try #require(services.healthSyncer())
        #expect(await syncer.sync() == .off)
        #expect(source.detailReads.count == 1)
    }

    @Test("Without Garmin, a longer sync window still reads the older Apple Health runs (#1157)")
    func longerWindowReadsHealth() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        let model = await model(harness, source)
        await model.setHealth(true)
        let older = HealthFixtures.run(
            uuid: "8C1F2A4B-0000-4000-8000-000000000002", start: HealthFixtures.start - 300 * 24 * 60 * 60 * 1_000)
        source.set(workouts: [HealthFixtures.run(), older])
        harness.services.syncPreferences.windowDays = YouSyncWindow.oneYear
        await model.readWindow(sync: nil)
        #expect(try harness.rowCounts()["activity"] == 2)
    }

    @Test("When the permission sheet fails, Apple Health stays off and says so")
    func permissionFails() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        let source = FakeHealthStore(workouts: [HealthFixtures.run()])
        source.set(refuse: true)
        let model = await model(harness, source)

        await model.setHealth(true)
        #expect(!HealthSetting(defaults: harness.defaults).isOn)
        #expect(model.state?.healthOn == false)
        #expect(model.message == YouText.healthNotAllowed)
        #expect(source.detailReads.isEmpty && !source.observing)
        #expect(try harness.rowCounts()["activity"] == 0)
    }

    @Test("In demo mode or without HealthKit the switch stays off without asking")
    func demoAndUnavailable() async throws {
        let harness = try YouHarness()
        defer { harness.remove() }
        DemoPreferences(defaults: harness.defaults).isOn = true
        let demo = FakeHealthStore()
        let demoModel = await model(harness, demo)
        #expect(demoModel.state?.canUseHealth == false)
        await demoModel.setHealth(true)
        #expect(demoModel.message == YouText.healthDemo)
        #expect(demo.requested.isEmpty)

        DemoPreferences(defaults: harness.defaults).isOn = false
        let missing = FakeHealthStore(available: false)
        let missingModel = await model(harness, missing)
        #expect(missingModel.state?.healthAvailable == false)
        await missingModel.setHealth(true)
        #expect(missingModel.message == YouText.healthUnavailable)
        #expect(missing.requested.isEmpty)
        #expect(!HealthSetting(defaults: harness.defaults).isOn)
    }
}
