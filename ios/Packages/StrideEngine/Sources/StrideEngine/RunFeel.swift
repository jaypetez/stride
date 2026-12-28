import Foundation
internal import StrideEngineKt

// How a run felt (IOS-123): core:model's `RunFeel` and core:shared's `RunFeelView`, which Android's run page uses too. No
// engine number reads it. The note is private: it is never logged or sent, and no error here quotes it.

/// How a run felt, as it is stored.
public struct RunFeel: Codable, Sendable, Equatable {
    public let activityId: Int64
    /// On ``effortScale``; nil when not picked.
    public let effort: Int?
    public let note: String?
    /// When it was last changed (ISO-8601).
    public let updatedAt: String

    public init(activityId: Int64, effort: Int?, note: String?, updatedAt: String) {
        self.activityId = activityId
        self.effort = effort
        self.note = note
        self.updatedAt = updatedAt
    }

    /// The efforts to pick from, lowest first.
    public static let effortScale: ClosedRange<Int> = {
        let low = Int(RunFeelBridge.shared.minEffort())
        return low...max(low, Int(RunFeelBridge.shared.maxEffort()))
    }()

    /// The longest note that is kept, in UTF-16 units.
    public static let noteLimit = Int(RunFeelBridge.shared.maxNoteLength())

    /// An effort in a word: "Hard" for 7.
    public static func word(_ effort: Int) -> String {
        RunFeelBridge.shared.effortWord(effort: Int32(clamping: effort))
    }
}

/// How a run felt, as every screen words it.
public struct RunFeelView: Codable, Sendable, Equatable {
    public let effort: Int?
    /// "7 of 10, hard".
    public let effortText: String?
    public let note: String?
}

extension StrideEngine {
    /// What to store of an answer: the note trimmed and cut to ``RunFeel/noteLimit``. Nil when nothing is left of it, so
    /// what was stored is removed. An effort off the scale throws.
    public func runFeelEntry(_ feel: RunFeel) throws -> RunFeel? {
        try Bridge.call { try RunFeelBridge.shared.entryJson(feelJson: Bridge.json(feel)) }
            .map { try Self.read(RunFeel.self, $0) }
    }

    /// A stored answer in words.
    public func runFeelView(_ feel: RunFeel) throws -> RunFeelView {
        try Self.read(
            RunFeelView.self, Bridge.call { try RunFeelBridge.shared.viewJson(feelJson: Bridge.json(feel)) })
    }

    /// The error never carries the text: it may hold the note.
    private static func read<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read how the run felt")
        }
    }
}
