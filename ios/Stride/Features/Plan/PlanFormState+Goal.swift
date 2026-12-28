import Foundation
import StrideEngine

extension PlanFormState {
    /// The form as it opens: the engine's defaults, and the runner's own race when it is still far enough away for a
    /// plan (Android `PlanBuilderViewModel.prefill`).
    mutating func start(with defaults: PlanFormDefaults, profile: RunnerProfile, engine: StrideEngine) {
        raceDate = defaults.defaultRaceDate
        buildWeeks = defaults.defaultBuildWeeks
        guard profile.raceGoal != nil, let stored = try? JSONEncoder().encode(profile),
            let entry = try? engine.profileEntry(stored: String(decoding: stored, as: UTF8.self)),
            let race = entry.raceDistance.flatMap(RaceDistance.init(rawValue:))
        else { return }
        distance = race
        if let day = entry.raceDate, day >= defaults.earliestRaceDate { raceDate = day }
    }
}
