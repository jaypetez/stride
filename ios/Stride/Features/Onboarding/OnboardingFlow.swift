import SwiftUI

/// The first start (IOS-040, IOS-135), on its own before the four destinations (no tab bar or sidebar), as on Android.
/// It goes on where it was cut off (``OnboardingDraftStore``). Finishing saves the profile and the PAR-Q flag
/// (``OnboardingStore``) and hands over where the app should open.
struct OnboardingFlow: View {
    var services: () -> OnboardingServices = { .live }
    let onFinish: @MainActor (OnboardingDestination) -> Void

    @State private var model: OnboardingModel?

    var body: some View {
        Group {
            if let model {
                OnboardingView(model: model, onFinish: onFinish)
            } else {
                FloodlitColors.background.color.ignoresSafeArea()
            }
        }
        .onAppear {
            if model == nil { model = OnboardingModel(services: services()) }
        }
    }
}

/// The welcome page with a page per step on top of it, so that the system's back button and swipe work as everywhere.
struct OnboardingView: View {
    @Bindable var model: OnboardingModel
    let onFinish: @MainActor (OnboardingDestination) -> Void

    var body: some View {
        NavigationStack(path: $model.path) {
            OnboardingWelcome { model.next(from: .welcome) }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(OnboardingID.step(.welcome))
                .navigationDestination(for: OnboardingPage.self) { page in
                    switch page {
                    case .step(let step):
                        OnboardingStepPage(step: step, model: model) {
                            OnboardingFinishRoute(model: model, onFinish: onFinish)
                        }
                    case .connectGarmin:
                        GarminConnectRoute(syncsKeyFound: true)
                    }
                }
        }
        .onChange(of: model.profile.form) { model.profileChanged() }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(Route.onboarding.screenID)
    }
}

/// One step: how far along it is, its content, and the way on. `finish` is the last step's content.
struct OnboardingStepPage<Finish: View>: View {
    let step: OnboardingStep
    let model: OnboardingModel
    @ViewBuilder let finish: () -> Finish

    var body: some View {
        FloodlitPage(maxWidth: 640) {
            OnboardingLane(step: step)
            content
            if step != .finish {
                OnboardingNext(step: step, model: model)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle(OnboardingText.stepOf(step.number, OnboardingStep.count))
        .navigationBarTitleDisplayMode(.inline)
        // No way back while the demo loads or the profile is saved.
        .navigationBarBackButtonHidden(model.working)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(OnboardingID.step(step))
    }

    @ViewBuilder private var content: some View {
        switch step {
        case .welcome: EmptyView()
        case .profile: OnboardingAbout(model: model)
        case .parq: OnboardingHealthCheck(model: model)
        case .disclaimer: OnboardingDisclaimer(model: model)
        case .source: OnboardingSources(model: model)
        case .goal: OnboardingGoal(model: model)
        case .finish: finish()
        }
    }
}

#Preview {
    OnboardingFlow { _ in }
}
