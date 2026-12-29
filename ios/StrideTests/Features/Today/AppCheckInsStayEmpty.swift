import Testing

@testable import Stride

/// Fails a test that starts or ends with an answer in the app's own ``CheckInStore``: a stop that a test left there would
/// hide sessions and paces in every picture taken after it. A test that keeps an answer makes a store of its own. Every
/// suite of pictures and every suite that keeps answers has this trait.
struct AppCheckInsStayEmpty: SuiteTrait, TestTrait, TestScoping {
    var isRecursive: Bool { true }

    func provideScope(
        for test: Test, testCase: Test.Case?, performing function: @Sendable () async throws -> Void
    ) async throws {
        Self.check("before")
        try await function()
        Self.check("after")
    }

    private static func check(_ when: Comment) {
        for mode in [StoreMode.real, .demo] {
            #expect(CheckInStore.app.kept(mode).stored == nil, when)
        }
    }
}

extension Trait where Self == AppCheckInsStayEmpty {
    static var appCheckInsStayEmpty: Self { Self() }
}
