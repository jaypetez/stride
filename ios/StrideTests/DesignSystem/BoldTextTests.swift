import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The system Bold Text setting (IOS-061): every brand weight steps up once,
/// and a view on screen follows the setting without losing its state.
@MainActor
@Suite("Bold Text")
struct BoldTextTests {
    @Test("Inter steps regular to semi-bold to bold, and bold stays")
    func bodyWeights() {
        #expect(BodyWeight.regular.boldText == .semiBold)
        #expect(BodyWeight.semiBold.boldText == .bold)
        #expect(BodyWeight.bold.boldText == .bold)
    }

    @Test("Barlow Condensed steps semi-bold to bold, and bold stays")
    func displayWeights() {
        #expect(DisplayWeight.semiBold.boldText == .bold)
        #expect(DisplayWeight.bold.boldText == .bold)
    }

    @Test("A style uses the heavier face only while Bold Text is on")
    func styleFonts() {
        let step = TypeScale.medium
        let regular = Font.custom(FontNames.interRegular, size: step.size, relativeTo: step.textStyle.textStyle)
        let semiBold = Font.custom(FontNames.interSemiBold, size: step.size, relativeTo: step.textStyle.textStyle)
        let style = StrideFont.body(step)
        #expect(style.font(for: nil) == regular)
        #expect(style.font(for: .regular) == regular)
        #expect(style.font(for: .bold) == semiBold)

        let display = StrideFont.display(step, weight: .semiBold)
        #expect(display.fontName == FontNames.barlowCondensedSemiBold)
        #expect(display.boldTextFontName == FontNames.barlowCondensedBold)
        #expect(display.tabularFigures)
    }

    @Test("A view on screen changes font with the setting and keeps its state")
    func liveChange() async throws {
        let recorder = FontRecorder()
        let style = StrideFont.body(TypeScale.medium)
        let controller = UIHostingController(rootView: FontProbe(recorder: recorder).font(style))
        // The setting reaches the app as this trait, so overriding it stands in for Settings.
        controller.traitOverrides.legibilityWeight = .regular
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }

        try await Self.waitUntil { recorder.font == style.font(for: .regular) }
        #expect(recorder.font == style.font(for: .regular))
        let identity = try #require(recorder.identity)

        controller.traitOverrides.legibilityWeight = .bold
        try await Self.waitUntil { recorder.font == style.font(for: .bold) }
        #expect(recorder.font == style.font(for: .bold))
        #expect(recorder.identity == identity)
    }

    /// SwiftUI applies a trait change on a later run-loop turn: wait for it, at most five seconds.
    private static func waitUntil(_ condition: () -> Bool) async throws {
        for _ in 0..<100 where !condition() {
            try await Task.sleep(for: .milliseconds(50))
        }
    }
}

/// What `FontProbe` last rendered with.
@MainActor
private final class FontRecorder {
    var font: Font?
    var identity: UUID?
}

/// Reports the font it inherits and the identity of its `@State`, which a rebuilt view would lose.
private struct FontProbe: View {
    @Environment(\.font) private var font
    @State var identity = UUID()

    let recorder: FontRecorder

    var body: some View {
        recorder.font = font
        recorder.identity = identity
        return Text("Probe")
    }
}
