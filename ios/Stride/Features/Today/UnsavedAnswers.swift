/// Which of the kept answers the file does not have: they are lost when the app closes.
struct UnsavedAnswers: Equatable, Sendable {
    var illness = false
    var pain = false
    var any: Bool { illness || pain }
}

/// An answer could not be saved.
struct CheckInNotSaved: Error, Equatable {
    /// It holds all the same until the app closes. Otherwise it would end or ease a hold, which stays.
    let counts: Bool
}
