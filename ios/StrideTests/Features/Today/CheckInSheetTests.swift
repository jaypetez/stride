import Foundation
import StrideEngine
import Testing

@testable import Stride

/// What keeps the check-in sheet open when it is swiped down or the iPad's page beside it is tapped.
@Suite("Check-in sheet")
struct CheckInSheetTests {
    @Test("An illness answer keeps the sheet open until it is sent")
    func illness() {
        var state = PlanCheckInState(open: true)
        #expect(!state.hasUnsent())
        #expect(state.hasUnsent(illness: .aboveNeck))
        state.selected = .aboveNeck
        #expect(!state.hasUnsent(illness: .aboveNeck))
        #expect(state.hasUnsent(illness: .systemic))
    }

    @Test("Anything typed or chosen about pain keeps the sheet open, from another topic too")
    func pain() {
        var state = PlanCheckInState(open: true, topic: .pain)
        #expect(!state.hasUnsent())
        state.form.severity = .mild
        #expect(state.hasUnsent())
        state.topic = .energy
        #expect(state.hasUnsent())
        state.form = PainForm(note: "sore since the hills")
        #expect(state.hasUnsent())
    }

    @Test("The question about a warning sign can be left: training is stopped already")
    func sign() {
        var state = PlanCheckInState(open: true, topic: .pain)
        state.form.note = "a note"
        state.pain.asking = SignQuestion(question: "?", yes: "Yes", no: "No", unanswered: "")
        #expect(!state.hasUnsent())
    }

    @Test("One or two answers about energy keep the sheet open; three are saved")
    func energy() {
        #expect(!FeelForm.isUnfinished([:], feel: nil))
        #expect(FeelForm.isUnfinished([.energy: 4], feel: nil))
        #expect(FeelForm.isUnfinished([.energy: 4, .stress: 2], feel: nil))
        #expect(!FeelForm.isUnfinished([.energy: 4, .soreness: 2, .stress: 2], feel: nil))
        let saved = SelfReport(date: "2026-12-10", energy: 3, soreness: 3, stress: 3)
        #expect(!FeelForm.isUnfinished([.energy: 4], feel: saved))
    }
}
