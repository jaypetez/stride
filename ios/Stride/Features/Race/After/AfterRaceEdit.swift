import Foundation
import StrideEngine

/// What the runner says about a race that is over (Android `RaceViewModel`), saved at once. Blocking.
enum AfterRaceEdit: Sendable, Equatable {
    /// Nil takes the answer back: the page asks again, and on race day the race and its clock are back.
    case outcome(RaceOutcome?)
    /// Whether to lay out the gentle days.
    case recovery(wanted: Bool)

    func save(raceDate: String, context: PlanContext) throws {
        guard let store = context.store() else { throw TodayLoader.NoDatabase() }
        try store.updateRacePlan(raceDate: raceDate) { row in
            switch self {
            case .outcome(let outcome): row.outcome = outcome?.rawValue
            case .recovery(let wanted): row.recoveryWanted = wanted
            }
        }
        // Today and the plan read it too, in every window.
        context.checkIns.announce(onlyPlan: true)
    }
}
