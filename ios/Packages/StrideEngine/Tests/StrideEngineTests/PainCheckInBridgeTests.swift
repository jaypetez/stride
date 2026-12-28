import Foundation
import StrideEngine
import Testing

/// The question about a warning sign in a pain note (IOS-121): warning-sign-question.json, which core:shared writes
/// from the rule Android asks by, through the facade.
@Suite struct PainCheckInBridgeTests {
    private let engine = StrideEngine.shared
    private let root: [String: Any]
    private let day: String

    init() throws {
        let data = try Data(contentsOf: Golden.directory.appendingPathComponent("warning-sign-question.json"))
        root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        day = try #require(root["day"] as? String)
    }

    private func knee(_ note: String?) -> PainReport {
        PainReport(area: .knee, severity: .mild, changesStride: false, note: note)
    }

    private func answered(_ kept: KeptCheckIns, _ report: PainReport) throws -> KeptCheckIns {
        try engine.painAnswered(kept, report: report, today: day, plans: []).kept
    }

    @Test func everyNoteIsAskedAboutAndANoEndsItsStop() throws {
        let notes = try #require(root["notes"] as? [[String: Any]])
        #expect(notes.count > 10)
        for golden in notes {
            let note = try #require(golden["note"] as? String)
            let kept = try answered(KeptCheckIns(stored: nil), knee(note))
            #expect(engine.checkInSummary(kept, today: day).needsClearance)
            #expect(
                engine.signQuestion(kept, note: note)
                    == SignQuestion(
                        question: try #require(golden["question"] as? String),
                        yes: try #require(root["yes"] as? String),
                        no: try #require(golden["no"] as? String),
                        unanswered: try #require(root["unanswered"] as? String)
                    ))
            let ended = try engine.signDenied(kept, report: knee(note), today: day, plans: []).kept
            // "Severe pain" in the note is a stop of its own, which the question was not about.
            let summary = engine.checkInSummary(ended, today: day)
            #expect(summary.stopped == (golden["stoppedAfterNo"] as? Bool), "\(note)")
            #expect(!summary.needsClearance, "\(note)")
            #expect(engine.signQuestion(ended, note: note) == nil)
            // Its words are not asked about, or warned of, again.
            #expect(try engine.reportWithoutSign(knee(note)).note == golden["noteAfterNo"] as? String)
        }
    }

    @Test func storiesMatch() throws {
        let stories = try #require(root["stories"] as? [[String: Any]])
        let report = knee("I fainted on Tuesday")
        for story in stories {
            var kept = KeptCheckIns(stored: nil)
            for step in try #require(story["steps"] as? [[String: Any]]) {
                switch step["do"] as? String {
                case "fever": kept = try engine.illnessAnswered(kept, symptom: .systemic, today: day, at: 0)
                case "note": kept = try answered(kept, report)
                case "no": kept = try engine.signDenied(kept, report: report, today: day, plans: []).kept
                // A new process has only what was stored.
                case "closed": kept = KeptCheckIns(stored: kept.stored)
                case "cleared": kept = try engine.clearedByClinician(kept, today: day)
                default: kept = engine.takenBack(kept, now: 1)
                }
                let name = "\(story["name"] ?? "")"
                #expect((engine.signQuestion(kept, note: report.note) != nil) == (step["asked"] as? Bool), "\(name)")
                #expect(engine.checkInSummary(kept, today: day).stopped == (step["stopped"] as? Bool), "\(name)")
                #expect((engine.takeBackLeft(kept, now: 1) != nil) == (step["canTakeBack"] as? Bool), "\(name)")
            }
        }
    }

    /// The note on how a run felt (#1313): what it asks for by the day of the run, and what is kept of the stop.
    @Test func aRunsNoteIsScreenedAsOnAndroid() throws {
        let notes = try #require(root["runNotes"] as? [[String: Any]])
        #expect(notes.count > 10)
        for golden in notes {
            let note = golden["note"] as? String
            let runDate = try #require(golden["runDate"] as? String)
            let name = "\(note ?? "none") on \(runDate)"
            let screen = try engine.screenRunNote(
                note, before: golden["noteBefore"] as? String, runDate: runDate, today: day)
            #expect(screen.rawValue.lowercased() == golden["screen"] as? String, "\(name)")
            var kept = KeptCheckIns(stored: nil)
            if screen == .stops {
                kept = try engine.stoppedByRun(kept, note: note ?? "", today: day)
            }
            #expect(engine.signQuestion(kept, note: note)?.question == golden["question"] as? String, "\(name)")
            #expect(engine.checkInSummary(kept, today: day).stopped == golden["stopped"] as? Bool, "\(name)")
            try expectStored(kept, golden["kept"], name)
            let closed = try engine.deniedOnRun(KeptCheckIns(stored: kept.stored))
            #expect(closed == kept, "closed before the answer: \(name)")
            let ended = try engine.deniedOnRun(kept)
            #expect(engine.checkInSummary(ended, today: day).stopped == golden["stoppedAfterNo"] as? Bool, "\(name)")
            try expectStored(ended, golden["keptAfterNo"], name)
        }
    }

    @Test func theNoticesAreTheEngines() throws {
        let notices = try #require(root["runNotices"] as? [[String: String]])
        for (golden, notice) in zip(notices, [RunNoteNotice.stopped, RunNoteNotice.older]) {
            #expect(golden["title"] == notice.title && golden["text"] == notice.text)
            #expect(golden["action"] == notice.action)
        }
        #expect(notices.map { $0["notice"] } == ["stopped", "older"])
    }

    private func expectStored(_ kept: KeptCheckIns, _ golden: Any?, _ name: String) throws {
        let stored: Any = try kept.stored.map { try Golden.parse($0) } ?? NSNull()
        #expect((stored as? NSObject) == (golden as? NSObject), "\(name)")
    }

    @Test func adviceWithoutAPlanChangesNothing() throws {
        let advice = try engine.painAdvice(
            PainReport(area: .foot, severity: .severe, changesStride: true, since: day), today: day)
        #expect(!advice.runToday && !advice.canApply && advice.changes.isEmpty && !advice.messages.isEmpty)
    }
}
