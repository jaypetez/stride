import SwiftUI
import UIKit

/// Sets the runner's theme (``ThemeSetting``) on the window itself, before its first frame: sheets, alerts and every
/// page follow it, each iPad window gets it, and going back to "As phone" follows the phone again at once. SwiftUI's
/// `preferredColorScheme` does not reliably do the last. The still picture iOS shows while it starts the app comes
/// before any code of ours and always follows the phone.
struct WindowTheme: ViewModifier {
    @AppStorage private var theme: ThemeChoice
    /// What a UI test asked for (`LaunchAppearance`); it wins over the choice.
    private let launch: ColorScheme?

    init(defaults: UserDefaults = .standard, launch: ColorScheme? = LaunchAppearance.current) {
        _theme = AppStorage(wrappedValue: .system, ThemeSetting.storageKey, store: defaults)
        self.launch = launch
    }

    func body(content: Content) -> some View {
        content.background {
            WindowStyle(style: Self.style(theme, launch: launch))
                .accessibilityHidden(true)
        }
    }

    static func style(_ theme: ThemeChoice, launch: ColorScheme?) -> UIUserInterfaceStyle {
        switch launch {
        case .dark: .dark
        case .light: .light
        default: theme.style
        }
    }
}

extension View {
    /// Shows this window in the runner's theme.
    func windowTheme() -> some View {
        modifier(WindowTheme())
    }
}

private struct WindowStyle: UIViewRepresentable {
    let style: UIUserInterfaceStyle

    func makeUIView(context: Context) -> WindowStyleView {
        WindowStyleView(style: style)
    }

    func updateUIView(_ view: WindowStyleView, context: Context) {
        view.style = style
    }
}

/// An empty view that passes its style on to the window it is in.
private final class WindowStyleView: UIView {
    var style: UIUserInterfaceStyle {
        didSet { apply() }
    }

    init(style: UIUserInterfaceStyle) {
        self.style = style
        super.init(frame: .zero)
        isUserInteractionEnabled = false
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("Made in code only")
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        apply()
    }

    private func apply() {
        guard let window, window.overrideUserInterfaceStyle != style else { return }
        window.overrideUserInterfaceStyle = style
    }
}
