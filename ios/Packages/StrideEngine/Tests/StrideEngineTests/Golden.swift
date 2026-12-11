import Foundation
import Testing

// Golden replay for the bridge tests: reads contracts/science-golden/*.json straight from the repository (the
// simulator runs on the Mac's file system, so no copy is bundled), and compares as core:science's Golden.kt does:
// strings and booleans exactly, numbers within 1e-6 relative (1e-9 absolute near 0), absent key == null.

struct GoldenCase: @unchecked Sendable, CustomTestStringConvertible {
    let file: String
    let name: String
    let fn: String
    let input: [String: Any]
    let output: Any

    var testDescription: String { "\(file) / \(fn) / \(name)" }

    /// Input `key` as JSON text (for the facade's JSON inputs and documents).
    func json(_ key: String) throws -> String {
        try Golden.text(input[key] ?? NSNull())
    }

    /// Input `key` decoded into a Swift input type.
    func decode<T: Decodable>(_ type: T.Type, _ key: String) throws -> T {
        try JSONDecoder().decode(T.self, from: Data(json(key).utf8))
    }

    func double(_ key: String) -> Double? {
        (input[key] as? NSNumber)?.doubleValue
    }

    func string(_ key: String) -> String? {
        input[key] as? String
    }
}

enum Golden {
    static let directory: URL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // StrideEngineTests
        .deletingLastPathComponent()  // Tests
        .deletingLastPathComponent()  // StrideEngine
        .deletingLastPathComponent()  // Packages
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden")

    static func cases(_ file: String) throws -> [GoldenCase] {
        let data = try Data(contentsOf: directory.appendingPathComponent(file))
        let root = try #require(
            try JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        return try cases.map { c in
            GoldenCase(
                file: file,
                name: try #require(c["name"] as? String),
                fn: try #require(c["fn"] as? String),
                input: try #require(c["input"] as? [String: Any]),
                output: c["output"] ?? NSNull())
        }
    }

    static func text(_ value: Any) throws -> String {
        let data = try JSONSerialization.data(withJSONObject: value, options: [.fragmentsAllowed, .sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    static func parse(_ text: String) throws -> Any {
        try JSONSerialization.jsonObject(with: Data(text.utf8), options: [.fragmentsAllowed])
    }

    /// A facade result as a JSON tree (its Encodable form uses the engine's wire names).
    static func tree<T: Encodable>(_ value: T) throws -> Any {
        let encoder = JSONEncoder()
        encoder.nonConformingFloatEncodingStrategy = .convertToString(
            positiveInfinity: "Infinity", negativeInfinity: "-Infinity", nan: "NaN")
        return try JSONSerialization.jsonObject(with: encoder.encode(value), options: [.fragmentsAllowed])
    }

    /// Mismatches between `expected` and `actual` (empty when equal).
    static func diff(_ expected: Any, _ actual: Any, _ path: String = "$") -> [String] {
        let eNull = expected is NSNull
        let aNull = actual is NSNull
        if eNull || aNull {
            return eNull && aNull ? [] : ["\(path): expected \(expected), got \(actual)"]
        }
        if let e = expected as? [String: Any], let a = actual as? [String: Any] {
            return Set(e.keys).union(a.keys).sorted().flatMap { k in
                diff(e[k] ?? NSNull(), a[k] ?? NSNull(), "\(path).\(k)")
            }
        }
        if let e = expected as? [Any], let a = actual as? [Any] {
            guard e.count == a.count else { return ["\(path): expected \(e.count) items, got \(a.count)"] }
            return zip(e, a).enumerated().flatMap { i, pair in diff(pair.0, pair.1, "\(path)[\(i)]") }
        }
        if let e = expected as? String, let a = actual as? String {
            return e == a ? [] : ["\(path): expected \"\(e)\", got \"\(a)\""]
        }
        if let e = expected as? NSNumber, let a = actual as? NSNumber {
            let eBool = isBool(e)
            let aBool = isBool(a)
            if eBool || aBool {
                return eBool && aBool && e.boolValue == a.boolValue ? [] : ["\(path): expected \(e), got \(a)"]
            }
            let ev = e.doubleValue
            let av = a.doubleValue
            let close = abs(ev - av) <= 1e-9 || abs(ev - av) <= 1e-6 * max(abs(ev), abs(av))
            return close ? [] : ["\(path): expected \(ev), got \(av)"]
        }
        return ["\(path): expected \(expected), got \(actual)"]
    }

    private static func isBool(_ n: NSNumber) -> Bool {
        CFGetTypeID(n) == CFBooleanGetTypeID()
    }

    /// Runs every case of `file` through `handlers` (fn -> facade call returning a JSON tree). Fails on a fn
    /// without a handler, a handler without cases, and every mismatch; returns the number of cases checked.
    @discardableResult
    static func replay(
        _ file: String, _ handlers: [String: (GoldenCase) throws -> Any], only: Set<String>? = nil,
        sourceLocation: SourceLocation = #_sourceLocation
    ) throws -> Int {
        let all = try cases(file)
        let cases = all.filter { only?.contains($0.fn) ?? true }
        #expect(!cases.isEmpty, "\(file) has no cases", sourceLocation: sourceLocation)
        let unknown = Set(cases.map(\.fn)).subtracting(handlers.keys)
        #expect(
            unknown.isEmpty, "\(file) has functions without a handler: \(unknown.sorted())",
            sourceLocation: sourceLocation)
        let unused = Set(handlers.keys).subtracting(cases.map(\.fn))
        #expect(unused.isEmpty, "handlers without cases in \(file): \(unused.sorted())", sourceLocation: sourceLocation)
        var failures: [String] = []
        for c in cases {
            guard let handler = handlers[c.fn] else { continue }
            do {
                let mismatches = diff(c.output, try handler(c))
                if !mismatches.isEmpty {
                    failures.append("\(c.testDescription)\n  " + mismatches.prefix(10).joined(separator: "\n  "))
                }
            } catch {
                failures.append("\(c.testDescription): threw \(error)")
            }
        }
        #expect(
            failures.isEmpty,
            "\(failures.count)/\(cases.count) golden cases failed:\n\(failures.joined(separator: "\n"))",
            sourceLocation: sourceLocation)
        print("[bridge] \(file): \(cases.count - failures.count)/\(cases.count) cases match")
        return cases.count
    }
}
