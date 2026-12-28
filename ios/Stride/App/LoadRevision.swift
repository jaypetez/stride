import StrideEngine

/// What a screen's load starts under: the rows, the kept "How do you feel?" answer, the day and the runner's settings.
/// One event asks several views of a model to load at once; a load that began under the same revision has nothing old
/// in it, so they wait for that one. After a sync, an import, an answer or a new day the revision differs, and the
/// model reads again.
struct LoadRevision: Equatable, Sendable {
    let store: StrideStore?
    /// ``StrideStore/writes``.
    let writes: Int
    let day: String
    let zone: String
    let profile: RunnerProfile
    var units: Units?
    var checkIn: String?
    /// ``CheckInStore/writes``.
    var checkInWrites = 0

    static func == (one: LoadRevision, other: LoadRevision) -> Bool {
        one.store === other.store && one.writes == other.writes && one.day == other.day && one.zone == other.zone
            && one.profile == other.profile && one.units == other.units && one.checkIn == other.checkIn
            && one.checkInWrites == other.checkInWrites
    }
}

/// A load that is running, and the revision it reads.
struct RunningLoad {
    var revision: LoadRevision
    let task: Task<Void, Never>
}
