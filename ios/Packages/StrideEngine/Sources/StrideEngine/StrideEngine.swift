/// The shared Kotlin engine, as plain Swift (ADR 0012 §4, IOS-014).
///
/// This is the **only** engine API app code may use: `import StrideEngine`, never the raw Kotlin module
/// (`pnpm guard:ios`). Every number and every plan comes from the same Kotlin code the Android app runs, held to
/// `contracts/science-golden`. Swift never recomputes or reformats them: if a screen needs something the engine does
/// not expose, add an engine function and an entry here (see README.md).
///
/// Every entry point is synchronous, thread-safe and `throws` an ``EngineError`` (or a ``ReplanError``) where the
/// Kotlin engine would throw; the engine never crashes the app.
///
/// ```swift
/// let paces = try StrideEngine.shared.paces(vdot: 50)
/// paces.threshold.secPerKm   // 255.36...
/// ```
public final class StrideEngine: Sendable {
    /// The engine. It holds no state; one instance is enough.
    public static let shared = StrideEngine()

    private init() {}
}

/// A Kotlin engine error (an invalid input, a broken document, a `require` that failed).
public struct EngineError: Error, Sendable, Equatable, CustomStringConvertible {
    public let message: String

    public var description: String { "EngineError: \(message)" }
}

/// Why ``StrideEngine/replan(plan:progress:options:)`` refused (`replan.ts#ReplanError`).
public struct ReplanError: Error, Sendable, Equatable {
    public enum Code: String, Sendable, Codable {
        case planFinished = "plan-finished"
        case misaligned
        case buildFailed = "build-failed"
        case guardrailFailed = "guardrail-failed"
        case unknown
    }

    public let code: Code
    public let message: String
    /// The guardrail findings, for ``Code/guardrailFailed``.
    public let violations: [GuardrailViolation]
}
