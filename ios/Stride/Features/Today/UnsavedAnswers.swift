/// Which of the kept answers the file does not have: they are lost when the app closes.
struct UnsavedAnswers: Equatable, Sendable {
    var illness = false
    var pain = false
    var any: Bool { illness || pain }
}
