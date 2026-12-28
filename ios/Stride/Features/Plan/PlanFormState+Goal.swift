import Foundation
import StrideEngine

extension PlanFormState {
    /// The form as it opens: the engine's defaults, and the runner's own race when it is still far enough away for a
    /// plan (Android `PlanBuilderViewModel.prefill`).
    mutating func start(with defaults: PlanFormDefaults, profile: RunnerProfile, engine: StrideEngine) {
        raceDate = defaults.defaultRaceDate
        buildWeeks = defaults.defaultBuildWeeks
        guard profile.raceGoal != nil, let data = try? JSONEncoder().encode(profile),
            let stored = String(bytes: data, encoding: .utf8), let entry = try? engine.profileEntry(stored: stored),
            let race = entry.raceDistance.flatMap(RaceDistance.init(rawValue:))
        else { return }
        distance = race
        if let day = entry.raceDate, day >= defaults.earliestRaceDate { raceDate = day }
    }
}
