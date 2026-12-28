import Foundation
import StrideEngine

@testable import Stride

/// The pages opened from Progress over the synced demo season (IOS-133), loaded, under a kept answer to "How do you
/// feel?" given on `on`.
@MainActor
enum ReviewFixture {
    static let lastWeek = "2026-11-30"

    static func source(
        imperial: Bool = false, checkIn: CheckInSymptom? = nil, on day: String = FitnessFixture.today
    ) throws -> FitnessSource {
        let kept = try FitnessFixture.kept(checkIn, on: day)
        return try FitnessFixture.syncedSource(imperial: imperial, checkIns: { _ in kept })
    }

    /// Last week under `kept`, on the fixture's day.
    static func week(under kept: KeptCheckIns) throws -> WeekReviewPage? {
        loaded(try FitnessFixture.syncedSource(checkIns: { _ in kept }), WeekPage.of(lastWeek)).page?.page
    }

    static func loaded<Page: Sendable>(
        _ source: FitnessSource, _ make: @escaping ReviewLoader<Page>.Make
    ) -> ReviewLoader<Page> {
        let loader = ReviewLoader(source: source, make: make)
        loader.loadNow()
        return loader
    }

    static func hub(imperial: Bool = false, checkIn: CheckInSymptom? = nil) throws -> ReviewLoader<HubReview> {
        let loader = HubReviews.loader(try source(imperial: imperial, checkIn: checkIn))
        loader.loadNow()
        return loader
    }

    static func week(
        _ monday: String? = lastWeek, imperial: Bool = false, checkIn: CheckInSymptom? = nil,
        on day: String = FitnessFixture.today
    ) throws -> ReviewLoader<WeekPage> {
        loaded(try source(imperial: imperial, checkIn: checkIn, on: day), WeekPage.of(monday))
    }

    static func load(imperial: Bool = false) throws -> ReviewLoader<RunningLoadPages> {
        loaded(try source(imperial: imperial)) { try RunningLoadPages($0) }
    }

    static func durability() throws -> ReviewLoader<DurabilityPage> {
        loaded(try source()) { try $0.durability() }
    }
}
