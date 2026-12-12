import SwiftUI

/// Onboarding (IOS-040), on its own flow before the five destinations (no tab bar or sidebar), as on Android:
/// Welcome → Profile → PAR-Q → Disclaimer → Finish. Finishing saves the profile and the PAR-Q flag
/// (`OnboardingStore`) and hands over where the app should open: You → Connect Garmin, or Today in demo mode.
struct OnboardingFlow: View {
    @State private var model: OnboardingModel
    let onFinish: @MainActor (OnboardingDestination) -> Void

    init(services: OnboardingServices = .live, onFinish: @escaping @MainActor (OnboardingDestination) -> Void) {
        _model = State(initialValue: OnboardingModel(services: services))
        self.onFinish = onFinish
    }

    var body: some View {
        OnboardingView(model: model) { destination in
            Task { @MainActor in
                if let done = await model.finish(destination) {
                    onFinish(done)
                }
            }
        }
    }
}

/// One step at a time, with a progress bar and Back / Continue (the finish step has its own choices).
struct OnboardingView: View {
    @Bindable var model: OnboardingModel
    let onChoose: @MainActor (OnboardingDestination) -> Void

    var body: some View {
        VStack(spacing: Spacing.step0) {
            ProgressView(value: Double(model.step.number), total: Double(OnboardingStep.allCases.count))
                .tint(BrandColors.accentText.color)
                .padding(.horizontal, Spacing.step7)
                .frame(minHeight: Spacing.step10)
                // One static element (not a tiny progress control) that reads "Setup progress, step n of 5".
                .accessibilityElement(children: .ignore)
                .accessibilityAddTraits(.isStaticText)
                .accessibilityLabel(String(localized: "Setup progress"))
                .accessibilityValue(
                    String(
                        localized:
                            "Step \(String(model.step.number)) of \(String(OnboardingStep.allCases.count))"))
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.step5) {
                    step
                }
                .frame(maxWidth: OnboardingLayout.maxWidth, alignment: .leading)
                .padding(.horizontal, Spacing.step7)
                .padding(.vertical, Spacing.step3)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            bar(continues: model.step != .finish)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.onboarding.screenID)
    }

    @ViewBuilder private var step: some View {
        switch model.step {
        case .welcome: WelcomeStep()
        case .profile: ProfileStep(model: model)
        case .parq: ParqStep(model: model)
        case .disclaimer: DisclaimerStep(model: model)
        case .finish: FinishStep(model: model, onChoose: onChoose)
        }
    }

    /// Back (after the first step) and Continue; on the finish step only Back.
    private func bar(continues: Bool) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.step4) {
                backButton
                Spacer()
                if continues { nextButton }
            }
            VStack(spacing: Spacing.step3) {
                if continues { nextButton }
                backButton
            }
        }
        .frame(maxWidth: OnboardingLayout.maxWidth)
        .padding(.horizontal, Spacing.step7)
        .padding(.vertical, Spacing.step4)
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder private var backButton: some View {
        if model.step != .welcome {
            Button {
                model.back()
            } label: {
                // At least 48 pt wide: "Back" alone is narrower than the 44 pt hit target.
                Text(String(localized: "Back"))
                    .frame(minWidth: Spacing.step10)
            }
            .buttonStyle(.strideText)
                .disabled(model.working)
                .accessibilityIdentifier(OnboardingID.back)
        }
    }

    private var nextButton: some View {
        let isWelcome = model.step == .welcome
        return Button(isWelcome ? String(localized: "Get started") : String(localized: "Continue")) {
            model.next()
        }
        .buttonStyle(OnboardingContinueStyle())
        .disabled(!model.canContinue)
        .accessibilityIdentifier(isWelcome ? OnboardingID.getStarted : OnboardingID.next)
    }
}

extension OnboardingServices {
    /// The app's own: the standard preferences, the launch clock (`-StrideNow`), and demo mode on the real store.
    static var live: OnboardingServices {
        let clock = LaunchOptions().clock
        return OnboardingServices(store: OnboardingStore(), clock: clock) {
            let holder = try StoreHolder(mode: .real)
            try DemoMode(holder: holder, preferences: DemoPreferences(), clock: clock).enter()
        }
    }
}

#Preview {
    OnboardingFlow { _ in }
}
