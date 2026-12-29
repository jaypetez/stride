import Foundation
import StrideEngine
import Testing

/// How a run felt (IOS-123): run-feel.json, which core:shared writes from the rules Android's run page uses, through the
/// facade, and the readiness page's fixed texts.
@Suite struct RunFeelBridgeTests {
    private let engine = StrideEngine.shared

    @Test func everyAnswerIsStoredAndWordedAsOnAndroid() throws {
        let checked = try Golden.replay(
            "run-feel.json",
            [
                "runFeel": { c in
                    let given = try JSONDecoder().decode(RunFeel.self, from: Data(Golden.text(c.input).utf8))
                    do {
                        guard let entry = try engine.runFeelEntry(given) else {
                            return ["refused": false, "entry": NSNull(), "view": NSNull()] as [String: Any]
                        }
                        return [
                            "refused": false, "entry": try Golden.tree(entry),
                            "view": try Golden.tree(engine.runFeelView(entry)),
                        ] as [String: Any]
                    } catch {
                        return ["refused": true, "entry": NSNull(), "view": NSNull()] as [String: Any]
                    }
                }
            ])
        #expect(checked == 17)
    }

    @Test func theScaleIsTheEngines() throws {
        let data = try Data(contentsOf: Golden.directory.appendingPathComponent("run-feel.json"))
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let meta = try #require(root["meta"] as? [String: Any])
        #expect(RunFeel.effortScale.lowerBound == meta["minEffort"] as? Int)
        #expect(RunFeel.effortScale.upperBound == meta["maxEffort"] as? Int)
        #expect(RunFeel.noteLimit == meta["maxNoteLength"] as? Int)
        #expect(RunFeel.word(7) == "Hard")
    }

    @Test func anErrorNeverQuotesTheNote() {
        let feel = RunFeel(activityId: 1, effort: 11, note: "a private note", updatedAt: "2026-12-10T08:00:00Z")
        do {
            _ = try engine.runFeelEntry(feel)
            Issue.record("an effort off the scale was kept")
        } catch {
            #expect(!"\(error)".contains("private"))
        }
    }

    @Test func readinessSaysWhatItIsNot() {
        #expect(ReadinessScreenModel.howItWorks.contains("Readiness never adds training."))
        #expect(ReadinessScreenModel.disclaimer == "General information, not medical advice.")
    }
}
