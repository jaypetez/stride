import Foundation
internal import StrideEngineKt

// The Swift half of the bridge: calls into the Kotlin `EngineBridge`, turns Kotlin exceptions into Swift errors and
// boxed Kotlin numbers into Swift optionals. Internal: the Kotlin module is an `internal import`, so no public
// declaration of this package can expose a Kotlin type (the compiler enforces it).

/// A Kotlin object held by a Swift value (a plan, a week, progress). Kotlin/Native objects are immutable here and
/// safe to share across threads, so the box is `@unchecked Sendable`.
final class KotlinRef<Value: AnyObject>: @unchecked Sendable {
    let value: Value

    init(_ value: Value) {
        self.value = value
    }
}

enum Bridge {
    static var kotlin: EngineBridge { EngineBridge.shared }

    /// Runs a throwing Kotlin call; a Kotlin exception becomes an ``EngineError`` (or a ``ReplanError``).
    static func call<T>(_ body: () throws -> T) throws -> T {
        do {
            return try body()
        } catch let error as NSError {
            let thrown = error.userInfo["KotlinException"]
            if let code = kotlin.replanErrorCode(error: thrown) {
                throw ReplanError(
                    code: ReplanError.Code(rawValue: code) ?? .unknown,
                    message: kotlin.errorMessage(error: thrown) ?? error.localizedDescription,
                    violations: kotlin.replanErrorViolations(error: thrown).map(GuardrailViolation.init)
                )
            }
            throw EngineError(message: kotlin.errorMessage(error: thrown) ?? error.localizedDescription)
        }
    }

    /// The engine wire name of a Kotlin enum value (`"easy"`, `"10k"`).
    static func wire(_ value: Any) -> String {
        kotlin.wire(value: value)
    }

    /// A Swift value as engine JSON (the input side of the bridge).
    static func json<T: Encodable>(_ value: T) throws -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        do {
            return String(decoding: try encoder.encode(value), as: UTF8.self)
        } catch {
            throw EngineError(message: "could not encode \(T.self) for the engine: \(error)")
        }
    }
}

extension Optional where Wrapped == KotlinDouble {
    var double: Double? { self?.doubleValue }
}

extension Optional where Wrapped == KotlinInt {
    var int: Int? { self.map { Int($0.int32Value) } }
}

extension Optional where Wrapped == KotlinBoolean {
    var bool: Bool? { self?.boolValue }
}

extension KotlinDoubleArray {
    var doubles: [Double] { (0..<size).map { get(index: $0) } }
}
